// The Launcher reports endpoint.
// POST /report  (header X-Report-Key = INGEST_KEY): store one crash or daily summary.
// GET  /export?token=VIEW_TOKEN&days=30[&kind=crash|summary] : raw JSON for analysis (what Claude reads).
// GET  /?token=VIEW_TOKEN : a minimal overview page.
// Data kept 180 days. Secrets: INGEST_KEY, VIEW_TOKEN (npx wrangler secret put …).

const MAX_BODY = 64 * 1024;
const KEEP_DAYS = 180;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/report") return ingest(request, env);
    if (request.method === "GET" && url.pathname === "/export") return exportJson(url, env);
    if (request.method === "GET" && url.pathname === "/") return dashboard(url, env);
    return new Response("Not found", { status: 404 });
  },
  // Daily clean-up (cron in wrangler.toml).
  async scheduled(_event, env) {
    await env.DB.prepare("DELETE FROM reports WHERE received < datetime('now', ?)").bind(`-${KEEP_DAYS} days`).run();
  },
};

async function ingest(request, env) {
  if (!env.INGEST_KEY || request.headers.get("X-Report-Key") !== env.INGEST_KEY) return new Response("Forbidden", { status: 403 });
  const text = await request.text();
  if (text.length > MAX_BODY) return new Response("Too large", { status: 413 });
  let r;
  try { r = JSON.parse(text); } catch { return new Response("Bad JSON", { status: 400 }); }
  if (!["crash", "summary"].includes(r.kind) || typeof r.install !== "string") return new Response("Bad report", { status: 400 });
  const s = (v, n) => (v == null ? null : String(v).slice(0, n));
  await env.DB.prepare(
    "INSERT INTO reports (received, kind, install, app, device, android, language, title, body) VALUES (datetime('now'), ?, ?, ?, ?, ?, ?, ?, ?)",
  ).bind(
    r.kind, s(r.install, 64), s(r.app, 40), s(r.device, 80), Number.isInteger(r.android) ? r.android : null,
    s(r.language, 8), s(r.title, 200), JSON.stringify(r.body ?? {}).slice(0, MAX_BODY),
  ).run();
  return new Response("ok");
}

async function exportJson(url, env) {
  if (!env.VIEW_TOKEN || url.searchParams.get("token") !== env.VIEW_TOKEN) return new Response("Forbidden", { status: 403 });
  const days = Math.min(Math.max(parseInt(url.searchParams.get("days") || "30", 10) || 30, 1), KEEP_DAYS);
  const kind = url.searchParams.get("kind");
  const sql = "SELECT id, received, kind, install, app, device, android, language, title, body FROM reports WHERE received >= datetime('now', ?)"
    + (kind ? " AND kind = ?" : "") + " ORDER BY id";
  const stmt = kind ? env.DB.prepare(sql).bind(`-${days} days`, kind) : env.DB.prepare(sql).bind(`-${days} days`);
  const rows = (await stmt.all()).results.map((r) => ({ ...r, body: safeParse(r.body) }));
  return Response.json({ days, count: rows.length, reports: rows }, { headers: { "cache-control": "no-store" } });
}

function safeParse(text) { try { return JSON.parse(text); } catch { return text; } }

async function dashboard(url, env) {
  if (!env.VIEW_TOKEN || url.searchParams.get("token") !== env.VIEW_TOKEN) return new Response("Forbidden", { status: 403 });
  const crashes = (await env.DB.prepare(
    "SELECT received, install, app, device, android, title, body FROM reports WHERE kind='crash' ORDER BY id DESC LIMIT 50",
  ).all()).results;
  const summaries = (await env.DB.prepare(
    "SELECT received, install, app, device, android, language, title, body FROM reports WHERE kind='summary' ORDER BY id DESC LIMIT 60",
  ).all()).results;
  const esc = (v) => String(v ?? "").replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
  const stat = (b, k) => { const x = b[k]; return x ? (x.count ? x : null) : null; };
  const row = (r) => {
    let b = {}; try { b = JSON.parse(r.body); } catch {}
    const start = stat(b, "start_cold_ms"), mem = stat(b, "memory_pss_kb"), fr = stat(b, "frames"), jank = stat(b, "frames_janky");
    const crashes = stat(b, "crash");
    return `<tr><td>${esc(r.title)}</td><td>${esc(r.device)} · API ${esc(r.android)}</td><td>${esc(r.app)}</td>
      <td>${start ? Math.round(start.sum / start.count) + " ms" : ""}</td>
      <td>${mem ? Math.round(mem.sum / mem.count / 1024) + " MB" : ""}</td>
      <td>${fr && jank ? (100 * jank.sum / fr.sum).toFixed(1) + " %" : ""}</td>
      <td>${crashes ? crashes.sum : 0}</td><td><details><summary>all</summary><pre>${esc(JSON.stringify(b, null, 1))}</pre></details></td></tr>`;
  };
  const crashRow = (r) => {
    let b = {}; try { b = JSON.parse(r.body); } catch {}
    const frames = (b.frames || []).slice(0, 12).map((f) => `${f.module}.${f.function} (${f.filename}:${f.lineno})`).join("\n");
    return `<tr><td>${esc(r.received)}</td><td>${esc(r.device)} · API ${esc(r.android)}</td><td>${esc(r.app)}</td>
      <td><b>${esc(r.title)}</b> ${esc(b.message)}<details><summary>stack</summary><pre>${esc(frames)}</pre></details></td></tr>`;
  };
  const html = `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>The Launcher reports</title>
<style>body{font:14px system-ui,sans-serif;margin:24px;background:#0e0f11;color:#eee}h1{font-weight:600}table{border-collapse:collapse;width:100%;margin-bottom:28px}
td,th{padding:6px 8px;border-bottom:1px solid #222;text-align:left;vertical-align:top}th{color:#999;font-weight:500}pre{white-space:pre-wrap;color:#aaa;font-size:12px}</style>
<h1>The Launcher reports</h1>
<h2>Crashes (latest 50)</h2><table><tr><th>When (UTC)</th><th>Device</th><th>Version</th><th>Error</th></tr>${crashes.map(crashRow).join("") || "<tr><td colspan=4>None</td></tr>"}</table>
<h2>Daily summaries</h2><table><tr><th>Day</th><th>Device</th><th>Version</th><th>Start</th><th>Memory</th><th>Janky</th><th>Crashes</th><th></th></tr>${summaries.map(row).join("") || "<tr><td colspan=8>None yet</td></tr>"}</table>`;
  return new Response(html, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" } });
}
