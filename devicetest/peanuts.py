"""Settings › Game names' Peanuts Native words, before and after, at the Thor's lower screen size."""
import json, os, re, time, traceback
from common import *

DOC = "content://com.android.externalstorage.documents/document/primary%3A"
ESDE = DOC + "Documents%2FESDE"
EMPTY = DOC + "Documents%2FEmpty"
ESDE_LOG = (
    'Dec 30 19:02:11 Info:   Launching game "Senren Banka" from system "Peanuts Native (peanutsnative)"...\n'
    "Dec 30 19:02:11 Info:   Expanded emulator launch arguments:\n"
    "Dec 30 19:02:11 Info:   Package: dev.nxnative.android.peanuts\n"
    "Dec 30 19:02:11 Info:   Activity: dev.peanuts.launch.LaunchActivity\n"
)
APKS = [v.split("=") for v in os.environ["APKS"].split()]
d = None


def xml():
    return d.dump_hierarchy()


def texts(x=None):
    return re.findall(r'(?:text|content-desc)="([^"]+)"', x or xml())


def shown(*needles, wait=20):
    """Waits until every needle is in the page's tree; returns the tree."""
    until = time.time() + wait
    x = xml()
    while not all(n in x for n in needles) and time.time() < until:
        time.sleep(1)
        x = xml()
    return x


def clear():
    for _ in range(4):
        if "Application Not Responding" not in sh("dumpsys window windows"):
            return
        sh("am force-stop com.google.android.apps.nexuslauncher; pkill -f nexuslauncher", check=False)
        d(text="Close app").click_exists(timeout=2)
        time.sleep(2)


def open_page(at=None):
    sh(f"am force-stop {P}")
    sh(f"am start -W -n {P}/.ui.MainActivity --es check GAME_NAMES" + (f" --es at '{at}'" if at else ""))
    time.sleep(5)
    clear()


def on_screen(node):
    b = node.info["bounds"]
    return b["top"] >= 90 and b["bottom"] <= 1010


def bring(row, detail=None):
    """Scrolls the page until the row (and its detail, if named) is wholly on screen."""
    for _ in range(9):
        n = d(text=row)
        m = d(textContains=detail) if detail else None
        if n.exists and on_screen(n) and (m is None or (m.exists and on_screen(m))):
            return
        # Where the target is, from whichever part of it the tree has.
        at = n if n.exists else m
        if at is not None and at.exists and at.info["bounds"]["top"] < 90:
            d.swipe(310, 450, 310, 850, 0.8)
        else:
            d.swipe(310, 850, 310, 450, 0.8)
        time.sleep(1.2)
    raise RuntimeError(f"{row} / {detail} not on screen: " + " · ".join(texts())[:900])


def choose(row, detail=None):
    """Taps Choose…/Change… of [row]."""
    bring(row, detail)
    top = d(text=row).info["bounds"]["top"]
    buttons = [b for b in d(textMatches="Choose….*|Change….*") if b.info["bounds"]["bottom"] > top]
    min(buttons, key=lambda b: abs(b.info["bounds"]["top"] - top)).click()
    time.sleep(4)


def use_folder():
    use = d(textMatches="(?i)use this folder")
    if not (use.exists and use.info["enabled"]):
        raise RuntimeError("no USE THIS FOLDER: " + " · ".join(texts())[:700])
    use.click()
    time.sleep(2)
    allow = d(textMatches="(?i)^allow$")
    if allow.exists:
        allow.click()
    time.sleep(5)


def said(name):
    print("{said}", name, json.dumps([s for s in texts() if any(k in s for k in ("Native", "refuse", "ES-DE", "Folder with", "No game log", "Last started", "Choose ES"))], ensure_ascii=False), flush=True)


def run(version, apk, new):
    print("{version}", version, flush=True)
    sh(f"am force-stop {P}")
    time.sleep(1)
    adb("install", "-r", "-g", apk)
    settings()
    time.sleep(2)

    # No folder chosen.
    open_page()
    bring("Peanuts Native", "refuse" if new else "Folder with logs")
    shot(f"{version}-none")
    x = xml()
    said(f"{version}-none")
    if new:
        expect(f"{version}: no folder says Android may refuse this folder", "Android may refuse this folder" in x)
        expect(f"{version}: no folder names ES-DE", "Choose ES-DE above" in x and "Start games from ES-DE" in x)
        expect(f"{version}: no 'Folder with logs' detail", "Folder with logs" not in x)
    else:
        expect(f"{version}: before says Folder with logs", 'text="Folder with logs"' in x)

    # ES-DE's folder, whose log names a Peanuts Native game.
    open_page(ESDE)
    choose("ES-DE", "Folder with logs/es_log.txt")
    use_folder()
    x = shown("Last started: Senren Banka in dev.nxnative.android.peanuts")
    bring("ES-DE", "Last started: Senren Banka")
    shot(f"{version}-esde")
    said(f"{version}-esde")
    expect(f"{version}: reads the Peanuts package and game from ES-DE's log", "Last started: Senren Banka in dev.nxnative.android.peanuts" in x)

    # Peanuts Native's folder chosen, with no game log in it.
    open_page(EMPTY)
    choose("Peanuts Native", "refuse" if new else "Folder with logs")
    use_folder()
    x = shown("No game log here")
    bring("Peanuts Native", "No game log here")
    shot(f"{version}-empty")
    said(f"{version}-empty")
    if new:
        expect(f"{version}: no log says Android may refuse this folder", "No game log here" in x and "Android may refuse this folder" in x)
        expect(f"{version}: no log names ES-DE", "Choose ES-DE above" in x and "Start games from ES-DE" in x)
        expect(f"{version}: no old 'No game log here yet'", "No game log here yet" not in x)
    else:
        expect(f"{version}: before says Choose the folder with logs", "No game log here yet. Choose the folder with logs in it." in x)


time.sleep(40)
adb("root")
time.sleep(4)
adb("wait-for-device")
sh("settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed; settings put system accelerometer_rotation 0; pm disable-user com.google.android.inputmethod.latin; pm disable-user com.google.android.apps.nexuslauncher")
sh("wm size 1240x1080; wm density 422")
d = device()
sh("mkdir -p /sdcard/Documents/ESDE/logs /sdcard/Documents/Empty")
open("/tmp/es_log.txt", "w").write(ESDE_LOG)
adb("push", "/tmp/es_log.txt", "/sdcard/Documents/ESDE/logs/es_log.txt")
print("{size}", sh("wm size").strip(), "|", sh("wm density").strip(), flush=True)

for version, apk in APKS:
    try:
        run(version, apk, version == "new")
    except BaseException:
        traceback.print_exc()
        shot("broken-" + version)
        expect(version, False)
        try:
            x = xml()
            open(f"{OUT}/broken-{version}.txt", "w").write(x)
            print("{broken}", " · ".join(texts(x))[:900], flush=True)
        except Exception:
            pass

finish()
