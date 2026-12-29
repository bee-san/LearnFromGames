#!/usr/bin/env python3
"""Scores LFG's readers on real game screens whose text is known.

The screens and their text come from psandvita's paired data: Vita and PSP
pages captured with the game's own text hooked, so every labelled line has
its true text and its box (`<run>/exports/lines-vocr.jsonl`).

    tools/ocr_bench.py prepare PAIRED_DATA OUT [--train-pages 4] [--test-pages 150] [--seed 1]
    adb push OUT/pages/. /sdcard/Android/data/io.github.beesan.lfg/files/ocrbench/
    adb shell am instrument -w io.github.beesan.lfg/.OcrBench      # debug build
    adb pull /sdcard/Android/data/io.github.beesan.lfg/files/ocrbench/results.jsonl OUT/
    tools/ocr_bench.py score OUT [--show 20]

Each page is letterboxed into 1920x1080, as a handheld's screen shows the
game, and the labelled boxes are moved with it. A labelled line counts as read
from the characters (or, for VOCR, the lines) a reader placed on it; the
score is the character error rate after vita-vn-ocr's normalisation.

The split is psandvita's: VOCR6 was fine-tuned on the hooked games, so only
the `test` games are fair to it. ScreenAI and meikiocr never saw any of them.

That data is private. Real screens of games VOCR was never trained on can be had
by anyone, from vita-vn-ocr's test sets: VNDB's screenshots, with their text checked
by hand (vita, psp), agreed on by other readers and checked in part (pc), or in
columns (vertical):

    git clone https://github.com/bee-san/vita-vn-ocr
    tools/ocr_bench.py vndb vita-vn-ocr OUT [--sets vita psp pc vertical scenery]

`scenery` is 344 screens with every piece of text marked, menus and signs too; 44 of them
have none. `tools/ocr_bench.py scenery OUT` then says how much each reader read where
there is no text, and how much of the text it left out.

The screenshots are the games': they stay in OUT, and out of git.
"""
import argparse
import hashlib
import json
import random
import re
import statistics
import sys
import time
import unicodedata
import urllib.request
from collections import defaultdict
from pathlib import Path

SCREEN = (1920, 1080)

# vita-vn-ocr eval/metrics.py's norm(), with the two-dot leader folded too.
_TRANS = str.maketrans({**{c: "―" for c in "―—─━–‐‑‒−-"}, **{c: "~" for c in "〜～~∼"}})
_SPACE = re.compile(r"\s+")
_DOTS = re.compile(r"・{2,}")


