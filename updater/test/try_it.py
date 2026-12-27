"""Uses App Updater on a running emulator like a person would, with the real releases on GitHub.

try_it.py <AppUpdater.apk> <an older KanaCards.apk> <folder for screenshots> <Trial.apk>
"""
import os, re, subprocess, sys, time, urllib.request
import xml.etree.ElementTree as ET

ADB = os.environ["ANDROID_HOME"] + "/platform-tools/adb"
updater, old_kana, shots, trial = sys.argv[1:]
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


def scroll():
    adb("shell", "input", "swipe", "500", "1900", "500", "300", "300")
    time.sleep(1)


def type_in(hint, value):
    tap(hint)
    time.sleep(1)
    # In pieces, because Android drops letters when a long text is typed at once.
    for i in range(0, len(value), 20):
        subprocess.run([ADB, "shell", "input", "text", value[i:i + 20]], check=True, timeout=60)


# One app by name, from a public repository.
scroll()
shot("6-bottom")
tap("Add an app from GitHub")
wait("Repository, such as")
type_in("^Repository, such as", "Godfathersmerf/Flashcards")
type_in("^Release tag or branch", "latest")
tap("^Add$")
time.sleep(5)
adb("shell", "input", "swipe", "500", "600", "500", "1900", "300")
wait("^From Godfathersmerf/Flashcards$")
print("Added an app by its repository")

# Updates by themselves. "-i" makes App Updater the one that installed the app, as after a first update.
if have_old:
    adb("uninstall", KANA)
    adb("install", "-i", ME, old_kana)
    scroll()
    tap("^Update apps by themselves$")
    time.sleep(2)
    shot("7-by-themselves")
    adb("shell", "input", "keyevent", "HOME")
    before = build(KANA)
    adb("shell", "cmd", "jobscheduler", "run", "-f", ME, "1")
    if wait_build(KANA, before):
        raise SystemExit("Android asked, so it didn't update by itself")
    print("With no tap, Kana Cards went from build", before, "to", build(KANA))

# Private apps, against a pretend GitHub: one repository whose release is unsigned and whose signed APK is in a branch,
# and one with no app at all.
adb("uninstall", BABY)
adb("install", trial)
TRIAL = ME + ".trial"
adb("shell", "pm", "grant", TRIAL, "android.permission.POST_NOTIFICATIONS")
adb("shell", "appops", "set", TRIAL, "REQUEST_INSTALL_PACKAGES", "allow")
time.sleep(2)
adb("shell", "am", "start", "-n", f"{TRIAL}/{ME}.MainActivity")
wait(r"update is ready|up to date|couldn't be checked")
tap("^Set up private apps$")
wait("^Paste the key$")
shot("8-key")
type_in("^Paste the key$", "wrong-key")
tap("^Save$")
wait("didn't accept the key")
type_in("^Paste the key$", "good-key")
tap("^Save$")
wait("^From me/alpha$")
wait("^Your key is saved on this phone")
shot("9-private")
tap("^Install$", after="^From me/alpha$")
wait_build(BABY, None)
wait("up to date", after="^From me/alpha$")
shot("10-private-installed")
print("One key found the private app, passed over the unsigned APK and installed build", build(BABY))
print("All good")
