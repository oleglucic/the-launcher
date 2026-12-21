"""
Read the TVs' reports as one short table per TV (laptop only; Wrangler must be logged in).

    python reports-worker/read-reports.py            # last 7 days
    python reports-worker/read-reports.py 30         # last 30 days

Per day: app version, frames and how many were late (per screen when the TV sends it),
start and open times, memory, crashes, warnings and errors (with where they happened),
network failures, the hero's sources, feature use, and the TV's setup (features on/off,
installed streaming apps). Crashes are listed in full under the table.

    python reports-worker/read-reports.py 7 --all    # also every other counter
"""
import json
import os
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


def pct(janky, frames):
    return f"{100 * janky / frames:.0f}% of {frames}" if frames else "-"


def avg(stat):
    return f"{stat['sum'] / stat['count'] / 1000:.1f}s" if stat and stat.get("count") else "-"


# Feature groups: prefix -> label. Counts for the day (x N) or day averages for gauges (~N).
GROUPS = [
    ("hero", ["hero_play", "hero_info", "hero_trailer", "hero_watch_on", "hero_phone", "hero_soft:"]),
    ("hero sources", ["hero_src:", "hero_src_fail:", "hero_pool", "hero_fetch_ms", "hero_seen_left_out", "provider_"]),
    ("watch on", ["watch_on_"]),
    ("simkl", ["simkl_", "progress_new_episodes"]),
    ("continue watching", ["continue_watching_open", "progress_"]),
    ("quick settings", ["quick"]),
    ("settings", ["settings_open", "pin_", "setup_", "app_hide", "apps_hidden_by_default"]),
    ("nudges", ["ps_nudge"]),
    ("time of day", ["taste_play:"]),
]
GAUGES = ("hero_src:", "hero_pool", "hero_fetch_ms", "hero_seen_left_out", "provider_items:", "simkl_watchlist",
          "simkl_seen", "progress_new_episodes", "quick_inputs")
SHOWN = ("frames", "memory_pss_kb", "start_cold_ms", "home_open_ms", "crash", "warn:", "error:", "net_", "setup")


def fmt(key, stat):
    if key.startswith(GAUGES) and not key.endswith("_fail") and "fail" not in key:
        return f"{key} ~{stat['sum'] / max(stat['count'], 1):.0f}"
    return f"{key} x{stat['count']}"


def main():
    show_all = "--all" in sys.argv
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    days = int(args[0]) if args else 7
    since = (date.today() - timedelta(days=days)).isoformat()
    rows = query(
        "SELECT install, device, android, app, kind, title, body, received FROM reports "
        f"WHERE received >= '{since}' ORDER BY install, received"
    )
    by_tv = {}
    for r in rows:
        by_tv.setdefault((r["install"], r["device"], r["android"]), []).append(r)

    for (install, device, android), reports in by_tv.items():
        print(f"\n== {device} (Android API {android}), install {install[:8]}")
        for r in reports:
            if r["kind"] != "summary":
                continue
            b = json.loads(r["body"]) if r["body"] else {}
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
            errors = {k[6:]: v["count"] for k, v in b.items() if k.startswith("error:")}
            warns = {k[5:]: v["count"] for k, v in b.items() if k.startswith("warn:")}
            nets = {k[4:]: v["count"] for k, v in b.items() if k.startswith("net_")}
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
                    print(f"    {label}: " + ", ".join(fmt(k, b[k]) for k in keys))
            if show_all:
                other = sorted(k for k in b if k not in used and not k.startswith(SHOWN) and isinstance(b[k], dict) and "count" in b[k])
                if other:
                    print("    other: " + ", ".join(fmt(k, b[k]) for k in other))
            if nets:
                print("    network: " + ", ".join(f"{k} x{n}" for k, n in sorted(nets.items())))
        for r in reports:
            if r["kind"] == "crash":
                b = json.loads(r["body"])
                top = [f"{f['module']}.{f['function']}:{f['lineno']}" for f in b.get("frames", [])[:5]]
                print(f"  CRASH {r['received'][:16]} v{r['app']}: {r['title']}: {b.get('message', '')[:200]}")
                for t in top:
                    print(f"      at {t}")


if __name__ == "__main__":
    main()
