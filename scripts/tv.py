"""
Drive a TV over adb without screenshots: read the screen as text (UI dump) and press keys.

    python scripts/tv.py -s 192.168.0.20:5555 screen          # visible texts, focused one marked >>
    python scripts/tv.py -s IP:5555 keys down down ok         # press keys, then print the screen
    python scripts/tv.py -s IP:5555 focus "Quick settings"    # move focus (D-pad) until that text is focused
    python scripts/tv.py -s IP:5555 home | back | start <pkg/.Activity>

Keys: up down left right ok back home menu settings, or any KEYCODE_* name / number.
Compose texts show up in the dump through accessibility semantics; focus is read from
the 'focused' flag of the node or its nearest parent.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

KEYS = {"up": 19, "down": 20, "left": 21, "right": 22, "ok": 23, "back": 4, "home": 3, "menu": 82, "settings": 176}


def adb(serial, *args, text=True):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=text, encoding="utf-8" if text else None, errors="replace")
    return out.stdout


def dump(serial):
    adb(serial, "shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb(serial, "exec-out", "cat", "/sdcard/ui.xml")
    xml = xml[xml.find("<?xml"):] if "<?xml" in xml else xml
    try:
        return ET.fromstring(xml)
    except ET.ParseError:
        return None


def nodes(root):
    """(text, focused, bounds) for every node with text or a description, in screen order."""
    out = []

    def walk(n, focused_parent):
        f = focused_parent or n.get("focused") == "true"
        label = (n.get("text") or n.get("content-desc") or "").strip()
        if label:
            out.append((label, f, n.get("bounds", "")))
        for c in n:
            walk(c, f)

    walk(root, False)
    return out


def screen(serial, quiet=False):
    root = dump(serial)
    if root is None:
        print("(no dump: a video or secure screen may be in front)")
        return []
    items = nodes(root)
    top = adb(serial, "shell", "dumpsys", "activity", "activities")
    m = re.search(r"(?:mResumedActivity|topResumedActivity).*? ([\w.]+/[\w.$]+)", top)
    if not quiet:
        print(f"[{m.group(1) if m else '?'}]")
        for label, f, _ in items:
            print((">> " if f else "   ") + label.replace("\n", " ")[:90])
    return items


def press(serial, names):
    for k in names:
        code = KEYS.get(k.lower(), k if k.isdigit() else f"KEYCODE_{k.upper()}" if not k.upper().startswith("KEYCODE_") else k)
        adb(serial, "shell", "input", "keyevent", str(code))
        time.sleep(0.35)


def focus(serial, target, tries=25):
    """Walks the D-pad (down first, then right, then up/left) until [target] is focused."""
    for direction in ["down", "right", "up", "left"]:
        for _ in range(tries):
            items = screen(serial, quiet=True)
            if any(f and target.lower() in label.lower() for label, f, _ in items):
                screen(serial)
                return True
            before = [l for l, f, _ in items if f]
            press(serial, [direction])
            after = [l for l, f, _ in screen(serial, quiet=True) if f]
            if after == before:
                break
    print(f"Couldn't focus '{target}'")
    screen(serial)
    return False


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    a = sys.argv[1:]
    serial = a[a.index("-s") + 1] if "-s" in a else None
    if serial:
        i = a.index("-s"); a = a[:i] + a[i + 2:]
    if not serial or not a:
        sys.exit(__doc__)
    cmd, rest = a[0], a[1:]
    if cmd == "screen":
        screen(serial)
    elif cmd == "keys":
        press(serial, rest); time.sleep(0.5); screen(serial)
    elif cmd == "focus":
        focus(serial, " ".join(rest))
    elif cmd in ("home", "back"):
        press(serial, [cmd]); time.sleep(0.8); screen(serial)
    elif cmd == "start":
        adb(serial, "shell", "am", "start", "-n", rest[0]); time.sleep(1.5); screen(serial)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
