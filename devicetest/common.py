import os, re, sqlite3, subprocess, time, uuid
import uiautomator2 as u2

P = "io.github.beesan.lfg"
OUT = "out"
os.makedirs(OUT, exist_ok=True)


def adb(*a, data=None, check=True):
    r = subprocess.run(["adb", *a], input=data, capture_output=True, timeout=240)
    if check and r.returncode:
        raise SystemExit(f"adb {a}: {r.stdout!r} {r.stderr!r}")
    return r.stdout


def sh(cmd, check=True):
    return adb("shell", cmd, check=check).decode()


def own(path, data):
    """Writes a file of the app's own."""
    open("/tmp/x", "wb").write(data)
    adb("push", "/tmp/x", "/data/local/tmp/x")
    sh("chmod 644 /data/local/tmp/x")
    sh(f"run-as {P} sh -c 'mkdir -p {os.path.dirname(path)} && cp /data/local/tmp/x {path}'")


def settings(**more):
    values = dict(setupDone=True, keepDialogueAsked=True, sentenceAudio=False, updateApp=False)
    values.update(more)
    rows = "".join(
        f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>'
        for k, v in values.items()
    )
    own("shared_prefs/settings.xml", f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>{rows}</map>".encode())


def install():
    time.sleep(60)
    adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk")
    settings()
    start()
    time.sleep(8)  # makes the database
    stop()


def start():
    sh(f"am start -W -n {P}/.ui.MainActivity")


def stop():
    sh(f"am force-stop {P}")
    time.sleep(1)


def database(fill):
    for end in ("", "-wal", "-shm"):
        d = adb("exec-out", f"run-as {P} cat databases/lfg.db{end}", check=False)
        path = "/tmp/lfg.db" + end
        if os.path.exists(path):
            os.remove(path)
        if d and not d.startswith(b"cat:"):
            open(path, "wb").write(d)
    db = sqlite3.connect("/tmp/lfg.db")
    fill(db)
    db.commit()
    db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    db.close()
    sh(f"run-as {P} rm -f databases/lfg.db-wal databases/lfg.db-shm")
    own("databases/lfg.db", open("/tmp/lfg.db", "rb").read())


def game(db, title):
    id = str(uuid.uuid4())
    row = dict(id=id, package="test." + title.replace(" ", ""), title=title, welcomed=1)
    insert(db, "games", row)
    return id


def insert(db, table, row):
    """A row with what is not given filled from the column's default, or empty."""
    full = {}
    for _, name, kind, notnull, default, pk in db.execute(f"PRAGMA table_info({table})"):
        if name in row:
            full[name] = row[name]
        elif notnull and default is None and not (pk and kind == "INTEGER"):
            full[name] = 0 if kind in ("INTEGER", "REAL") else ""
    db.execute(f"INSERT INTO {table} ({','.join(full)}) VALUES ({','.join('?' * len(full))})", list(full.values()))


def line(db, game_id, name, text, at, **more):
    id = str(uuid.uuid4())
    insert(db, "game_lines", dict(
        id=id, game_id=game_id, game_name=name, line_text=text, timestamp=at, language="ja", created_at=int(at * 1000),
        last_modified=int(at * 1000), source="ocr", engine="screenai", char_count=len(text), **more))
    return id


def device():
    d = u2.connect()
    d.implicitly_wait(15)
    return d


def shot(name):
    time.sleep(1)
    open(f"{OUT}/{name}.png", "wb").write(adb("exec-out", "screencap -p"))
    print("shot", name, flush=True)


failed = []


def expect(what, ok):
    print("ok  " if ok else "FAIL", what, flush=True)
    if not ok:
        failed.append(what)


def finish():
    log = adb("logcat", "-d").decode(errors="replace")
    open(f"{OUT}/logcat.txt", "w").write(log)
    expect("no crash", "FATAL EXCEPTION" not in log)
    raise SystemExit(1 if failed else 0)
