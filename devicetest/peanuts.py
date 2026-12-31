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
NEW_HELP = "Android may refuse this folder · Choose ES-DE above · Start games from ES-DE"
NEW_EMPTY = "No game log here · " + NEW_HELP
OLD_EMPTY = "No game log here yet. Choose the folder with logs in it."
ESDE_DONE = "Last started: Senren Banka in dev.nxnative.android.peanuts"
TOP = "Which game is running inside an emulator"  # the first line of Game names' page
VIEW_TOP, VIEW_BOTTOM = 374, 964  # the page's scroll view, at 1240x1080 density 422
APKS = [v.split("=") for v in os.environ["APKS"].split()]
d = None


def xml():
    return d.dump_hierarchy()


def texts(x=None):
    return re.findall(r'(?:text|content-desc)="([^"]+)"', x if x is not None else xml())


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


def bounds_of(selector):
    """The node's bounds, or None; a redraw between the check and the read is no answer."""
    try:
        if not selector.exists:
            return None
        return selector.info["bounds"]
    except Exception:
        return None


def fits(b):
    return b is not None and b["top"] >= VIEW_TOP + 6 and b["bottom"] <= VIEW_BOTTOM - 4


def scroll_down():
    d.swipe(310, 810, 310, 640, 0.8)  # short and slow, so nothing is flung past
    time.sleep(1.0)


def scroll_up():
    d.swipe(310, 520, 310, 690, 0.8)
    time.sleep(1.0)


def at_top():
    b = bounds_of(d(text=TOP))
    return b is not None and b["top"] >= VIEW_TOP - 4


def bring(row, detail):
    """Scrolls the page until the row and its exact detail line are wholly in the scroll view."""
    for _ in range(10):
        if at_top():
            break
        scroll_up()
    for _ in range(16):
        nb, mb = bounds_of(d(text=row)), bounds_of(d(text=detail))
        if fits(nb) and fits(mb):
            return
        above = (nb is not None and nb["top"] < VIEW_TOP + 6) or (mb is not None and mb["top"] < VIEW_TOP + 6)
        print("{step}", row, "|", "above" if above else "down", "|", json.dumps([nb, mb]), flush=True)
        scroll_up() if above else scroll_down()
    raise RuntimeError(f"{row} / {detail} not in view: " + " · ".join(texts())[:900])


def choose(row, detail):
    """Taps Choose…/Change… of [row]."""
    for attempt in range(4):
        try:
            bring(row, detail)
            top = bounds_of(d(text=row))
            if top is None:
                continue
            buttons = [b for b in d(textMatches="Choose….*|Change….*") if (bb := bounds_of(b)) and bb["bottom"] > top["top"]]
            min(buttons, key=lambda b: abs(bounds_of(b)["top"] - top["top"])).click()
            time.sleep(4)
            return
        except Exception as e:
            print("{choose retry}", row, repr(e)[:200], flush=True)
            time.sleep(2)
    raise RuntimeError(f"could not tap {row}'s button: " + " · ".join(texts())[:700])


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


def look(name):
    x = xml()
    open(f"{OUT}/{name}.xml", "w").write(x)
    shot(name)
    print("{said}", name, json.dumps([s for s in texts(x) if any(k in s for k in ("Native", "refuse", "ES-DE", "Folder with", "No game log", "Last started", "Choose ES"))], ensure_ascii=False), flush=True)
    return x


def run(version, apk, new):
    print("{version}", version, flush=True)
    sh(f"am force-stop {P}")
    time.sleep(1)
    adb("install", "-r", "-g", apk)
    settings()
    time.sleep(2)

    # No folder chosen.
    open_page()
    bring("Peanuts Native", NEW_HELP if new else "Folder with logs")
    x = look(f"{version}-none")
    if new:
        expect(f"{version}: no folder says Android may refuse this folder", "Android may refuse this folder" in x)
        expect(f"{version}: no folder names ES-DE", "Choose ES-DE above" in x and "Start games from ES-DE" in x)
        expect(f"{version}: no 'Folder with logs' detail", 'text="Folder with logs"' not in x)
    else:
        expect(f"{version}: before says Folder with logs", 'text="Folder with logs"' in x)

    # ES-DE's folder, whose log names a Peanuts Native game.
    open_page(ESDE)
    choose("ES-DE", "Folder with logs/es_log.txt")
    use_folder()
    shown(ESDE_DONE)
    bring("ES-DE", ESDE_DONE)
    x = look(f"{version}-esde")
    expect(f"{version}: reads the Peanuts package and game from ES-DE's log", ESDE_DONE in x)

    # Peanuts Native's folder chosen, with no game log in it.
    open_page(EMPTY)
    choose("Peanuts Native", NEW_HELP if new else "Folder with logs")
    use_folder()
    shown("No game log here")
    bring("Peanuts Native", NEW_EMPTY if new else OLD_EMPTY)
    x = look(f"{version}-empty")
    if new:
        expect(f"{version}: no log says Android may refuse this folder", NEW_EMPTY in x)
        expect(f"{version}: no old 'No game log here yet'", "No game log here yet" not in x)
    else:
        expect(f"{version}: before says Choose the folder with logs", OLD_EMPTY in x)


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
print("{size}", sh("wm size").replace("\n", " | ") + " / " + sh("wm density").replace("\n", " | "), flush=True)

for version, apk in APKS:
    try:
        run(version, apk, version == "new")
    except BaseException:
        traceback.print_exc()
        try:
            x = xml()
            open(f"{OUT}/broken-{version}.xml", "w").write(x)
            print("{broken}", " · ".join(texts(x))[:900], flush=True)
        except Exception:
            pass
        shot("broken-" + version)
        expect(version, False)

finish()
