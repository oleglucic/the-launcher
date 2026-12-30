package app.thelauncher.settings

/** The phone setup page (served by [SetupServer]). Plain HTML + a little JS, no external assets. */
internal object SetupPage {
	fun html(key: String): String = """
<!doctype html>
<html lang="en"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>setl setup</title>
<style>
  :root { color-scheme: dark; }
  body { margin: 0; font: 16px/1.45 system-ui, sans-serif; background: #000; color: #f2f2f2; }
  main { max-width: 560px; margin: 0 auto; padding: 28px 20px 60px; }
  h1 { font: 700 30px system-ui, sans-serif; letter-spacing: -0.03em; margin: 0 0 4px; }
  p.lead { color: #9a9a9a; margin: 0 0 28px; }
  section { background: #101112; border: 1px solid #1f1f1f; border-radius: 8px; padding: 18px; margin-bottom: 16px; }
  h2 { font-size: 15px; font-weight: 600; margin: 0 0 10px; }
  label { display: block; font-size: 13px; color: #9a9a9a; margin: 12px 0 6px; }
  input[type=text], input[type=password] { width: 100%; box-sizing: border-box; padding: 11px 12px; border-radius: 6px;
    border: 1px solid #2a2a2a; background: #0a0a0a; color: #fff; font-size: 15px; }
  button { margin-top: 14px; padding: 11px 16px; border: 0; border-radius: 6px; background: #fff; color: #000; font-weight: 600; font-size: 15px; }
  button.secondary { background: #1e1e1e; color: #fff; }
  label.filebtn { display: inline-block; margin: 14px 0 0 8px; padding: 11px 16px; border-radius: 6px; background: #1e1e1e; color: #fff; font-weight: 600; font-size: 15px; }
  .cat { display: flex; gap: 10px; align-items: center; padding: 7px 0; border-bottom: 1px solid #1a1a1a; }
  .cat small { color: #8a8a8a; }
  .hint { font-size: 13px; color: #8a8a8a; margin-top: 8px; }
  #toast { position: fixed; left: 50%; bottom: 20px; transform: translateX(-50%); background: #fff; color: #000;
    padding: 10px 16px; border-radius: 6px; font-weight: 600; display: none; }
</style></head>
<body><main>
  <h1>setl</h1>
  <p class="lead">Settings are saved on your TV only.</p>

  <section>
    <h2>Top picks (hero)</h2>
    <label for="url">Stremio addon manifest URL</label>
    <input id="url" type="text" placeholder="https://…/manifest.json" autocomplete="off" autocapitalize="off" spellcheck="false">
    <button class="secondary" onclick="loadCatalogs()">Load catalogs</button>
    <div id="cats"></div>
    <p class="hint">Tick the catalogs to mix in the hero. All ticked = every catalog.</p>
  </section>

  <section>
    <h2>More addons (optional)</h2>
    <label for="addons">One manifest URL per line; add |Catalog,Names to pick catalogs</label>
    <textarea id="addons" rows="3" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px" autocapitalize="off" spellcheck="false" placeholder="https://…/manifest.json"></textarea>
    <p class="hint">Their catalogs are mixed into the hero with the main addon (up to 5).</p>
  </section>

  <section>
    <h2>Home</h2>
    <label for="hero_layout">Hero</label>
    <select id="hero_layout" class="x" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px"><option value="full">Full screen</option><option value="classic">Classic</option></select>
    <label><input type="checkbox" class="x" id="service_slides"> Popular on your streaming apps (Netflix, HBO Max, Disney+, Prime Video, Apple TV)</label>
    <label for="play_button">Play button opens</label>
    <select id="play_button" class="x" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px"><option value="service">Streaming app on this TV first (Netflix, …), else Nuvio</option><option value="nuvio">Nuvio first, else the streaming app</option><option value="nuvio_only">Nuvio only</option></select>
    <label><input type="checkbox" class="x" id="watchlist_hero"> Simkl watchlist in the hero</label>
    <label><input type="checkbox" class="x" id="hide_seen"> Hide what you've watched (Simkl)</label>
    <label><input type="checkbox" class="x" id="time_of_day"> Time-of-day mix (learned on the TV only)</label>
    <label><input type="checkbox" class="x" id="ps_nudge"> "PlayStation is on" card</label>
    <label><input type="checkbox" class="x" id="spoiler_free"> Spoiler-free Continue watching</label>
    <label for="settings_button">Remote's Settings button opens</label>
    <select id="settings_button" class="x" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px"><option value="panel">Quick settings</option><option value="settings">TV Settings</option></select>
  </section>

  <section>
    <h2>Player (optional)</h2>
    <label for="streams">Your sources, one per line: stream addons (…/manifest.json) or a Torznab address (…/api)</label>
    <textarea id="streams" rows="3" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px" autocapitalize="off" spellcheck="false" placeholder="https://…/manifest.json"></textarea>
    <label for="subs">Your subtitle addons (optional), one per line</label>
    <textarea id="subs" rows="2" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px" autocapitalize="off" spellcheck="false" placeholder="https://…/manifest.json"></textarea>
    <div id="credits"></div>
    <label for="badges">Your own quality badges (optional): link to a Fusion or Nuvio badge list (Pastebin and GitHub work too)</label>
    <input id="badges" type="text" inputmode="url" autocapitalize="off" autocomplete="off" spellcheck="false" placeholder="https://…/badges.json">
    <label for="badgefile">Or a badge file (.json) from this device</label>
    <input id="badgefile" type="file" accept=".json,.txt,application/json,text/plain" onchange="badgePack(this)">
    <button class="secondary" onclick="browse()">Browse addons</button>
    <div id="browse"></div>
    <p class="hint">Best set up without any debrid key: they only list releases, TorBox says which are ready and setl picks. Needs a TorBox account with a paid plan, connected on the TV in setl settings. The launcher comes without any stream addon: you add your own, and use them for what you may watch.</p>
  </section>

  <section>
    <h2>MDBList (optional)</h2>
    <label for="mdb">Your MDBList API key</label>
    <input id="mdb" type="password" placeholder="Free at mdblist.com → Preferences" autocomplete="off">
    <p class="hint">What you watch in setl's player is also marked on MDBList. Enter - to remove the key. Simkl is connected on the TV.</p>
  </section>

  <section>
    <h2>TMDB (optional)</h2>
    <label for="tmdb">Your TMDB API key (v3)</label>
    <input id="tmdb" type="password" placeholder="Leave empty to use the addon's artwork" autocomplete="off">
    <p class="hint">Adds textless backdrops and title logos. Free at themoviedb.org → Settings → API.</p>
  </section>

  <section>
    <h2>Weather location</h2>
    <p class="hint" id="locnow">Detecting…</p>
    <label for="city">Wrong place? Search your town</label>
    <input id="city" type="text" placeholder="e.g. Čačak" autocomplete="off">
    <button class="secondary" onclick="findPlace()">Search</button>
    <button class="secondary" onclick="useAuto()">Use automatic</button>
    <div id="places"></div>
  </section>

  <section>
    <h2>Translation (optional)</h2>
    <label for="mskey">Microsoft Translator key</label>
    <input id="mskey" type="password" placeholder="Leave empty to use the free fallback" autocomplete="off">
    <label for="msregion">Region</label>
    <input id="msregion" type="text" placeholder="e.g. westeurope" autocomplete="off" autocapitalize="off">
    <p class="hint">Used when the TV is in Serbian, for descriptions and photo captions only available in English. Free tier: 2 million characters a month (Azure portal → Translator).</p>
  </section>

  <section>
    <h2>Screensaver photos</h2>
    <label class="cat"><input type="checkbox" class="src" value="bing"> <span>Bing photo of the day</span></label>
    <label class="cat"><input type="checkbox" class="src" value="reddit"> <span>Reddit EarthPorn + CityPorn (blocked by Reddit right now)</span></label>
    <label class="cat"><input type="checkbox" class="src" value="wikimedia"> <span>Wikimedia picture of the day</span></label>
    <label class="cat"><input type="checkbox" class="src" value="unsplash"> <span>Unsplash (needs your key)</span></label>
    <label for="mix">Show</label>
    <select id="mix" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px">
      <option value="photos">Photos only</option>
      <option value="both">Photos and movie art</option>
      <option value="movies">Movie art only</option>
    </select>
    <label for="secs">Each image stays</label>
    <select id="secs" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px">
      <option value="30">30 seconds</option>
      <option value="60">1 minute</option>
      <option value="120">2 minutes</option>
      <option value="300">5 minutes</option>
    </select>
    <label for="cap">Place and credit</label>
    <select id="cap" style="width:100%;padding:11px 12px;border-radius:6px;border:1px solid #2a2a2a;background:#0a0a0a;color:#fff;font-size:15px">
      <option value="brief">A few seconds, then hidden</option>
      <option value="always">Always shown</option>
    </select>
    <label for="unsplash">Unsplash Access Key (optional)</label>
    <input id="unsplash" type="password" placeholder="Free at unsplash.com/developers" autocomplete="off">
    <p class="hint">While Spotify plays, the screensaver shows the album instead.</p>
  </section>

  <section>
    <h2>Copy setup to another TV</h2>
    <p class="hint">Download the setup here, then open this page on the other TV and load it. Addons, catalogs, screensaver, dock, hidden apps and shows, every setting. The file holds your addon addresses: keep it private.</p>
    <label class="cat"><input type="checkbox" id="allsetup"> <span>With keys and sign-ins (TorBox, Simkl)</span></label>
    <p class="hint">The other TV then works at once. Whoever has that file can use your accounts, so delete it when you're done. Spotify has to be connected on each TV.</p>
    <button class="secondary" onclick="downloadSetup()">Download setup</button>
    <label class="secondary filebtn">Load setup<input type="file" accept=".json,application/json" onchange="loadSetup(this)" hidden></label>
  </section>

  <section>
    <h2>Diagnostics</h2>
    <p class="hint">Start times, memory, smoothness, crashes and a log, kept on the TV only (30 days). Opens as a file you can save or send.</p>
    <button class="secondary" onclick="window.open('/api/diagnostics?k=' + K)">Download diagnostics</button>
  </section>

  <button onclick="save()">Save to TV</button>
  <div id="toast"></div>
</main>
<script>
const K = "$key";
const api = (p, body) => fetch(p + "?k=" + K, body ? { method: "POST", body: JSON.stringify(body) } : {}).then(r => r.json());
let chosen = [];
async function downloadSetup() {
  const all = document.getElementById("allsetup").checked;
  const text = await fetch("/api/setup?k=" + K + (all ? "&all=1" : "")).then(r => r.text());
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([text], { type: "application/json" }));
  a.download = all ? "setl-setup-with-accounts.json" : "setl-setup.json";
  a.click();
}
async function loadSetup(input) {
  const file = input.files[0]; if (!file) return;
  const r = await fetch("/api/setup?k=" + K, { method: "POST", body: await file.text() }).then(r => r.json());
  input.value = "";
  if (r.error) { toast(r.error); return; }
  toast("Loaded " + r.count + " settings. Reopening…");
  setTimeout(() => location.reload(), 1200);
}
function toast(t) { const e = document.getElementById("toast"); e.textContent = t; e.style.display = "block"; setTimeout(() => e.style.display = "none", 2500); }
function render(cats) {
  const box = document.getElementById("cats"); box.innerHTML = "";
  cats.forEach((c, i) => {
    const row = document.createElement("label"); row.className = "cat";
    const on = chosen.length === 0 || chosen.includes(c.name);
    row.innerHTML = '<input type="checkbox" data-name="' + c.name.replace(/"/g, "&quot;") + '"' + (on ? " checked" : "") + '> <span></span> <small></small>';
    row.querySelector("span").textContent = c.name; row.querySelector("small").textContent = c.type;
    box.appendChild(row);
  });
}
function showLoc(s) {
  const e = document.getElementById("locnow");
  if (s.location_manual) e.textContent = "Using " + s.location_manual + " (set by you)" + (s.location_auto ? ". Detected: " + s.location_auto : "");
  else e.textContent = s.location_auto ? "Detected: " + s.location_auto : "Not detected yet. Search your town below.";
}
async function findPlace() {
  const q = document.getElementById("city").value.trim();
  const r = await api("/api/places", { q });
  if (r.error) return toast(r.error);
  const box = document.getElementById("places"); box.innerHTML = "";
  if (!r.places.length) return toast("No match, try another spelling");
  r.places.forEach(p => {
    const b = document.createElement("button"); b.className = "secondary"; b.style.display = "block"; b.style.width = "100%"; b.style.textAlign = "left";
    b.textContent = p.name;
    b.onclick = async () => {
      const s = await api("/api/location", { lat: String(p.lat), lon: String(p.lon), name: p.name });
      if (s.error) return toast(s.error);
      box.innerHTML = ""; toast("Weather now for " + p.name.split(",")[0]);
      api("/api/state").then(showLoc);
    };
    box.appendChild(b);
  });
}
async function useAuto() {
  const s = await api("/api/location", { auto: "true" });
  toast(s.error || ("Automatic: " + (s.name || "detecting…")));
  api("/api/state").then(showLoc);
}
async function loadCatalogs() {
  const url = document.getElementById("url").value.trim();
  if (!url) return toast("Paste the manifest URL first");
  const r = await api("/api/catalogs", { url });
  if (r.error) return toast(r.error);
  render(r.catalogs);
}
// Stremio's own public catalogue of community addons; nothing here is picked or run by the launcher.
async function browse() {
  const box = document.getElementById("browse"); box.textContent = "Loading…";
  const r = await api("/api/addons").catch(() => ({ error: "Couldn't load the list, try again" }));
  box.innerHTML = "";
  if (r.error) return toast(r.error);
  const note = document.createElement("p"); note.className = "hint";
  note.textContent = "Community addons from Stremio's public catalogue. Each one is made and run by its own author, credited below, not by setl.";
  box.appendChild(note);
  r.addons.forEach(a => {
    const row = document.createElement("div"); row.style = "padding:10px 0;border-bottom:1px solid #1a1a1a";
    const name = document.createElement("div"); name.style.fontWeight = "600"; name.textContent = a.name;
    const by = document.createElement("small"); by.style.color = "#8a8a8a"; by.textContent = [a.what, a.host].join(" · ");
    const text = document.createElement("p"); text.className = "hint"; text.textContent = a.description;
    row.append(name, by, text);
    if (a.url) {
      const b = document.createElement("button"); b.className = "secondary"; b.style.marginTop = "0"; b.textContent = "Add";
      b.onclick = () => {
        const t = document.getElementById(a.subtitles ? "subs" : "streams");
        if (!t.value.includes(a.url)) t.value = (t.value.trim() + "\n" + a.url).trim();
        b.textContent = "Added"; toast("Added. Press Save to TV when done");
      };
      row.appendChild(b);
    }
    if (a.setup) {
      const l = document.createElement("a"); l.href = a.setup; l.target = "_blank"; l.rel = "noreferrer"; l.textContent = "Set it up on its own page, then paste its link above";
      l.style = "color:#fff;font-size:14px;margin-left:" + (a.url ? "12px" : "0"); row.appendChild(l);
    }
    box.appendChild(row);
  });
}
// Who runs what the user added. Asked by the TV, which sends back names and websites only.
async function credits() {
  const box = document.getElementById("credits");
  const r = await api("/api/sources").catch(() => ({}));
  box.innerHTML = "";
  if (!r.sources || !r.sources.length) return;
  const note = document.createElement("p"); note.className = "hint";
  note.textContent = "With thanks to the sources you added. Each is made and run by its own author, not by setl:";
  box.appendChild(note);
  r.sources.forEach(s => {
    const row = document.createElement("p"); row.className = "hint"; row.style.margin = "4px 0";
    const l = document.createElement("a"); l.href = "https://" + s.host; l.target = "_blank"; l.rel = "noreferrer"; l.style.color = "#fff"; l.textContent = s.name;
    row.append(l, " · " + s.host + (s.answers ? "" : " · not answering right now"));
    box.appendChild(row);
  });
}
let pack = "", badgeLink = "";
async function badgePack(input) {
  const text = input.files[0] ? (await input.files[0].text()).trim() : "";
  if (text.length > 45000) { input.value = ""; pack = ""; return toast("This file is too big. Use a link instead."); }
  pack = text;
  if (pack) toast("Press Save to put these badges on the TV.");
}
async function save() {
  const boxes = [...document.querySelectorAll("#cats input")];
  const picked = boxes.filter(b => b.checked).map(b => b.dataset.name);
  const names = (boxes.length && picked.length < boxes.length) ? [...new Set(picked)].join("|") : "";
  const body = { catalog_url: document.getElementById("url").value.trim(), catalog_names: names };
  const tmdb = document.getElementById("tmdb").value.trim(); if (tmdb) body.tmdb_key = tmdb;
  body.screensaver_sources = [...document.querySelectorAll(".src")].filter(b => b.checked).map(b => b.value).join(",");
  body.screensaver_mix = document.getElementById("mix").value;
  body.screensaver_seconds = document.getElementById("secs").value;
  body.screensaver_caption = document.getElementById("cap").value;
  const mk = document.getElementById("mskey").value.trim(); if (mk) body.translator_key = mk;
  const mr = document.getElementById("msregion").value.trim(); if (mr) body.translator_region = mr;
  const us = document.getElementById("unsplash").value.trim(); if (us) body.unsplash_key = us;
  body.extra_addons = document.getElementById("addons").value.trim();
  body.stream_addons = document.getElementById("streams").value.trim();
  const bl = document.getElementById("badges").value.trim();
  if (pack) body.badges_url = pack; else if (bl || badgeLink) body.badges_url = bl;
  body.subtitle_addons = document.getElementById("subs").value.trim();
  const md = document.getElementById("mdb").value.trim(); if (md) body.mdblist_key = md;
  body.extras = {};
  document.querySelectorAll(".x").forEach(e => body.extras[e.id] = e.type === "checkbox" ? (e.checked ? "on" : "off") : e.value);
  const r = await api("/api/save", body);
  toast(r.error || "Saved. The TV updates when you go back to Home.");
  if (!r.error) credits();
}
api("/api/state").then(s => {
  document.getElementById("url").value = s.catalog_url || "";
  chosen = s.catalog_names || [];
  if (s.tmdb_set) document.getElementById("tmdb").placeholder = "Saved (enter a new key to replace)";
  if (s.catalog_url) loadCatalogs();
  showLoc(s);
  if (s.translator_set) document.getElementById("mskey").placeholder = "Saved (enter a new key to replace)";
  document.getElementById("msregion").value = s.translator_region || "";
  const srcs = (s.screensaver_sources || "").split(",");
  document.querySelectorAll(".src").forEach(b => b.checked = srcs.includes(b.value));
  document.getElementById("mix").value = s.screensaver_mix || "photos";
  document.getElementById("secs").value = s.screensaver_seconds || "60";
  document.getElementById("cap").value = s.screensaver_caption || "brief";
  document.getElementById("addons").value = s.extra_addons || "";
  document.getElementById("streams").value = s.stream_addons || "";
  document.getElementById("badges").value = badgeLink = s.badges_url || "";
  if (s.badges_file) document.getElementById("badges").placeholder = "Your badge file is on the TV (enter - to remove it)";
  document.getElementById("subs").value = s.subtitle_addons || "";
  if (s.stream_addons || s.subtitle_addons) credits();
  if (s.mdblist_set) document.getElementById("mdb").placeholder = "Saved (enter a new key to replace)";
  const ex = s.extras || {};
  document.querySelectorAll(".x").forEach(e => { const v = ex[e.id]; if (e.type === "checkbox") e.checked = v === "on"; else if (v) e.value = v; });
  if (s.unsplash_set) document.getElementById("unsplash").placeholder = "Saved (enter a new key to replace)";
});
</script>
</body></html>
""".trimIndent()
}
