// node --test    (Node's own SQLite stands in for D1; nothing is installed and nothing goes online)
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import worker from "../src/index.js";

let env, db;

class Statement {
  constructor(sql, args = []) { this.sql = sql; this.args = args; }
  bind(...args) { return new Statement(this.sql, args); }
  now() { const r = db.prepare(this.sql).run(...this.args); return { success: true, meta: { changes: Number(r.changes) } }; }
  async run() { return this.now(); }
  async first() { return db.prepare(this.sql).get(...this.args) ?? null; }
}

beforeEach(() => {
  db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
  env = {
    DB: {
      prepare: (sql) => new Statement(sql),
      async batch(all) {
        db.exec("BEGIN");
        try { const out = all.map((s) => s.now()); db.exec("COMMIT"); return out; } catch (e) { db.exec("ROLLBACK"); throw e; }
      },
    },
  };
});

const A = { address: "a".repeat(32), proof: "1".repeat(64) };
const B = { address: "b".repeat(32), proof: "2".repeat(64) };
const LOOKUP = "c".repeat(32);

async function ask(method, path, who, body, headers = {}) {
  const r = await worker.fetch(new Request("https://x" + path, {
    method, headers: { ...(who && { Authorization: `setl ${who.address}.${who.proof}` }), ...headers },
    body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body),
  }), env);
  return [r.status, await r.json()];
}
const put = (who, base, body) => ask("PUT", "/v1/setup", who, { base, body });

test("saves, gives back, and only the next version", async () => {
  assert.deepEqual(await ask("GET", "/v1/setup", A), [404, { error: "no setup" }]);
  assert.deepEqual(await put(A, 0, "one"), [200, { version: 1 }]);
  assert.deepEqual(await put(A, 1, "two"), [200, { version: 2 }]);
  assert.equal((await put(A, 1, "late"))[0], 409);
  assert.equal((await put(A, 0, "again"))[0], 409);
  assert.deepEqual(await ask("GET", "/v1/setup", A), [200, { version: 2, body: "two" }]);
});

test("two at the same moment: one wins", async () => {
  await put(A, 0, "one");
  const codes = (await Promise.all([put(A, 1, "x"), put(A, 1, "y")])).map((r) => r[0]).sort();
  assert.deepEqual(codes, [200, 409]);
});

test("nothing without the right proof", async () => {
  await put(A, 0, "one");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  const thief = { address: A.address, proof: B.proof };
  assert.equal((await ask("GET", "/v1/setup", thief))[0], 403);
  assert.equal((await put(thief, 1, "x"))[0], 403);
  assert.equal((await put(thief, 0, "x"))[0], 403);
  assert.equal((await ask("DELETE", "/v1/setup", thief))[0], 403);
  assert.equal((await ask("POST", "/v1/code", thief, { lookup: LOOKUP, sealed: "x" }))[0], 403);
  assert.equal((await ask("POST", "/v1/move", thief, { base: 1, ...B, body: "x", notes: {} }))[0], 403);
  assert.equal((await ask("GET", "/v1/setup", null))[0], 401);
  assert.deepEqual(await ask("GET", "/v1/setup", A), [200, { version: 1, body: "one" }]);
});

test("the proof itself is never stored", async () => {
  await put(A, 0, "one");
  assert.ok(!JSON.stringify(db.prepare("SELECT * FROM setups").all()).includes(A.proof));
});

