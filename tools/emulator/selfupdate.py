#!/usr/bin/env python3
"""selfupdate.py <this build, under an older number> <the latest number> <out>: updating from inside the app.

Opens the page that a new build is announced on, lets it look, download and check the release people
have, says yes to Android, and looks at which build is on the phone afterwards. Everything after
this build depends on that working. GitHub may refuse to answer a shared address, or not be reached
at all from here; that is no fault of the app and is only noted.
"""
import re, sys, time
from phone import PKG, Report, adb, calm, find, glass, says, screen, tap

apk, latest, out = sys.argv[1:4]
report = Report("selfupdate", out)
say, check, shot = report.say, report.check, report.shot


def installed():
    m = re.search(r"versionCode=(\d+)", adb("shell", "dumpsys", "package", PKG))
    return m.group(1) if m else "none"


def wait(what, seconds, package=PKG):
    for _ in range(seconds // 2):
        n = find(glass(), what, package)
        if n is not None:
            return n
        time.sleep(1)
    return None


adb("uninstall", PKG)
check("an older build installs", "Success" in adb("install", "-r", apk))
before = installed()
check("it is older than the latest", before.isdigit() and int(before) < int(latest), before)
adb("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "allow")  # the switch the page would send you to
screen(1248, 1972)
calm()
adb("shell", "am", "start", "-W", "-n", PKG + "/.SettingsActivity", "--ez", "show_update", "true")
go = wait(f"Install build {latest}", 40)
for _ in range(3):
    if go is not None or not any("Couldn't look" in says(n) for n in glass()):
        break
    time.sleep(20)
    again = find(glass(), "Check now")
    if again is not None:
        tap(again)
    go = wait(f"Install build {latest}", 20)
shot("page")
if go is None:
    words = [says(n) for n in glass() if n.get("package") == PKG and says(n)]
    if any("rate-limiting" in w or "can't be reached" in w for w in words):
        say("      GitHub could not be reached from here just now; not tried: " + next((w for w in words if "Couldn't look" in w or "rate-limiting" in w), ""))
        report.end()
    check("the page offers the newer build", False, words[:12])
    report.end()
say("ok    the page offers the newer build")
tap(go)
yes = None
for _ in range(30):  # downloading, then Android's own question
    nodes = glass()
    yes = next((n for n in nodes if says(n) in ("Update", "Install") and "packageinstaller" in (n.get("package") or "")), None)
    if yes is not None or installed() == latest:
        break
    time.sleep(1)
shot("question")
if yes is not None:
    tap(yes)
for _ in range(20):
    if installed() == latest:
        break
    time.sleep(1)
check(f"build {latest} is on the phone", installed() == latest, installed())
adb("shell", "wm", "size", "reset")
adb("shell", "wm", "density", "reset")
report.end()
