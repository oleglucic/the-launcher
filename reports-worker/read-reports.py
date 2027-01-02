"""
Read the TVs' reports as one short table per TV (laptop only; Wrangler must be logged in).

    python reports-worker/read-reports.py            # last 7 days
    python reports-worker/read-reports.py 30         # last 30 days

Per day: app version, frames and how many were late (per screen when the TV sends it),
start and open times, memory, crashes, warnings and errors (with where they happened),
network failures, the hero's sources, feature use, and the TV's setup (features on/off,
installed streaming apps). Crashes are listed in full under the table.

    python reports-worker/read-reports.py 7 --all    # also every other counter
    python reports-worker/read-reports.py 7 --films  # every film with its whole timeline
    python reports-worker/read-reports.py --file diagnostics.json   # one TV's own export (adb or phone page)

Released apps carry shortened method names. The build's mapping file turns them back: it's looked for
in ~/the-launcher-mappings/mapping-<version>.txt.gz, then on the GitHub release of that version.
"""
import gzip
import json
import os
import re
import subprocess
import sys
from datetime import date, timedelta

DB = "the-launcher-reports"
HERE = os.path.dirname(os.path.abspath(__file__))


def query(sql):
    out = subprocess.run(
        ["npx", "-y", "wrangler@4", "d1", "execute", DB, "--remote", "--json", "--command", sql],
        cwd=HERE, capture_output=True, text=True, encoding="utf-8", shell=(os.name == "nt"),
    )
    if out.returncode != 0:
        sys.exit("Wrangler failed:\n" + out.stderr[-800:])
    return json.loads(out.stdout)[0]["results"]


MAPPINGS = os.path.join(os.path.expanduser("~"), "the-launcher-mappings")
OURS = "app.thelauncher."
_maps = {}


def mapping(version):
    """{class as shipped: (real class, {method as shipped: [(first, last, real method, real first)]})} of a build."""
    if version in _maps:
        return _maps[version]
    out = _maps[version] = {}
    if not re.fullmatch(r"[\w.\-]+", version or ""):
        return out
    path = os.path.join(MAPPINGS, f"mapping-{version}.txt.gz")
    if not os.path.exists(path):
        os.makedirs(MAPPINGS, exist_ok=True)
        subprocess.run(["gh", "release", "download", f"v{version}", "--repo", "oleglucic/the-launcher", "--pattern", "mapping-*", "--dir", MAPPINGS],
                       capture_output=True)
    if not os.path.exists(path):
        return out
    methods = None
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#") or not line.strip() or line.lstrip().startswith("#"):
                continue
            if not line.startswith(" "):
                real, _, short = line.strip().rstrip(":").partition(" -> ")
                methods = {}
                out[short] = (real, methods)
            else:
                m = re.match(r"\s+(\d+):(\d+):\S+ ([^\s(]+)\([^)]*\)(?::(\d+))?(?::\d+)? -> (\S+)", line)
                if m and methods is not None:
                    methods.setdefault(m[5], []).append((int(m[1]), int(m[2]), m[3], int(m[4] or m[1])))
    return out


def real_place(version, cls, method, line):
    """The code's own class, method and line."""
    real, methods = mapping(version).get(cls, (cls, {}))
    for first, last, name, real_first in methods.get(method, []):
        if first <= line <= last:
            # A method taken over from another class names that class itself.
            owner, _, short = name.rpartition(".")
            return owner or real, short, real_first + (line - first)
    return real, method, line


def readable(version, text):
    """"IOException@hero.HeroRepository.a:12" -> "IOException@hero.HeroRepository.fetch:120"."""
    kind, at, place = text.rpartition("@")
    m = re.fullmatch(r"(.+)\.([^.:]+):(\d+)", place)
    if not m:
        return text
    cls, method, line = real_place(version, OURS + m[1], m[2], int(m[3]))
    return f"{kind}{at}{cls.removeprefix(OURS)}.{method}:{line}"


