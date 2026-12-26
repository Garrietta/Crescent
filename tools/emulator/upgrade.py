#!/usr/bin/env python3
"""upgrade.py <the build people have> <this build> <out>: the update, as it happens on a phone.

Types on the release people have, folded and unfolded, installs this build over it, looks at every
key and types again, folds and unfolds once more, and goes back. Both APKs need the same build
number, so that either installs over the other. Reads the keyboard's own files, so adb has to be
allowed to be root: any google_apis emulator is.

Builds up to 48 left every key a place of its own, 49 drew them all to a standard, and since 50 that
is a choice (Prefs.evenKeys): over 49 every key goes back to its own place, once. What is typed where
they used to be has to be what was meant all the same.
"""
import json, math, re, struct, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.garrietta.crescent"
IME = PKG + "/.CrescentIME"
SCREENS = [("cover_port", 1248, 1972, "FULL"), ("main_land", 2392, 1804, "SPLIT")]
ROWS = {"r0": "qwertyuiop", "r1": "asdfghjkl", "r2": " zxcvbnm"}
old_apk, new_apk, out = sys.argv[1:4]
wrong = []
report = open(out + "/upgrade.txt", "w")


def say(s):
    print("upgrade:", s, flush=True)
    report.write(s + "\n")
    report.flush()


def check(what, ok, detail=""):
    say(("ok    " if ok else "WRONG ") + what + ("" if ok or not detail else ": " + str(detail)))
    if not ok:
        wrong.append(what)


def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=180)
    return r.stdout if raw else (r.stdout + r.stderr).decode("utf-8", "replace")


def page():
    for _ in range(6):
        adb("shell", "uiautomator", "dump", "/sdcard/up.xml")
        try:
            return list(ET.fromstring(adb("exec-out", "cat", "/sdcard/up.xml", raw=True)).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def middle(n):
    a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
    return (a + c) // 2, (b + d) // 2


def shown():
    return "mInputShown=true" in adb("shell", "dumpsys", "input_method")


def text_field():
    return next((n for n in page() if n.get("class") == "android.widget.EditText"), None)


def field():
    """Android's own settings search: a text field of somebody else's app that asks for the keyboard."""
    for app in ("com.google.android.settings.intelligence", "com.android.settings"):
        adb("shell", "am", "force-stop", app)
    adb("shell", "am", "start", "-W", "-a", "android.settings.APP_SEARCH_SETTINGS")
    time.sleep(3)
    f = text_field()
    if f is None:
        adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")
        time.sleep(3)
        for n in page():
            if re.match("search", (n.get("text") or n.get("content-desc") or ""), re.I):
                adb("shell", "input", "tap", *map(str, middle(n)))
                time.sleep(3)
                break
        f = text_field()
    if f is not None and not shown():
        adb("shell", "input", "tap", *map(str, middle(f)))
        time.sleep(2)
    return f is not None and shown()


def close():
    adb("shell", "input", "keyevent", "4")
    time.sleep(2.5)


def fit(posture, mode):
    raw = adb("exec-out", "cat", f"/data/data/{PKG}/files/ergo_{posture}.json", raw=True)
    try:
        m = json.loads(raw)["modes"][mode]
        return {"sig": m["sig"], "keys": {k[0]: k[1:] for k in m["cur"]}, "learned": len(m["stats"]), "taps": m["taps"], "even": "own" in m}
    except (ValueError, KeyError):
        return None


def type_on(f, w, h, words):
    px = w / (float(f["sig"].split("|")[3]) + 1.2)
    at = {}
    for slot, k in f["keys"].items():
        row = ROWS.get(slot[:2])
        letter = row[int(slot[3])] if row and slot[3:].isdigit() and int(slot[3]) < len(row) else " " if slot.startswith("r3c3") else None
        if letter and (letter != " " or slot.startswith("r3c3")):
            at[letter] = (round(k[0] * px) + 6, round(h - k[1] * px))
    for word in words:
        adb("shell", "; ".join("input tap %d %d" % at[c] for c in word + " "))
    time.sleep(1.2)


def typed():
    f = text_field()
    return (f.get("text") or "").lower() if f is not None else ""


def shot(name):
    with open(f"{out}/shots/upgrade_{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", raw=True))


def unseen(f, w, h):
    """The keys that are not there to see: from beside the letter down over the key's lower edge, all is one colour."""
    raw = adb("exec-out", "screencap", raw=True)
    sw, sh, _, _ = struct.unpack("<4I", raw[:16])
    px = w / (float(f["sig"].split("|")[3]) + 1.2)

    def look(x, y):
        i = 16 + 4 * (min(max(int(y), 0), sh - 1) * sw + min(max(int(x), 0), sw - 1))
        return raw[i:i + 3]

    gone = []
    for slot, (kx, ky, rot, kw, kh, *_) in f["keys"].items():
        c, s = math.cos(-rot), math.sin(-rot)
        hw, hh = kw * px / 2 - 5, kh * px / 2 - 5
        line = [look(kx * px + u * c - v * s, h - ky * px + u * s + v * c) for u, v in ((-0.55 * hw, hh * 1.25 * i / 40) for i in range(41))]
        if max(sum(abs(a - b) for a, b in zip(p, line[0])) for p in line) < 14:
            gone.append(slot)
    return gone


