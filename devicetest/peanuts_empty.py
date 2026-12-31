"""Settings › Game names, Peanuts Native's folder chosen with no game log: the branch's words."""
import json, os, re, time, traceback
from common import *

DOC = "content://com.android.externalstorage.documents/document/primary%3A"
EMPTY = DOC + "Documents%2FEmpty"
NEW_HELP = "Android may refuse this folder · Choose ES-DE above · Start games from ES-DE"
NEW_EMPTY = "No game log here · " + NEW_HELP
TOP = "Which game is running inside an emulator"
VIEW_TOP, VIEW_BOTTOM = 374, 964
APK = os.environ.get("APK", "apks/new.apk")
d = None


def xml():
    return d.dump_hierarchy()


def texts(x=None):
    return re.findall(r'(?:text|content-desc)="([^"]+)"', x if x is not None else xml())


def shown(*needles, wait=20):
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
    try:
        if not selector.exists:
            return None
        return selector.info["bounds"]
    except Exception:
        return None


def fits(b):
    return b is not None and b["top"] >= VIEW_TOP + 6 and b["bottom"] <= VIEW_BOTTOM - 4


def scroller():
    return d(scrollable=True)


def scroll_top():
    try:
        scroller().scroll.toBeginning(max_swipes=15, steps=60)
    except Exception as e:
        print("{toBeginning}", repr(e)[:160], flush=True)


def scroll_step(back=False):
    try:
        s = scroller().scroll
        (s.backward if back else s.forward)(steps=80)
    except Exception as e:
        print("{step failed}", repr(e)[:160], flush=True)


def nudge(down):
    # Slow touch drag, a small distance, as a fallback.
    if down:
        d.swipe(310, 720, 310, 610, 1.2)
    else:
        d.swipe(310, 540, 310, 650, 1.2)
    time.sleep(0.8)


def bring(row, detail):
    """Bring the row and its exact detail line wholly into the scroll view."""
    for _ in range(6):
        bounds = [bounds_of(d(text=row)), bounds_of(d(text=detail))]
        print("{bring}", row, json.dumps(bounds), flush=True)
        if all(fits(b) for b in bounds):
            return
        scroll_top()
        for i in range(14):
            nb, mb = bounds_of(d(text=row)), bounds_of(d(text=detail))
            if fits(nb) and fits(mb):
                print("{found}", row, json.dumps([nb, mb]), flush=True)
                return
            if nb and nb["top"] < VIEW_TOP + 6:
                # The row is above the view: back up a step.
                scroll_step(back=True)
            elif (mb and mb["top"] < VIEW_TOP + 6):
                scroll_step(back=True)
            else:
                # Scroll a little, without a fling.
                nudge(True)
            time.sleep(0.6)
        print("{trying scroll.forward}", flush=True)
        for i in range(12):
            scroll_step()
            nb, mb = bounds_of(d(text=row)), bounds_of(d(text=detail))
            print("{fwd}", json.dumps([nb, mb]), flush=True)
            if fits(nb) and fits(mb):
                return
    raise RuntimeError(f"{row} / {detail} not in view: " + " · ".join(texts())[:900])


def choose(row, detail):
    bring(row, detail)
    top = bounds_of(d(text=row))
    buttons = [b for b in d(textMatches="Choose….*|Change….*") if (bb := bounds_of(b)) and bb["bottom"] > top["top"]]
    min(buttons, key=lambda b: abs(bounds_of(b)["top"] - top["top"])).click()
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


time.sleep(40)
adb("root")
time.sleep(4)
adb("wait-for-device")
sh("settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed; settings put system accelerometer_rotation 0; pm disable-user com.google.android.inputmethod.latin; pm disable-user com.google.android.apps.nexuslauncher")
sh("wm size 1240x1080; wm density 422")
d = device()
sh("mkdir -p /sdcard/Documents/Empty")
print("{size}", sh("wm size").replace("\n", " | ") + " / " + sh("wm density").replace("\n", " | "), flush=True)

try:
    adb("install", "-r", "-g", APK)
    settings()
    time.sleep(2)
    open_page(EMPTY)
    choose("Peanuts Native", NEW_HELP)
    use_folder()
    shown("No game log here")
    bring("Peanuts Native", NEW_EMPTY)
    x = xml()
    open(f"{OUT}/after-empty.xml", "w").write(x)
    shot("after-empty")
    print("{said} after-empty", json.dumps([s for s in texts(x) if any(k in s for k in ("Native", "refuse", "ES-DE", "No game log"))], ensure_ascii=False), flush=True)
    expect("no log says Android may refuse this folder", NEW_EMPTY in x)
    expect("no old 'No game log here yet'", "No game log here yet" not in x)
except BaseException:
    traceback.print_exc()
    try:
        x = xml()
        open(f"{OUT}/broken.xml", "w").write(x)
        print("{broken}", " · ".join(texts(x))[:900], flush=True)
    except Exception:
        pass
    shot("broken")
    expect("empty run", False)

finish()
