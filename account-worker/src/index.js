// The setl account: keeps one locked setup per person, for their own TVs.
//
//   GET    /v1/setup   the setup, or where it moved
//   PUT    /v1/setup   {base, body}: only if the version is still [base] (0: only if there is none)
//   DELETE /v1/setup   everything goes
//   POST   /v1/move    {base, address, proof, body, notes}: a new id, because a TV was removed
//   POST   /v1/code    {lookup, sealed}: the id, locked with a code. Ten minutes, once, one at a time
//   POST   /v1/join    {lookup}: gives it out and forgets it
//
// All but the last carry "Authorization: setl <address>.<proof>". The server can't open a setup: the
// key is made on the TVs and is never sent. It writes down no IP addresses.

const MAX_BODY = 256 * 1024;
const MAX_NOTES = 32 * 1024;
const CODE_SECONDS = 600;
const KEEP_DAYS = 365;

const ADDRESS = /^[0-9a-f]{32}$/;
const PROOF = /^[0-9a-f]{64}$/;
const SEALED = /^[A-Za-z0-9_-]+$/;

export default {
  async fetch(request, env) {
    try {
      return await route(request, env);
    } catch (e) {
      if (e instanceof Refused) return answer(e.status, { error: e.message });
      console.error(JSON.stringify({ error: e?.name ?? "unknown" }));
      return answer(500, { error: "failed" });
    }
  },

  /** Once a day: codes that ran out, and setups nobody has asked for in a year. */
  async scheduled(_event, env) {
    await env.DB.batch([
      env.DB.prepare("DELETE FROM codes WHERE until < ?").bind(seconds() - 86400),
      env.DB.prepare("DELETE FROM setups WHERE used < ?").bind(day(-KEEP_DAYS)),
    ]);
  },
};

class Refused extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

async function route(request, env) {
  const what = `${request.method} ${new URL(request.url).pathname}`;
  switch (what) {
    case "GET /v1/setup": return get(env, await signed(request));
    case "PUT /v1/setup": return put(env, await signed(request), await json(request), request);
    case "DELETE /v1/setup": return remove(env, await signed(request));
    case "POST /v1/move": return move(env, await signed(request), await json(request));
    case "POST /v1/code": return offer(env, await signed(request), await json(request));
    case "POST /v1/join": return join(env, await json(request), request);
    default: throw new Refused(404, "not found");
  }
}

// ---- The setup ----

async function get(env, who) {
  const row = await mine(env, who);
  if (!row) throw new Refused(404, "no setup");
  // One write a day at most, or every look would cost one.
  if (row.used !== day()) await env.DB.prepare("UPDATE setups SET used = ? WHERE address = ?").bind(day(), who.address).run();
  return answer(200, row.moved ? { moved: JSON.parse(row.moved) } : { version: row.version, body: row.body });
}

async function put(env, who, { base, body }, request) {
  check(Number.isInteger(base) && base >= 0 && isSealed(body, MAX_BODY));
  // In one statement each: two TVs at the same moment can't both win.
  if (base === 0) {
    await slow(env.NEW_LIMIT, request);
    const made = await env.DB.prepare("INSERT INTO setups (address, proof, version, body, used) VALUES (?, ?, 1, ?, ?) ON CONFLICT DO NOTHING")
      .bind(who.address, who.proof, body, day()).run();
    if (made.meta.changes === 1) return answer(200, { version: 1 });
  } else {
    const saved = await env.DB.prepare("UPDATE setups SET version = version + 1, body = ?, used = ? WHERE address = ? AND proof = ? AND version = ? AND moved IS NULL")
      .bind(body, day(), who.address, who.proof, base).run();
    if (saved.meta.changes === 1) return answer(200, { version: base + 1 });
  }
  await mine(env, who); // a wrong proof is told so, not "conflict"
  throw new Refused(409, "conflict");
}

async function remove(env, who) {
  await mine(env, who);
  await env.DB.batch([
    env.DB.prepare("DELETE FROM codes WHERE address = ? AND EXISTS (SELECT 1 FROM setups WHERE address = ? AND proof = ?)").bind(who.address, who.address, who.proof),
    env.DB.prepare("DELETE FROM setups WHERE address = ? AND proof = ?").bind(who.address, who.proof),
  ]);
  return answer(200, {});
}