def uneven(f, w):
    """What keeps a keyboard from being drawn to the standard: letters of one size, and both sides alike."""
    keys, wide = f["keys"], float(f["sig"].split("|")[3]) + 1.2  # to a tenth of a millimetre
    letters = [k for k in keys if k[:2] in ("r0", "r1") or (k[:2] == "r2" and k not in ("r2c0", "r2c8"))]
    out = [k for k in letters if abs(keys[k][3] - keys["r0c0"][3]) > 0.001 or abs(keys[k][4] - keys["r0c0"][4]) > 0.001]
    for a, b in [("r0c0", "r0c9"), ("r0c1", "r0c8"), ("r1c0", "r1c8"), ("r2c0", "r2c8"), ("r3c0", "r3c5")]:
        if abs(keys[a][0] + keys[b][0] - wide) > 0.06 or abs(keys[a][1] - keys[b][1]) > 0.001:
            out.append(a + "/" + b)
    return out


def turn(which, words, before):
    """Uses the installed build on both screens. Returns what it saved."""
    after = {}
    for posture, w, h, mode in SCREENS:
        adb("shell", "wm", "size", f"{w}x{h}")
        adb("shell", "wm", "density", "420")
        time.sleep(3)
        check(f"{which}, {posture}: the keyboard comes up", field())
        shot(f"{which}_{posture}")
        f = before.get(posture) or fit(posture, mode)
        if f is None:
            close()
            f = fit(posture, mode)
            field()
        if f is None:
            check(f"{which}, {posture}: it saved a layout", False)
            continue
        if before:  # this build's own turns: the one before it draws its keys in other places
            close()  # it writes down where it has put them when it goes away
            here = fit(posture, mode) or f
            check(f"{which}, {posture}: the keyboard comes up again", field())
            gone = unseen(here, w, h)
            check(f"{which}, {posture}: every key is there to see", not gone, " ".join(gone))
        type_on(f, w, h, words)
        got = typed()
        check(f"{which}, {posture}: every key typed is the key meant", all(x in got for x in words), got)
        close()
        now = fit(posture, mode)
        after[posture] = now
        if posture in before and now:
            was = before[posture]
            off = max(math.hypot(now["keys"][k][0] - v[0], now["keys"][k][1] - v[1]) if k in now["keys"] else 99 for k, v in was["keys"].items())
            if was["even"] == now["even"]:
                check(f"{which}, {posture}: every key is where it was", off < 0.3, "one moved %.2f mm" % off)
            else:
                say("      %s, %s: keys went up to %.2f mm to %s" % (which, posture, off, "line up" if now["even"] else "their own places"))
                check(f"{which}, {posture}: and no further than half a key", off < 4.4, "one moved %.2f mm" % off)
                if now["even"]:
                    check(f"{which}, {posture}: the keys line up", not uneven(now, w), " ".join(uneven(now, w)))
            check(f"{which}, {posture}: the layout is recognised", now["sig"] == was["sig"], f'{was["sig"]} became {now["sig"]}')
            check(f"{which}, {posture}: what it learned is there", now["learned"] >= was["learned"] and now["taps"] >= was["taps"], (was["learned"], was["taps"], now["learned"], now["taps"]))
    return after


def settle():
    """The first change of size also changes the height of Android's navigation bar; get that over with."""
    for _, w, h, _ in SCREENS + SCREENS:
        adb("shell", "wm", "size", f"{w}x{h}")
        adb("shell", "wm", "density", "420")
        time.sleep(2)
        adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")
        time.sleep(2)


def install(apk, name):
    r = adb("install", "-r", apk)
    check(f"{name} installs", "Success" in r, r.strip()[-200:])
    time.sleep(3)


adb("root")
time.sleep(3)
adb("wait-for-device")
adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("uninstall", PKG)
settle()
adb("logcat", "-c")
install(old_apk, "the build people have")
adb("shell", "ime", "enable", IME)
adb("shell", "ime", "set", IME)
time.sleep(2)
first = turn("before", ["the", "quick", "brown", "fox", "jumps", "over", "lazy", "dog"], {})
install(new_apk, "this build, over it,")
check("Crescent is still the keyboard", IME in adb("shell", "settings", "get", "secure", "default_input_method"))
second = turn("updated", ["hello", "world"], first)
adb("shell", "kill", *adb("shell", "pidof", PKG).split())  # Android does this whenever it needs the room
time.sleep(3)
turn("restarted", ["and", "again"], second)
install(old_apk, "the build before, back over this one,")
turn("back", ["hello", "there"], {})
log = adb("logcat", "-d", "-v", "time")
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or ("AndroidRuntime" in l and PKG in l)]
check("nothing crashed", not crash, crash[:3])
adb("shell", "wm", "size", "reset")
adb("shell", "wm", "density", "reset")
say("%d wrong" % len(wrong))
sys.exit(1 if wrong else 0)
