#!/usr/bin/env python3
"""guest.py <guest app> <out>: Crescent in somebody else's app, as on a phone.

Signing in with a login saved in a password manager, typing with corrections, finding an emoji,
pasting a copied picture, the marks of the spell checker, and typing with a screen reader on. The
page, the picture and the logins belong to the guest app. Looks from outside, through what Android
tells a screen reader and at the glass itself, so it works on the build people install.
"""
import re, sys, time
from phone import PKG, Report, adb, box, calm, choose, find, glass, look, says, screen, tap

APP = "com.garrietta.guest"
SCREENS = [("cover", 1248, 1972), ("main", 2392, 1804)]
apk, out = sys.argv[1:3]
report = Report("guest", out)
say, check, shot = report.say, report.check, report.shot


def letter(nodes, c):
    """The key for [c], whichever way shift is."""
    return next((n for n in nodes if n.get("package") == PKG and says(n).lower() in (c, "capital " + c)), None)


def line(nodes, start):
    """What the page says after [start]."""
    return next((says(n)[len(start):] for n in nodes if n.get("package") == APP and says(n).startswith(start)), None)


def field(nodes, i):
    f = [n for n in nodes if n.get("class") == "android.widget.EditText" and n.get("package") == APP]
    return f[i] if len(f) > i else None


def logins(nodes):
    """The logins above the keys, left to right."""
    seen = {}
    for n in nodes:
        if says(n).endswith("@example.com") and n.get("class") != "android.widget.EditText" and n.get("package") != APP:
            seen.setdefault(says(n), n)
    return sorted(seen.values(), key=lambda n: box(n)[0])


def names(nodes):
    return [says(n) for n in logins(nodes)]


def page(which, until, *extras):
    """Opens the page, touches field [which], and waits until [until] holds of what is on the glass."""
    calm()
    adb("shell", "am", "force-stop", APP)
    adb("shell", "am", "start", "-W", "-n", APP + "/.Page", *extras)
    time.sleep(2)
    f = field(glass(), which)
    if f is not None:
        tap(f)
    nodes = []
    for _ in range(10):
        time.sleep(1)
        nodes = glass()
        if until(nodes):
            break
    return nodes