async function move(env, who, { base, address, proof, body, notes }) {
  check(Number.isInteger(base) && base > 0 && ADDRESS.test(address) && PROOF.test(proof) && address !== who.address && isSealed(body, MAX_BODY));
  check(notes !== null && typeof notes === "object" && !Array.isArray(notes));
  const told = JSON.stringify(notes);
  check(told.length <= MAX_NOTES && Object.values(notes).every((n) => typeof n === "string"));
  // A batch is one transaction. Each step repeats the condition, so either all of it happens or none.
  const still = "SELECT 1 FROM setups WHERE address = ? AND proof = ? AND version = ? AND moved IS NULL";
  const old = [who.address, who.proof, base];
  const [made] = await env.DB.batch([
    env.DB.prepare(`INSERT INTO setups (address, proof, version, body, used) SELECT ?, ?, 1, ?, ? WHERE EXISTS (${still})`)
      .bind(address, await sha256(proof), body, day(), ...old),
    env.DB.prepare(`DELETE FROM codes WHERE address = ? AND EXISTS (${still})`).bind(who.address, ...old),
    env.DB.prepare("UPDATE setups SET moved = ?, body = '', used = ? WHERE address = ? AND proof = ? AND version = ? AND moved IS NULL").bind(told, day(), ...old),
  ]);
  if (made.meta.changes === 1) return answer(200, { version: 1 });
  await mine(env, who);
  throw new Refused(409, "conflict");
}

// ---- Joining ----

async function offer(env, who, { lookup, sealed }) {
  check(ADDRESS.test(lookup) && isSealed(sealed, 512));
  const row = await mine(env, who);
  if (!row || row.moved) throw new Refused(404, "no setup");
  await env.DB.batch([
    // The one before stops working. It stays until the night, so that it's "too old" and not "wrong".
    env.DB.prepare("UPDATE codes SET sealed = NULL WHERE address = ?").bind(who.address),
    env.DB.prepare("INSERT INTO codes (lookup, address, sealed, until) VALUES (?, ?, ?, ?)").bind(lookup, who.address, sealed, seconds() + CODE_SECONDS),
  ]);
  return answer(200, { seconds: CODE_SECONDS });
}

async function join(env, { lookup }, request) {
  check(ADDRESS.test(lookup));
  await slow(env.JOIN_LIMIT, request);
  const code = await env.DB.prepare("SELECT sealed FROM codes WHERE lookup = ? AND sealed IS NOT NULL AND until >= ?").bind(lookup, seconds()).first();
  if (code) {
    // Whoever uses it up gets it: of two at the same moment only one.
    const used = await env.DB.prepare("UPDATE codes SET sealed = NULL WHERE lookup = ? AND sealed IS NOT NULL").bind(lookup).run();
    if (used.meta.changes === 1) return answer(200, { sealed: code.sealed });
  }
  const known = await env.DB.prepare("SELECT 1 FROM codes WHERE lookup = ?").bind(lookup).first();
  throw known ? new Refused(410, "too old") : new Refused(404, "no code");
}

// ---- Small things ----

/** Who is asking: the address, and the hash of their proof. */
async function signed(request) {
  const [, address, proof] = /^setl ([0-9a-f]{32})\.([0-9a-f]{64})$/.exec(request.headers.get("Authorization") ?? "") ?? [];
  if (!address) throw new Refused(401, "who are you");
  return { address, proof: await sha256(proof) };
}

/** Their row, or null when there is none. Somebody else's: refused. */
async function mine(env, who) {
  const row = await env.DB.prepare("SELECT proof, version, body, moved, used FROM setups WHERE address = ?").bind(who.address).first();
  if (row && !same(row.proof, who.proof)) throw new Refused(403, "not yours");
  return row;
}

/** Takes the same time wherever they differ. Both are hashes of the same length. */
function same(a, b) {
  if (a.length !== b.length) return false;
  let wrong = 0;
  for (let i = 0; i < a.length; i++) wrong |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return wrong === 0;
}

async function slow(limit, request) {
  if (!limit) return;
  const { success } = await limit.limit({ key: request.headers.get("CF-Connecting-IP") ?? "none" });
  if (!success) throw new Refused(429, "slowly");
}

/** Reads no more than fits, whatever the length says. */
async function json(request) {
  const most = MAX_BODY + MAX_NOTES + 1024;
  if (Number(request.headers.get("Content-Length") ?? 0) > most) throw new Refused(413, "too large");
  const parts = [];
  let size = 0;
  for await (const part of request.body ?? []) {
    size += part.byteLength;
    if (size > most) throw new Refused(413, "too large");
    parts.push(part);
  }
  const all = new Uint8Array(size);
  let at = 0;
  for (const part of parts) { all.set(part, at); at += part.byteLength; }
  let value;
  try { value = JSON.parse(new TextDecoder().decode(all)); } catch { throw new Refused(400, "bad request"); }
  check(value !== null && typeof value === "object");
  return value;
}

function check(fine) { if (!fine) throw new Refused(400, "bad request"); }
const isSealed = (text, most) => typeof text === "string" && text.length <= most && SEALED.test(text);
const seconds = () => Math.floor(Date.now() / 1000);
const day = (from = 0) => new Date(Date.now() + from * 86400_000).toISOString().slice(0, 10);

async function sha256(text) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(hash)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function answer(status, value) {
  return Response.json(value, { status, headers: { "cache-control": "no-store", "x-content-type-options": "nosniff" } });
}