test("a code works once, and a new one ends the old one", async () => {
  await put(A, 0, "one");
  assert.equal((await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id1" }))[0], 200);
  assert.deepEqual(await ask("POST", "/v1/join", null, { lookup: LOOKUP }), [200, { sealed: "id1" }]);
  assert.equal((await ask("POST", "/v1/join", null, { lookup: LOOKUP }))[0], 410);
  const second = "d".repeat(32), third = "e".repeat(32);
  await ask("POST", "/v1/code", A, { lookup: second, sealed: "id2" });
  await ask("POST", "/v1/code", A, { lookup: third, sealed: "id3" });
  assert.equal((await ask("POST", "/v1/join", null, { lookup: second }))[0], 410);
  assert.equal((await ask("POST", "/v1/join", null, { lookup: third }))[0], 200);
  assert.deepEqual(await ask("POST", "/v1/join", null, { lookup: "f".repeat(32) }), [404, { error: "no code" }]);
});

test("a code is too old after ten minutes", async () => {
  await put(A, 0, "one");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  db.exec("UPDATE codes SET until = until - 601");
  assert.equal((await ask("POST", "/v1/join", null, { lookup: LOOKUP }))[0], 410);
});

test("two TVs with the same code: one gets it", async () => {
  await put(A, 0, "one");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  const codes = (await Promise.all([1, 2].map(() => ask("POST", "/v1/join", null, { lookup: LOOKUP })))).map((r) => r[0]).sort();
  assert.deepEqual(codes, [200, 410]);
});

test("moving: all or nothing", async () => {
  await put(A, 0, "one");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  const body = { base: 1, ...B, body: "new", notes: { tv2: "note" } };
  assert.equal((await ask("POST", "/v1/move", A, { ...body, base: 5 }))[0], 409);
  assert.equal((await ask("GET", "/v1/setup", B))[0], 404);
  assert.equal((await ask("POST", "/v1/move", A, body))[0], 200);
  assert.deepEqual(await ask("GET", "/v1/setup", A), [200, { moved: { tv2: "note" } }]);
  assert.deepEqual(await ask("GET", "/v1/setup", B), [200, { version: 1, body: "new" }]);
  assert.equal((await put(A, 1, "x"))[0], 409);
  assert.equal((await ask("POST", "/v1/move", A, { ...body, address: "9".repeat(32) }))[0], 409);
  // A code from before must not lead a TV to the old place.
  assert.notEqual((await ask("POST", "/v1/join", null, { lookup: LOOKUP }))[0], 200);
});

test("moving onto somebody else's address changes nothing", async () => {
  await put(A, 0, "one"); await put(B, 0, "theirs");
  assert.notEqual((await ask("POST", "/v1/move", A, { base: 1, address: B.address, proof: A.proof, body: "new", notes: {} }))[0], 200);
  assert.deepEqual(await ask("GET", "/v1/setup", A), [200, { version: 1, body: "one" }]);
  assert.deepEqual(await ask("GET", "/v1/setup", B), [200, { version: 1, body: "theirs" }]);
});

test("deleting takes the codes too", async () => {
  await put(A, 0, "one");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  assert.equal((await ask("DELETE", "/v1/setup", A))[0], 200);
  assert.equal(db.prepare("SELECT (SELECT count(*) FROM setups) + (SELECT count(*) FROM codes) n").get().n, 0);
  assert.equal((await ask("DELETE", "/v1/setup", A))[0], 200);
});

test("rubbish is refused", async () => {
  for (const body of ["", "null", "{", "[]", { base: -1, body: "x" }, { base: 0 }, { base: 0, body: "not sealed!" }, { base: "0", body: "x" }]) {
    assert.equal((await ask("PUT", "/v1/setup", A, body))[0], 400, JSON.stringify(body));
  }
  assert.equal((await put(A, 0, "x".repeat(256 * 1024 + 1)))[0], 400);
  assert.equal((await put(A, 0, "x".repeat(400 * 1024)))[0], 413);
  assert.equal((await ask("GET", "/", null))[0], 404);
});

test("the limit stops guessing", async () => {
  env.JOIN_LIMIT = { limit: async () => ({ success: false }) };
  assert.equal((await ask("POST", "/v1/join", null, { lookup: LOOKUP }))[0], 429);
});

test("the night takes what nobody uses", async () => {
  await put(A, 0, "one"); await put(B, 0, "two");
  await ask("POST", "/v1/code", A, { lookup: LOOKUP, sealed: "id" });
  db.exec(`UPDATE setups SET used = '2020-01-01' WHERE address = '${A.address}'`);
  db.exec("UPDATE codes SET until = 1");
  await worker.scheduled({}, env);
  assert.equal((await ask("GET", "/v1/setup", A))[0], 404);
  assert.equal((await ask("GET", "/v1/setup", B))[0], 200);
  assert.equal(db.prepare("SELECT count(*) n FROM codes").get().n, 0);
});
