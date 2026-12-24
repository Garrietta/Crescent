#!/usr/bin/env python3
"""check_apk.py <apk> <build>: refuses an APK that would break an installed Crescent.

Checks, with nothing but the Android build tools:
 - package, version code and the names Android and people's settings know the app by;
 - that it is signed with the same certificate as every build before it;
 - that no method writes a final field of another class. That compiles, and then throws
   IllegalAccessError on the phone (the layout-button crash of builds 39 to 44).
"""
import glob, os, re, subprocess, sys

CERT = "49a1c3100e0a759bf09068f3372210af059bf54b"
NAMES = ["com.garrietta.crescent.CrescentIME", "com.garrietta.crescent.SettingsActivity", "com.garrietta.crescent.SetupActivity",
         "com.garrietta.crescent.TrainActivity", "com.garrietta.crescent.UpdateReceiver"]


def tool(name):
    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    found = sorted(glob.glob(f"{home}/build-tools/*/{name}"))
    return found[-1] if found else name


def run(*args):
    return subprocess.run(args, capture_output=True, text=True, check=True).stdout


def final_writes(apk):
    """Every iput/sput of a final field outside its own class's constructor."""
    import zipfile, tempfile
    bad = []
    finals = set()
    dumps = []
    with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as tmp:
        for n in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", n):
                z.extract(n, tmp)
                dumps.append(subprocess.run([tool("dexdump"), "-d", os.path.join(tmp, n)], capture_output=True, text=True, errors="replace").stdout)
    for d in dumps:
        cls = name = kind = None
        for line in d.splitlines():
            m = re.match(r"\s+Class descriptor\s+: '(L[^']+;)'", line)
            if m:
                cls = m.group(1)
                continue
            m = re.match(r"\s+name\s+: '([^']+)'", line)
            if m:
                name = m.group(1)
                continue
            m = re.match(r"\s+type\s+: '([^']+)'", line)
            if m:
                kind = m.group(1)
                continue
            if kind and not kind.startswith("(") and re.match(r"\s+access\s+: 0x[0-9a-f]+ \(.*\bFINAL\b.*\)", line) and name and cls:
                finals.add((cls, name))
    for d in dumps:
        where = None
        for line in d.splitlines():
            m = re.search(r"\|\[[0-9a-f]+\] (\S+)\.(\S+?):\(", line)
            if m:
                where = ("L" + m.group(1).replace(".", "/") + ";", m.group(2))
                continue
            m = re.search(r"\|[0-9a-f]+: [is]put\S* .*?, (L[^;]+;)\.([^:]+):", line)
            if m and where:
                key = (m.group(1), m.group(2))
                if key in finals and key[0].startswith("Lcom/garrietta") and not (where[0] == key[0] and where[1] in ("<init>", "<clinit>")):
                    bad.append(f"{where[0]}{where[1]} writes final {key[0]}{key[1]}")
    return finals, bad


def main():
    apk, build = sys.argv[1], sys.argv[2]
    wrong = []
    badging = run(tool("aapt2"), "dump", "badging", apk)
    m = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    print("package", m.group(1), "build", m.group(2), "version", m.group(3), "size", os.path.getsize(apk))
    if m.group(1) != "com.garrietta.crescent":
        wrong.append("wrong package name")
    if m.group(2) != build:
        wrong.append(f"version code is {m.group(2)}, not {build}")
    tree = run(tool("aapt2"), "dump", "xmltree", "--file", "AndroidManifest.xml", apk)
    for n in NAMES:
        if n not in tree:
            wrong.append(f"{n} is missing from the manifest")
    certs = run(tool("apksigner"), "verify", "--print-certs", apk)
    m = re.search(r"SHA-1 digest: ([0-9a-f]+)", certs)
    print("signed by", m.group(1))
    if m.group(1) != CERT:
        wrong.append("signed with another key: Android would refuse it over an installed build")
    finals, bad = final_writes(apk)
    print(len(finals), "final fields,", len(bad), "written from outside")
    wrong += bad
    if wrong:
        sys.exit("NOT OK\n" + "\n".join(wrong))
    print("OK")


if __name__ == "__main__":
    main()