def signing_in(name, w):
    three = ["anna@example.com", "work@example.com", "family@example.com"]
    nodes = page(0, logins, "--ei", "logins", "3")
    if not logins(nodes):  # what draws them for Android may itself still have been starting
        say(f"      {name}: no logins the first time")
        nodes = page(0, logins, "--ei", "logins", "3")
    shot(name + "_logins")
    got = logins(nodes)
    mic = find(nodes, "Voice typing")
    moon = find(nodes, "Tools")
    if not got and moon is not None and mic is not None:
        # Another app draws them, and Android doesn't always tell a screen reader about those. A finger finds them just as well.
        say(f"      {name}: Android tells of no logins; touching where the first one belongs")
        check(f"{name}: no login lies over the microphone", peach(mic) > 60, f"{peach(mic)} of its pixels")
        a, b, c, d = box(moon)
        far = box(mic)[0]
        # on the split keyboard the tools are over one thumb and the logins over the other
        adb("shell", "input", "tap", str(c + 150 if name == "cover" else far - 260), str((b + d) // 2))
        time.sleep(2.5)
        filled = line(glass(), "filled: ")
        shot(name + "_filled")
        check(f"{name}: the saved logins are above the keys, and a touch on one fills in the name and the password", filled == "anna@example.com / secret-0", filled)
        return
    if not check(f"{name}: the saved logins are above the keys", got and names(nodes) == three[:len(got)], names(nodes)):
        return
    say(f"      {name}: " + ", ".join(f"{says(n)} {box(n)}" for n in got))
    if check(f"{name}: a screen reader finds the tools and the microphone", mic is not None and moon is not None):
        check(f"{name}: no login lies over the microphone", peach(mic) > 60, f"{peach(mic)} of its pixels")
        tap(moon)
        time.sleep(1)
        nodes = glass()
        shot(name + "_tools")
        check(f"{name}: the tools have the line while they are open", not logins(nodes) and find(nodes, "Clipboard") is not None, names(nodes))
        shut = find(nodes, "Close the tools")
        if shut is not None:
            tap(shut)
        time.sleep(1)
        nodes = glass()
        check(f"{name}: and the logins have it back after", names(nodes) == [says(n) for n in got], names(nodes))
    a, b, c, d = box(got[0])
    adb("shell", "input", "tap", str((a + min(c, w)) // 2), str((b + d) // 2))
    time.sleep(2.5)
    nodes = glass()
    check(f"{name}: a touch on one fills in the name and the password", line(nodes, "filled: ") == "anna@example.com / secret-0", line(nodes, "filled: "))
    check(f"{name}: then they make room for words again", not logins(nodes), names(nodes))
    shot(name + "_filled")

    nodes = page(0, logins, "--ei", "logins", "3")
    z = find(nodes, "z")
    if check(f"{name}: they come again for another page", logins(nodes) and z is not None):
        tap(z)
        time.sleep(2)
        nodes = glass()
        check(f"{name}: typing something else sends them away", not logins(nodes) and line(nodes, "filled: ") == "z / ", (names(nodes), line(nodes, "filled: ")))

    adb("shell", "cmd", "uimode", "night", "no")
    nodes = page(0, logins, "--ei", "logins", "6")
    got = logins(nodes)
    shot(name + "_many")
    say(f"      {name}, six logins: " + ", ".join(f"{says(n)} {box(n)}" for n in got))
    if got:
        a, y1, c, y2 = box(got[0])
        y = str((y1 + y2) // 2)
        adb("shell", "input", "swipe", str(min(c, w) - 40), y, str(max(a - 200, 10)), y, "500")
        time.sleep(1.5)
        shot(name + "_slid")
        later = glass()
        say(f"      {name}, slid along: " + ", ".join(f"{says(n)} {box(n)}" for n in logins(later)))
        check(f"{name}: sliding along brings the others", names(later) != [says(n) for n in got] or box(logins(later)[0]) != box(got[0]))
        mic = find(later, "Voice typing")
        if mic is not None:
            check(f"{name}: still none over the microphone", peach(mic) > 60, f"{peach(mic)} of its pixels")
    adb("shell", "cmd", "uimode", "night", "yes")


def peach(n):
    """How much of the microphone is there to see: peach at night and brown by day, where all else is blue or grey."""
    return sum(1 for p in look(box(n)) if p[0] - p[2] > 60)


def writing(name):
    nodes = page(2, lambda n: letter(n, "t") is not None)
    if not check(f"{name}: there are keys to write with", letter(nodes, "t") is not None):
        return
    for c in "teh":
        tap(letter(nodes, c))
        time.sleep(0.3)
    time.sleep(1)
    nodes = glass()
    shot(name + "_words")
    words = [says(n) for n in nodes if n.get("package") == PKG and says(n).endswith((", suggestion", ", a space writes it"))]
    check(f"{name}: the line says what a space will write", "The, a space writes it" in words, words)
    space = find(nodes, "Space")
    if space is not None:
        tap(space)
    time.sleep(1)
    got = says(field(glass(), 2))
    check(f"{name}: and it writes it", got.strip() == "The", got)


def emoji(name):
    nodes = page(2, lambda n: find(n, "Emoji") is not None)
    mic = find(nodes, "Voice typing")
    clean = look(box(mic)) if mic is not None else []
    for step in ("Emoji", "Search emoji"):
        k = find(nodes, step)
        if not check(f"{name}: there is “{step}”", k is not None):
            return
        tap(k)
        time.sleep(1.5)
        nodes = glass()
    if not check(f"{name}: and letters to look for one with", letter(nodes, "c") is not None):
        return
    for c in "cat":
        tap(letter(nodes, c))
        time.sleep(0.4)
    time.sleep(1)
    nodes = glass()
    shot(name + "_emoji")
    cats = [n for n in nodes if n.get("package") == PKG and says(n) and ord(says(n)[0]) >= 0x1F300 and n.get("class") == "android.widget.TextView"]
    if check(f"{name}: looking for “cat” finds some", bool(cats), [says(n) for n in cats]):
        over = sum(a != b for a, b in zip(clean, look(box(mic)))) if mic is not None else -1
        check(f"{name}: none of them lies over the microphone", 0 <= over < 40, f"{over} of its pixels")
        tap(cats[0])
        time.sleep(1)
        got = says(field(glass(), 2))
        check(f"{name}: a touch on one writes it", says(cats[0]) in got, got)


def picture(name):
    nodes = page(2, lambda n: find(n, "Paste what you copied") is not None, "--ez", "copy", "true")
    shot(name + "_picture")
    offer = find(nodes, "Paste what you copied")
    if not check(f"{name}: a picture just copied is offered", offer is not None):
        return
    tap(offer)
    time.sleep(2.5)
    got = line(glass(), "picture: ")
    check(f"{name}: and pasted into a field that takes pictures", got == "64 x 48 image/png", got)


def spelling(name):
    adb("shell", "settings", "put", "secure", "spell_checker_enabled", "1")
    adb("shell", "settings", "put", "secure", "selected_spell_checker", PKG + "/.spell.SpellService")
    adb("shell", "settings", "put", "secure", "selected_spell_checker_subtype", "0")
    time.sleep(1)
    nodes = page(2, lambda n: line(n, "marked: ") != "nothing", "--es", "message", "'I saw teh dog run'")
    shot(name + "_spelling")
    got = line(nodes, "marked: ") or ""
    if not check(f"{name}: the spell checker marks a typo and knows the word", re.match(r"teh > .*\bthe\b", got) and ";" not in got, got):
        say("\n".join(l for l in adb("shell", "dumpsys", "textservices").splitlines() if re.search(r"mId=|Current|Bind|Enabled|Selected|garrietta|Locale=", l))[:2500])


def exploring(name):
    """With a screen reader on, a finger reads things out, and what it is lifted from is pressed."""
    nodes = page(2, lambda n: letter(n, "t") is not None)
    keys = [letter(nodes, c) for c in "teh"]
    if not check(f"{name}: there are keys to explore", all(k is not None for k in keys)):
        return
    adb("shell", "settings", "put", "secure", "enabled_accessibility_services", APP + "/.Explore")
    adb("shell", "settings", "put", "secure", "accessibility_enabled", "1")
    time.sleep(3)
    on = "touchExplorationEnabled=true" in adb("shell", "dumpsys", "accessibility")
    if check(f"{name}: exploring by touch is on", on):
        for k in keys:
            tap(k)
            time.sleep(1.2)
        nodes = glass()  # which switches it off while it looks
        got = says(field(nodes, 2))
        check(f"{name}: letters a finger is lifted from are typed, once each", got == "Teh", got)
        word = find(nodes, "The, a space writes it")
        if check(f"{name}: the word is there to be found", word is not None):
            time.sleep(3)
            tap(word)
            time.sleep(1.5)
            got = says(field(glass(), 2))
            check(f"{name}: and is written when the finger is lifted from it", got.strip() == "The", got)
    adb("shell", "settings", "delete", "secure", "enabled_accessibility_services")
    adb("shell", "settings", "put", "secure", "accessibility_enabled", "0")
    time.sleep(2)


check("the guest app installs", "Success" in adb("install", "-r", "-t", apk))
adb("shell", "settings", "put", "secure", "autofill_service", APP + "/.Logins")
choose()
for name, w, h in SCREENS:
    screen(w, h)
    signing_in(name, w)
    writing(name)
    if name == "cover":
        emoji(name)
        picture(name)
        spelling(name)
        exploring(name)
adb("shell", "settings", "delete", "secure", "autofill_service")
adb("shell", "settings", "delete", "secure", "selected_spell_checker")
adb("shell", "cmd", "uimode", "night", "auto")
adb("shell", "wm", "size", "reset")
adb("shell", "wm", "density", "reset")
report.end()