def norm(s):
    s = unicodedata.normalize("NFKC", s or "")
    s = _SPACE.sub("", s)
    s = s.replace("...", "…").replace("..", "‥")
    s = _DOTS.sub(lambda m: "…" * max(1, len(m.group()) // 3), s)
    return s.translate(_TRANS).replace("‥", "…")


def lev(a, b):
    if a == b:
        return 0
    if len(a) < len(b):
        a, b = b, a
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def on_screen(picture):
    """[picture] letterboxed into a handheld's screen, and what moves a box (x, y, w, h) of it there."""
    from PIL import Image

    scale = min(SCREEN[0] / picture.width, SCREEN[1] / picture.height)
    size = (round(picture.width * scale), round(picture.height * scale))
    dx, dy = (SCREEN[0] - size[0]) // 2, (SCREEN[1] - size[1]) // 2
    screen = Image.new("RGB", SCREEN)
    screen.paste(picture.resize(size, Image.BILINEAR), (dx, dy))
    return screen, lambda b: [dx + b[0] * scale, dy + b[1] * scale, dx + (b[0] + b[2]) * scale, dy + (b[1] + b[3]) * scale]


def in_shot(box, dims, size):
    """[box] (x, y, w, h), drawn on a frame of [dims], in the pixels of the screenshot itself, [size]."""
    sx, sy = size[0] / dims[0], size[1] / dims[1]
    return [box[0] * sx, box[1] * sy, box[2] * sx, box[3] * sy]


def write_rows(path, rows):
    with path.open("w", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")


def prepare(args):
    from PIL import Image

    rng = random.Random(args.seed)
    out = Path(args.out)
    (out / "pages").mkdir(parents=True, exist_ok=True)
    truth = []
    for export in sorted(Path(args.data).glob("*/exports/lines-vocr.jsonl")):
        run = export.parent.parent
        pages = defaultdict(list)
        for row in map(json.loads, export.open(encoding="utf-8")):
            if row.get("kind") == "line" and row.get("split") in ("train", "test"):
                pages[row["image"]].append(row)
        if not pages:
            continue
        split = next(iter(pages.values()))[0]["split"]
        count = args.test_pages if split == "test" else args.train_pages
        for image in sorted(rng.sample(sorted(pages), min(count, len(pages)))):
            source = run / image
            if not source.is_file():
                continue
            screen, moved = on_screen(Image.open(source).convert("RGB"))
            name = f"{run.name.split('-')[2]}_{Path(image).stem}.png"
            screen.save(out / "pages" / name)
            for row in pages[image]:
                truth.append({
                    "file": name, "id": row["id"], "game": row["title"], "platform": row["platform"],
                    "split": split, "vertical": row["vertical"], "text": row["text"],
                    "box": moved(row["box"]),
                })
    write_rows(out / "truth.jsonl", truth)
    print(f"{len({r['file'] for r in truth})} pages, {len(truth)} lines -> {out}")


# vita-vn-ocr's eval/manifests: the files each set is made of.
VNDB = {
    "vita": ["vita-test"], "psp": ["psp-test"], "pc": ["desktop-pc-test-v1"],
    "vertical": ["vertical-test-columns", "vertical-dev-columns"], "scenery": ["textspot-test", "textspot-dev"],
}


def fetched(url, sha256, folder):
    """VNDB's screenshot at [url], kept in [folder]; None when it is no longer the one the text was read from."""
    path = folder / url.rsplit("/", 1)[-1]
    if not path.is_file():
        request = urllib.request.Request(url, headers={"User-Agent": "lfg-ocr-bench (github.com/bee-san/LearnFromGames)"})
        for wait in (5, 30, None):
            try:
                path.write_bytes(urllib.request.urlopen(request, timeout=60).read())
                break
            except OSError as e:
                print(f"{url}: {e}", file=sys.stderr)
                if wait is None:
                    return None
                time.sleep(wait)
        time.sleep(0.3)
    return path if hashlib.sha256(path.read_bytes()).hexdigest() == sha256 else None


def vndb(args):
    from PIL import Image

    out = Path(args.out)
    for folder in ("pages", "shots"):
        (out / folder).mkdir(parents=True, exist_ok=True)
    truth, places, places_of, lost = [], [], {}, set()

    def page(row):
        """The page of [row]'s screenshot, drawn once: its name and how [row]'s boxes move; None without it."""
        url = row["url"]
        if url not in places_of:
            shot = fetched(url, row["sha256"], out / "shots")
            if shot is None:
                lost.add(url)
                places_of[url] = None
            else:
                picture = Image.open(shot).convert("RGB")
                screen, moved = on_screen(picture)
                name = f"{row['vn']}_{shot.stem}.png"
                screen.save(out / "pages" / name, compress_level=1)
                places_of[url] = name, picture.size, moved
        if places_of[url] is None:
            return None
        name, size, moved = places_of[url]
        # Many boxes were drawn on a smaller or larger copy of the screenshot, whose size is the row's "dims".
        return name, lambda box: moved(in_shot(box, row["dims"], size))

    for kind in args.sets:
        for manifest in VNDB[kind]:
            for row in map(json.loads, (Path(args.data) / "eval/manifests" / f"{manifest}.jsonl").open(encoding="utf-8")):
                # No address: a manga page. A part "adrenaline" is a PSP page of the same set again, larger.
                if not row.get("url") or row.get("uncertain") or row.get("skip") or row.get("part") == "adrenaline":
                    continue
                on = page(row)
                if on is None:
                    continue
                name, moved = on
                if kind == "scenery":
                    texts = [{"kind": r["cls"], "text": r["text"], "vertical": r["vertical"], "box": moved(r["box"])} for r in row["refs"]]
                    places.append({"file": name, "texts": texts})
                else:
                    truth.append({
                        "file": name, "id": row["id"], "game": row["vn"], "platform": kind, "split": kind,
                        "vertical": kind == "vertical", "text": row["text"], "box": moved(row["box"]),
                    })
    write_rows(out / "truth.jsonl", truth)
    write_rows(out / "places.jsonl", places)
    print(f"{len({r['file'] for r in truth})} pages, {len(truth)} lines; {len(places)} pages with every text marked; {len(lost)} not to be had -> {out}")


def inside(point, box, margin):
    x, y = point
    return box[0] - margin <= x <= box[2] + margin and box[1] - margin <= y <= box[3] + margin


def overlap(a, b):
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    return max(0, w) * max(0, h)


def area(b):
    return max(1, (b[2] - b[0]) * (b[3] - b[1]))


def read_on(line_box, vertical, lines):
    """What a reader read on one labelled line, in its reading order."""
    across = (line_box[2] - line_box[0]) if vertical else (line_box[3] - line_box[1])
    margin = across * 0.1
    pieces = []
    for line in lines:
        if line["chars"]:
            text = line["text"]
            for start, end, l, t, r, b in line["chars"]:
                if inside(((l + r) / 2, (t + b) / 2), line_box, margin):
                    pieces.append(((t + b) / 2 if vertical else (l + r) / 2, (l + r) / 2, (t + b) / 2, text[start:end]))
        elif overlap(line["box"], line_box) >= 0.5 * min(area(line["box"]), area(line_box)):
            b = line["box"]
            pieces.append(((b[1] if vertical else b[0]), b[0], b[1], line["text"]))
    # The reader's own order: its lines as it gave them, each line's characters in its text.
    return "".join(p[3] for p in pieces)


def score(args):
    out = Path(args.out)
    truth = [json.loads(l) for l in (out / "truth.jsonl").open(encoding="utf-8")]
    results = defaultdict(dict)
    times = defaultdict(list)
    for row in map(json.loads, (out / "results.jsonl").open(encoding="utf-8")):
        results[row["engine"]][row["file"]] = row["lines"]
        times[row["engine"]].append(row["ms"])
    engines = sorted(results)

    def group_key(row):
        return (row["split"], "vertical" if row["vertical"] else "horizontal")

    table = defaultdict(lambda: {"lines": 0, "chars": 0, "edits": 0, "exact": 0, "missed": 0})
    worst = defaultdict(list)
    per_game = defaultdict(lambda: defaultdict(lambda: [0, 0]))
    right = defaultdict(set)
    for number, row in enumerate(truth):
        want = norm(row["text"])
        if not want:
            continue
        for engine in engines:
            lines = results[engine].get(row["file"])
            if lines is None:
                continue
            got = norm(read_on(row["box"], row["vertical"], lines))
            edits = min(lev(want, got), len(want) + len(got))
            for key in (group_key(row), ("all", "all")):
                t = table[(engine,) + key]
                t["lines"] += 1
                t["chars"] += len(want)
                t["edits"] += edits
                t["exact"] += want == got
                t["missed"] += not got
            per_game[engine][row["game"]][0] += edits
            per_game[engine][row["game"]][1] += len(want)
            if want == got:
                right[engine].add(number)
            else:
                worst[engine].append((edits / len(want), row["file"], want, got))

    print("Character error rate (lower is better), exact lines, lines with nothing read\n")
    print(f"{'engine':16}{'split':9}{'text':12}{'lines':>7}{'CER':>8}{'exact':>8}{'missed':>8}")
    for key in sorted(table):
        t = table[key]
        engine, split, kind = key
        print(f"{engine:16}{split:9}{kind:12}{t['lines']:7}{t['edits'] / t['chars']:8.1%}{t['exact'] / t['lines']:8.1%}{t['missed'] / t['lines']:8.1%}")

    if args.against:
        # The lines only one of two readers has right: what a change gives and what it takes.
        base = right[args.against]
        print(f"\nLines exactly right that {args.against} has wrong, and the other way round")
        for engine in engines:
            if engine == args.against:
                continue
            row = f"{engine:16}{len(right[engine] - base):4} /{len(base - right[engine]):4}"
            for split in sorted({r["split"] for r in truth}):
                here = {n for n, r in enumerate(truth) if r["split"] == split}
                row += f"   {split} {len((right[engine] - base) & here)}/{len((base - right[engine]) & here)}"
            print(row)

    print("\nTime per 1920x1080 screen on this device (ms)")
    print(f"{'engine':16}{'median':>8}{'p90':>8}{'max':>8}{'n':>6}")
    for engine in engines:
        ms = sorted(times[engine])
        print(f"{engine:16}{statistics.median(ms):8.0f}{ms[int(len(ms) * 0.9)]:8.0f}{ms[-1]:8.0f}{len(ms):6}")

    for engine in engines:
        games = sorted(per_game[engine].items(), key=lambda g: -g[1][0] / max(1, g[1][1]))
        print(f"\n{engine}: hardest games " + ", ".join(f"{g} {e / max(1, c):.0%}" for g, (e, c) in games[:5]))
        if args.show:
            for cer, file, want, got in sorted(worst[engine], reverse=True)[: args.show]:
                print(f"  {cer:5.0%} {file}\n        want {want}\n        got  {got}")


def scenery(args):
    """How much each reader read where there is no text, and how much of the text it read, by its kind."""
    out = Path(args.out)
    places = {row["file"]: row["texts"] for row in map(json.loads, (out / "places.jsonl").open(encoding="utf-8"))}
    counts = defaultdict(lambda: defaultdict(int))
    kinds = ["dialogue", "name", "choice", "ui", "scene"]
    engines = set()
    for row in map(json.loads, (out / "results.jsonl").open(encoding="utf-8")):
        texts = places.get(row["file"])
        if texts is None:
            continue
        engines.add(row["engine"])
        count = counts[row["engine"]]
        for line in row["lines"]:
            count["rows"] += 1
            if not any(overlap(line["box"], t["box"]) >= 0.2 * min(area(line["box"]), area(t["box"])) for t in texts):
                count["nowhere"] += 1
                if args.show:
                    print(f"  {row['engine']} {row['file']} read {line['text']} where there is no text")
        for t in texts:
            if t["kind"] and t["text"]:
                count[t["kind"]] += 1
                if read_on(t["box"], t["vertical"], row["lines"]):
                    count[t["kind"] + " read"] += 1
                elif args.show and t["kind"] in kinds[:3]:
                    print(f"  {row['engine']} {row['file']} left out {t['text']} ({t['kind']})")
    print(f"{len(places)} pages. Rows read, those of them where there is no text, and the pieces of text read, by kind\n")
    print(f"{'engine':16}{'rows':>6}{'no text':>9}" + "".join(f"{k:>12}" for k in kinds))
    for engine in sorted(engines):
        c = counts[engine]
        print(f"{engine:16}{c['rows']:6}{c['nowhere']:9}" + "".join(f"{c[k + ' read']:>7}/{c[k]:<4}" for k in kinds))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("prepare")
    p.add_argument("data")
    p.add_argument("out")
    p.add_argument("--train-pages", type=int, default=4)
    p.add_argument("--test-pages", type=int, default=150)
    p.add_argument("--seed", type=int, default=1)
    v = sub.add_parser("vndb")
    v.add_argument("data", help="a checkout of bee-san/vita-vn-ocr")
    v.add_argument("out")
    v.add_argument("--sets", nargs="+", choices=list(VNDB), default=list(VNDB))
    c = sub.add_parser("scenery")
    c.add_argument("out")
    c.add_argument("--show", action="store_true")
    s = sub.add_parser("score")
    s.add_argument("out")
    s.add_argument("--show", type=int, default=0)
    s.add_argument("--against", help="an engine: also say which lines the others gain and lose beside it")
    args = parser.parse_args()
    {"prepare": prepare, "vndb": vndb, "score": score, "scenery": scenery}[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
