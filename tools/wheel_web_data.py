#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes docs/wheel/tiles.js, the tiles and icons the web wheel editor offers,
from the app's own lists (core/Wheel.kt and core/WheelIcons.kt). WheelWebTest
fails when the two disagree: run this again after adding a tile or an icon.

    python3 tools/wheel_web_data.py
"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORE = ROOT / "app/src/main/kotlin/io/github/beesan/lfg/core"
OUT = ROOT / "docs/wheel/tiles.js"

STR = r'"((?:[^"\\]|\\.)*)"'


def unquote(s):
    return json.loads('"' + s + '"')


def main():
    wheel = (CORE / "Wheel.kt").read_text()
    icons = (CORE / "WheelIcons.kt").read_text()

    groups_src = re.search(r"enum class WheelGroup\(.*?\)\s*\{(.*?)\}", wheel, re.S).group(1)
    groups = [{"id": m[0], "label": unquote(m[1])} for m in re.findall(r"(\w+)\(" + STR + r"\)", groups_src)]

    actions_src = re.search(r"enum class WheelAction\(.*?\)\s*\{(.*?)\n\s*;\n", wheel, re.S).group(1)
    tiles = []
    for m in re.finditer(r"^\s*(\w+)\(" + STR + r",\s*" + STR + r",\s*" + STR + r",\s*WheelGroup\.(\w+)(?:,\s*" + STR + r")?\),", actions_src, re.M):
        _, tid, label, about, group, more = m.groups()
        tiles.append({"id": unquote(tid), "label": unquote(label), "about": unquote(about), "group": group,
                      "more": unquote(more) if more is not None else unquote(about)})

    box = unquote(re.search(r"const val BOX = " + STR, icons).group(1))

    def icon_map(name):
        src = re.search(r"val " + name + r": Map<String, String> = linkedMapOf\((.*?)\n    \)", icons, re.S).group(1)
        out = {}
        for m in re.finditer(r"^\s*" + STR + r" to (BOX \+ )?" + STR + r",", src, re.M):
            key, plus, path = m.groups()
            out[unquote(key)] = (box if plus else "") + unquote(path)
        return out

    data = {
        "groups": groups,
        "tiles": tiles,
        "box": box,
        "lfgIcons": icon_map("LFG"),
        "moreIcons": icon_map("MORE"),
    }
    text = "// Made by tools/wheel_web_data.py from the app's Wheel.kt and WheelIcons.kt. Do not edit by hand.\n"
    text += "window.LFG_WHEEL = " + json.dumps(data, ensure_ascii=False, indent=1) + ";\n"
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text)
    print(f"{OUT.relative_to(ROOT)}: {len(tiles)} tiles, {len(data['lfgIcons']) + len(data['moreIcons'])} icons")


if __name__ == "__main__":
    main()