def film(f, whole):
    """One film: what was asked, every stream tried, and what went wrong."""
    facts = f.get("facts", {})
    waited = next((e.split()[-1] for e in f.get("events", []) if " wait_ms " in e), None)
    head = f"{f.get('hour', '?')}h {f.get('kind')} {f.get('seconds', 0) // 60} min, {f.get('end')}"
    if waited:
        head += f", picture after {int(waited) / 1000:.1f}s"
    print(f"      {head}" + ("  (" + ", ".join(f"{k} {v}" for k, v in facts.items()) + ")" if facts else ""))
    for g in f.get("legs", []):
        s = lambda k: g.get(k, 0)
        bits = [f"{g['n']}/{g['of']} {g['end']}: {g.get('picture', 'no picture')}, {g.get('sound', 'no sound')} -> {g.get('out', '?')}",
                f"link {s('linkMs') / 1000:.1f}s, picture {s('firstPictureMs') / 1000:.1f}s", f"played {s('playedS') // 60} min to {s('far')}%"]
        if s("stalls"):
            bits.append(f"STALLS {s('stalls')} ({s('stallMs') / 1000:.0f}s, worst {s('worstStallMs') / 1000:.0f}s)")
        if s("dropped"):
            bits.append(f"dropped {s('dropped')}")
        if s("soundDry"):
            bits.append(f"SOUND RAN OUT {s('soundDry')}x")
        if s("clockJumps"):
            bits.append(f"CLOCK JUMPED {s('clockJumps')}x, {s('clockOffMs')} ms altogether")
        if s("heldUpMs") > 500:
            bits.append(f"app held up {s('heldUpMs') / 1000:.1f}s")
        if "leastStoreMs" in g:
            bits.append(f"least store {g['leastStoreMs'] / 1000:.0f}s")
        if "aheadMs" in g:
            bits.append(f"pictures {g['aheadMs']} ms ahead")
        bits.append(f"file {s('fileMbit')} / net {s('netMbit')} Mbit/s, free memory {s('freeMemoryMb')} MB, heat {s('heat')}, {s('screenHz')} Hz, {g.get('decoder', '?')}")
        print("        " + "; ".join(bits))
        if whole and g.get("promised"):
            print(f"          promised: {g['promised']}")
    events = f.get("events", [])
    if not whole:
        events = [e for e in events if re.search(r"switch|error|fail|stall|rebuffer|sound_|clock|offline|refused|heavy|handover|tight|frozen|warn", e)]
    if events:
        print("        " + " | ".join(events[:200 if whole else 25]) + (f" (+{f['more']} left out)" if f.get("more") else ""))


def pct(janky, frames):
    return f"{100 * janky / frames:.0f}% of {frames}" if frames else "-"


def avg(stat):
    return f"{stat['sum'] / stat['count'] / 1000:.1f}s" if stat and stat.get("count") else "-"


