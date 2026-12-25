"""The phone as somebody holding it has it: what is on the glass, whichever app drew it, and a finger.

What is on the glass is read the way a screen reader does, so it works on the build people install.
"""
import re, struct, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.garrietta.crescent"
IME = PKG + "/.CrescentIME"


def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=180)
    return r.stdout if raw else (r.stdout + r.stderr).decode("utf-8", "replace")


class Report:
    """What was looked at and how it was, on the console and in <out>/<name>.txt."""

    def __init__(self, name, out):
        self.name, self.out, self.wrong = name, out, []
        self.file = open(f"{out}/{name}.txt", "w")

    def say(self, s):
        print(f"{self.name}:", s, flush=True)
        self.file.write(s + "\n")
        self.file.flush()

    def check(self, what, ok, detail=""):
        self.say(("ok    " if ok else "WRONG ") + what + ("" if ok or not detail else ": " + str(detail)))
        if not ok:
            self.wrong.append(what)
        return bool(ok)

    def shot(self, name):
        with open(f"{self.out}/shots/{self.name}_{name}.png", "wb") as f:
            f.write(adb("exec-out", "screencap", "-p", raw=True))

    def end(self):
        self.say("%d wrong" % len(self.wrong))
        sys.exit(1 if self.wrong else 0)


def calm():
    """An app that stalled while Android was starting leaves a dialog over everything."""
    for _ in range(6):
        who = re.search(r"Application Not Responding: ([\w.]+)", adb("shell", "dumpsys", "window", "windows"))
        if not who:
            return
        adb("shell", "am", "force-stop", who.group(1))
        time.sleep(3)


def choose():
    """Makes Crescent the keyboard. Android needs a moment to notice a new one."""
    for _ in range(8):
        adb("shell", "ime", "enable", IME)
        adb("shell", "ime", "set", IME)
        time.sleep(1)
        if IME in adb("shell", "settings", "get", "secure", "default_input_method"):
            return


def screen(w, h):
    adb("shell", "wm", "size", f"{w}x{h}")
    adb("shell", "wm", "density", "420")
    time.sleep(3)


def glass():
    """Everything there is to see, touch or have read out."""
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "--windows", "/sdcard/glass.xml")
        try:
            return list(ET.fromstring(adb("exec-out", "cat", "/sdcard/glass.xml", raw=True)).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def box(n):
    return list(map(int, re.findall(r"-?\d+", n.get("bounds"))))


def says(n):
    return n.get("text") or n.get("content-desc") or ""


def find(nodes, what, package=PKG):
    """The thing that says [what]. Compare with None: Python takes an element without children for false."""
    return next((n for n in nodes if says(n) == what and (package is None or n.get("package") == package)), None)


def tap(n):
    a, b, c, d = box(n)
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))


def look(area):
    """What is really drawn there, as the colours of its pixels."""
    raw = adb("exec-out", "screencap", raw=True)
    w, h, _, _ = struct.unpack("<4I", raw[:16])
    a, b, c, d = area
    return [tuple(raw[16 + 4 * (y * w + x):][:3]) for y in range(max(b, 0), min(d, h)) for x in range(max(a, 0), min(c, w))]
