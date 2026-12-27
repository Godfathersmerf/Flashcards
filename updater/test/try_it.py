"""Uses App Updater on a running emulator like a person would, with the real releases on GitHub.

try_it.py <AppUpdater.apk> <an older KanaCards.apk> <folder for screenshots>
"""
import os, re, subprocess, sys, time, urllib.request
import xml.etree.ElementTree as ET

ADB = os.environ["ANDROID_HOME"] + "/platform-tools/adb"
updater, old_kana, shots = sys.argv[1:]
os.makedirs(shots, exist_ok=True)
ME, KANA, BABY = "com.matt.appupdater", "com.matt.kanacards", "com.matt.babyfeeding"


def adb(*a, check=True):
    r = subprocess.run([ADB, *a], capture_output=True, text=True, timeout=180)
    if check and r.returncode:
        raise SystemExit(f"adb {a} failed: {r.stdout}{r.stderr}")
    return r.stdout


def shot(name):
    with open(f"{shots}/{name}.png", "wb") as f:
        f.write(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def give_up(why):
    shot("failed")
    print("Crashes:", adb("logcat", "-b", "crash", "-d", check=False)[-6000:])
    print("Last on screen:", adb("shell", "dumpsys activity activities | grep -E 'ResumedActivity|appupdater' | head -20", check=False))
    raise SystemExit(f"{why}. On screen: {[n.get('text') for n in nodes() if n.get('text')]}")


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
    try:
        return list(ET.fromstring(adb("shell", "cat", "/sdcard/ui.xml", check=False)).iter("node"))
    except ET.ParseError:
        return []


def find(pattern, clickable=False, after=None):
    """The first item whose text matches, optionally only below the one that matches `after`."""
    seen = after is None
    for n in nodes():
        t = n.get("text") or ""
        if not seen:
            seen = bool(re.search(after, t, re.I))
        elif re.search(pattern, t, re.I) and n.get("enabled") == "true" and (not clickable or n.get("clickable") == "true"):
            return n
    return None


def wait(pattern, seconds=90, **kw):
    end = time.time() + seconds
    while time.time() < end:
        n = find(pattern, **kw)
        if n is not None:
            return n
        time.sleep(1)
    give_up(f"Never saw {pattern!r} {kw}")


def tap(pattern, **kw):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", wait(pattern, **{"clickable": True, **kw}).get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def build(pkg):
    m = re.search(r"versionCode=(\d+)", adb("shell", "dumpsys", "package", pkg))
    return int(m.group(1)) if m else None


def wait_build(pkg, wrong, seconds=120):
    """Confirms Android's question if it asks, until the build changes."""
    end = time.time() + seconds
    asked = False
    while time.time() < end:
        if build(pkg) not in (None, wrong):
            return asked
        n = find(r"^(Install|Update)$", clickable=True, after=r"Do you want to|Update this app|Install this app")
        if n is not None:
            shot(f"android-asks-{pkg.split('.')[-1]}")
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            asked = True
        time.sleep(1)
    give_up(f"{pkg} is still build {build(pkg)}")


have_old = os.path.exists(old_kana)
if have_old:
    adb("install", old_kana)
    print("Older Kana Cards on the phone: build", build(KANA))
    # A file in the app's storage stands for the owner's data. It must still be there after the update.
    adb("shell", "am", "start", "-n", f"{KANA}/.MainActivity")
    time.sleep(6)
    adb("root"); time.sleep(3); adb("wait-for-device")
    adb("shell", f"echo mine > /data/data/{KANA}/files/keep.txt")
adb("install", updater)
adb("shell", "pm", "grant", ME, "android.permission.POST_NOTIFICATIONS")
adb("shell", "input", "keyevent", "HOME")
time.sleep(3)
print(adb("shell", "am", "start", "-n", f"{ME}/.MainActivity"))

wait(r"update is ready|up to date|couldn't be checked")
time.sleep(1)
shot("1-list")
print([n.get("text") for n in nodes() if n.get("text")])

if have_old:
    before = build(KANA)
    tap(r"^Update$", after="^Kana Cards$")
    wait("Allow installs first")
    shot("2-allow")
    tap("Open the setting")
    time.sleep(3)
    shot("3-android-setting")
    tap("^Allow from this source$", clickable=False)
    time.sleep(2)
    adb("shell", "input", "keyevent", "BACK")
    print("Android asked first:", wait_build(KANA, before))
    print("Kana Cards went from build", before, "to", build(KANA))
    assert adb("shell", "cat", f"/data/data/{KANA}/files/keep.txt").strip() == "mine", "The update lost data"
    print("Its data is still there")
else:
    adb("shell", "appops", "set", ME, "REQUEST_INSTALL_PACKAGES", "allow")

tap(r"^Install$", after="^Baby Feeding$")
print("Android asked first:", wait_build(BABY, None))
print("Baby Feeding installed: build", build(BABY))
wait(r"up to date|couldn't be checked|to install|ready")
time.sleep(2)
shot("4-done")
adb("shell", "cmd", "uimode", "night", "yes")
time.sleep(4)
shot("5-dark")
adb("shell", "input", "swipe", "500", "1800", "500", "300")
time.sleep(1)
tap("Add an app from GitHub")
wait("Repository, such as")
shot("6-add")

# Adds Kana Cards again as if its repository were private. The run's own GitHub key stands for the owner's.
key = os.environ.get("GH_TOKEN")
if key:
    ask = urllib.request.Request("https://api.github.com/repos/Godfathersmerf/Flashcards/releases/tags/latest", headers={"Authorization": f"Bearer {key}"})
    print("GitHub's answer to this key without the app:", urllib.request.urlopen(ask, timeout=30).status)
    for hint, value in (("^Repository, such as", "Godfathersmerf/Flashcards"), ("^Release tag or branch", "latest"), ("^Key ", key)):
        tap(hint)
        time.sleep(1)
        # In pieces, because Android drops letters when a long text is typed at once.
        for i in range(0, len(value), 20):
            subprocess.run([ADB, "shell", "input", "text", value[i:i + 20]], check=True, timeout=60)
        time.sleep(1)
    shot("6b-filled")
    typed = [len(n.get("text")) for n in nodes() if n.get("password") == "true"]
    print("Key length", len(key), "typed", typed)
    tap("^Add$")
    wait("^From Godfathersmerf/Flashcards$")
    wait(r"^Version 1\.0\.\d+ · up to date", after="^From Godfathersmerf/Flashcards$")
    shot("7-added")
    print("Added an app from a repository with a key")
print("All good")