# Feature groups: prefix -> label. Counts for the day (x N) or day averages for gauges (~N).
GROUPS = [
    ("hero", ["hero_play", "hero_info", "hero_trailer", "hero_watch_on", "hero_phone", "hero_soft:"]),
    ("hero sources", ["hero_src:", "hero_src_fail:", "hero_pool", "hero_fetch_ms", "hero_seen_left_out", "provider_"]),
    ("watch on", ["watch_on_"]),
    ("progress sent", ["progress_sent:", "mark_"]),
    ("simkl", ["simkl_", "progress_new_episodes"]),
    ("continue watching", ["continue_watching_", "progress_"]),
    ("quick settings", ["quick"]),
    ("settings", ["settings_open", "pin_", "setup_", "app_hide", "apps_hidden_by_default"]),
    ("nudges", ["ps_nudge"]),
    ("time of day", ["taste_play:"]),
    ("search and info page", ["search_", "title_", "library_", "badges_", "watchlist_fail"]),
    ("finding streams", ["streams_", "stream_addon_fail", "torbox_"]),
    ("preparing", ["prepare_"]),
    ("STOPPED, STUCK, SHORT OF MEMORY", ["exit:", "exit_", "frozen_", "memory_tight", "memory_low"]),
    ("pictures", ["image_"]),
    ("updates", ["update_"]),
    ("playing", ["player_open", "player_wait_ms", "player_first_frame_ms", "player_minutes", "player_choice:", "player_shows:", "player_decoder:", "player_memory_pss_kb", "watch_"]),
    ("PLAYER TROUBLE", ["player_failed", "player_find_failed:", "player_error:", "player_switch:", "player_sound_refused:", "player_rebuffer", "player_dropped_frames", "player_offline", "player_retry", "player_sound_", "player_codec_error", "player_load_error", "player_moved_by_itself"]),
    ("seek, skip, next", ["player_seek", "player_jump_ms", "player_skip", "player_next", "segments_"]),
    ("subtitles", ["subtitle_", "advisory_"]),
]
GAUGES = ("hero_src:", "hero_pool", "hero_fetch_ms", "hero_seen_left_out", "provider_items:", "simkl_watchlist",
          "simkl_seen", "simkl_library", "badges_pictures", "streams_listed", "streams_unchecked", "progress_new_episodes", "quick_inputs")
SHOWN = ("films", "frames", "memory_pss_kb", "start_cold_ms", "home_open_ms", "crash", "warn:", "error:", "net_", "ip_", "setup")


def fmt(key, stat):
    n = max(stat["count"], 1)
    if key.endswith("_ms") or key.startswith(("frozen_ms:", "net_ms:")):
        return f"{key.replace('_ms', '', 1) if ':' in key else key[:-3]} ~{stat['sum'] / n / 1000:.1f}s, worst {stat['max'] / 1000:.1f}s (x{stat['count']})"
    if key.endswith("_pss_kb"):
        return f"memory ~{stat['sum'] / n / 1024:.0f} MB, most {stat['max'] / 1024:.0f} MB"
    if key.endswith("_mbit"):
        return f"{key[:-5]} ~{stat['sum'] / n:.0f} Mbit/s"
    if key == "player_minutes":
        return f"{stat['sum']} minutes"
    if key.startswith(GAUGES) and not key.endswith("_fail") and "fail" not in key:
        return f"{key} ~{stat['sum'] / max(stat['count'], 1):.0f}"
    return f"{key} x{stat['count']}"


