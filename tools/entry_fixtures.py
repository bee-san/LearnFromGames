#!/usr/bin/env python3
"""Makes the lookups the dictionary entry's bench draws (tools/entry_bench.sh).

    tools/entry_fixtures.py DICTS_DIR OUT.json

DICTS_DIR holds Yomitan dictionaries as their zips: jitendex-yomitan.zip,
JMdict_english.zip and JMnedict.zip (any of them may be missing). Each word
below becomes one lookup with every entry the dictionaries have for it, as
LFG's own lookup gives them, with made-up pitch and frequency figures so the
page shows its graph and its tags. Jitendex's stylesheet goes with them.
"""
import json
import random
import re
import sys
import zipfile
from pathlib import Path

WORDS = ["見る", "食べる", "行く", "日本", "生", "上げる", "為る", "取る", "気", "田中", "東京", "ヤバい", "一", "新しい", "かわいい", "掛ける"]
DICTS = ["jitendex-yomitan.zip", "JMdict_english.zip", "JMnedict.zip"]
PITCH = {"見る": [1], "食べる": [2], "行く": [0], "日本": [2], "上げる": [0], "取る": [1], "気": [0], "新しい": [4], "東京": [0], "掛ける": [2]}


def main(folder: Path, out: Path) -> None:
    found, styles = {}, {}
    for name in DICTS:
        path = folder / name
        if not path.exists():
            continue
        z = zipfile.ZipFile(path)
        title = json.loads(z.read("index.json"))["title"]
        if "styles.css" in z.namelist():
            styles[title] = z.read("styles.css").decode()
        for n in z.namelist():
            if re.match(r"term_bank_\d+\.json", n):
                for t in json.loads(z.read(n)):
                    if t[0] in WORDS or t[1] in WORDS:
                        found.setdefault(t[0] if t[0] in WORDS else t[1], []).append((title, t))
    random.seed(7)
    lookups = []
    for w in WORDS:
        groups = {}
        for title, t in found.get(w, []):
            groups.setdefault((t[0], t[1]), []).append((title, t))
        entries = []
        for (expr, reading), items in sorted(groups.items(), key=lambda kv: -max(x[1][4] for x in kv[1])):
            glossaries = [{"dictionary": title, "glossary": json.dumps(t[5], ensure_ascii=False), "definitionTags": t[2] or "", "termTags": t[7] or ""} for title, t in items]
            e = {"matched": w, "expression": expr, "reading": reading, "rules": items[0][1][3], "score": items[0][1][4], "glossaries": glossaries}
            if expr in PITCH:
                e["pitches"] = [{"dictionary": "NHK", "values": [{"position": p} for p in PITCH[expr]]}]
                e["frequencies"] = [
                    {"dictionary": "JPDB", "values": [{"value": random.randint(100, 9000)}]},
                    {"dictionary": "Innocent Corpus", "values": [{"value": random.randint(100, 90000)}], "occurrence": True},
                ]
            if w == "食べる":
                e["matched"], e["trace"] = "食べた", [{"name": "past"}]
            entries.append(e)
        if entries:
            lookups.append({"word": w, "entries": entries[:6]})
    json.dump({"lookups": lookups, "styles": [{"dictionary": k, "css": v} for k, v in styles.items()]}, out.open("w"), ensure_ascii=False)
    print(f"{len(lookups)} lookups, {sum(len(l['entries']) for l in lookups)} entries, styles of {', '.join(styles) or 'none'}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(Path(sys.argv[1]), Path(sys.argv[2]))