def main():
    show_all = "--all" in sys.argv
    whole = "--films" in sys.argv
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if "--file" in sys.argv:
        with open(args[0], encoding="utf-8") as f:
            e = json.load(f)
        films = e.get("films", {})
        rows = [{"install": "export", "device": e.get("device"), "android": e.get("android"), "app": e.get("app"), "kind": "summary", "title": d,
                 "received": d, "body": json.dumps({**(b if isinstance(b, dict) else {}), "films": films.get(d, [])})} for d, b in sorted(e.get("days", {}).items())[-7:]]
    else:
        days = int(args[0]) if args else 7
        since = (date.today() - timedelta(days=days)).isoformat()
        rows = query(
            "SELECT install, device, android, app, kind, title, body, received FROM reports "
            f"WHERE received >= '{since}' ORDER BY install, received"
        )
        # "2026-12-31 so far" is sent during the day: only the newest of a day counts, the finished day most of all.
        newest = {}
        for r in rows:
            if r["kind"] == "summary":
                newest[(r["install"], r["title"][:10])] = r
        rows = [r for r in rows if r["kind"] != "summary" or newest[(r["install"], r["title"][:10])] is r]
    by_tv = {}
    for r in rows:
        by_tv.setdefault((r["install"], r["device"], r["android"]), []).append(r)

    for (install, device, android), reports in by_tv.items():
        print(f"\n== {device} (Android API {android}), install {install[:8]}")
        for r in reports:
            if r["kind"] != "summary":
                continue
            # The launcher leaves out what is 0.
            b = {k: {"count": 0, "sum": 0, "max": 0, **v} if isinstance(v, dict) and ("count" in v or "sum" in v or "max" in v) else v
                 for k, v in (json.loads(r["body"]) if r["body"] else {}).items()}
            c = lambda k: (b.get(k) or {}).get("count", 0)
            screens = sorted(k.split(":", 1)[1] for k in b if k.startswith("frames:"))
            late = ", ".join(f"{s} {pct(c('frames_janky:' + s), c('frames:' + s))}" for s in screens) \
                or pct(c("frames_janky"), c("frames"))
            mem = b.get("memory_pss_kb")
            mem = f"{mem['sum'] / mem['count'] / 1024:.0f} MB" if mem and mem.get("count") else "-"
            print(f"  {r['title']}  v{r['app']}")
            print(f"    late frames: {late}")
            print(f"    cold start {avg(b.get('start_cold_ms'))}, Home opens {avg(b.get('home_open_ms'))}, memory {mem}")
            setup = b.get("setup") or {}
            if setup:
                on = [k for k, v in setup.items() if v is True]
                off = [k for k, v in setup.items() if v is False]
                rest = [f"{k}={v}" for k, v in setup.items() if not isinstance(v, bool) and v not in ([], 0, "")]
                print(f"    setup: on {', '.join(on) or '-'}; off {', '.join(off) or '-'}; {'; '.join(map(str, rest))}")
            crashes = c("crash")
            errors = {readable(r["app"], k[6:]): v["count"] for k, v in b.items() if k.startswith("error:")}
            warns = {readable(r["app"], k[5:]): v["count"] for k, v in b.items() if k.startswith("warn:")}
            nets = {k[4:]: v["count"] for k, v in b.items() if k.startswith("net_") and not k.startswith("net_ms:")}
            if crashes:
                print(f"    CRASHES: {crashes}")
            if errors:
                print("    ERRORS: " + ", ".join(f"{k} x{n}" for k, n in sorted(errors.items())))
            if warns:
                print("    warnings: " + ", ".join(f"{k} x{n}" for k, n in sorted(warns.items())))
            used = set()
            for label, prefixes in GROUPS:
                keys = sorted(k for k in b if k.startswith(tuple(prefixes)) and k not in used)
                used.update(keys)
                if keys:
                    print(f"    {label}: " + ", ".join(fmt(readable(r["app"], k.replace("frozen_at:", "frozen_at@")), b[k]) for k in keys))
            if show_all:
                other = sorted(k for k in b if k not in used and not k.startswith(SHOWN) and isinstance(b[k], dict) and "count" in b[k])
                if other:
                    print("    other: " + ", ".join(fmt(k, b[k]) for k in other))
            if nets:
                print("    network: " + ", ".join(f"{k} x{n}" for k, n in sorted(nets.items())))
            slow = sorted(((k[7:], v) for k, v in b.items() if k.startswith("net_ms:")), key=lambda kv: -kv[1]["sum"] / max(kv[1]["count"], 1))
            if slow:
                print("    answers: " + ", ".join(f"{k} ~{v['sum'] / max(v['count'], 1) / 1000:.1f}s, worst {v['max'] / 1000:.1f}s (x{v['count']})" for k, v in slow))
            if b.get("films"):
                print(f"    FILMS: {len(b['films'])}" + (f" (+{b['films_left_out']} not sent)" if b.get("films_left_out") else ""))
                for f in b["films"]:
                    film(f, whole)
        for r in reports:
            if r["kind"] == "crash":
                b = json.loads(r["body"])
                top = ["{}.{}:{}".format(*real_place(r["app"], f["module"], f["function"], f["lineno"])) for f in b.get("frames", [])[:12]]
                print(f"  CRASH {r['received'][:16]} v{r['app']}: {mapping(r['app']).get(r['title'], (r['title'],))[0]}: {b.get('message', '')[:200]}")
                for t in top:
                    print(f"      at {t}")


if __name__ == "__main__":
    main()
