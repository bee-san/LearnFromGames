#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes docs/wheel/tiles.js, the tiles and icons the web wheel editor offers, and
shared/test/cases/wheel_tiles.json and wheel_icons.json, which the desktop app checks
its own against, from the app's own lists (core/Wheel.kt and core/WheelIcons.kt). WheelWebTest and
SharedCasesTest fail when they disagree: run this again after adding a tile or an icon.

    python3 tools/wheel_web_data.py
"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORE = ROOT / "app/src/main/kotlin/io/github/beesan/lfg/core"
OUT = ROOT / "docs/wheel/tiles.js"
SHARED = ROOT / "shared/test/cases"
ICONS_ABOUT = (
    "Every icon a slice can be given: `icon` names it in a saved wheel, `path` is its drawing, as in wheel_tiles.json. "
    "Made by tools/wheel_web_data.py of LearnFromGames; don't edit by hand."
)
ABOUT = (
    "The wheel's tiles: `tile` names one in a saved wheel, `icon` is its drawing as an SVG path on a square of 24 units, "
    "drawn with a line 1.9 wide and round ends. Made by tools/wheel_web_data.py of LearnFromGames; don't edit by hand."
)

STR = r'"((?:[^"\\]|\\.)*)"'


def unquote(s):
    return json.loads('"' + s + '"')


def write_cases(name, about, cases):
    lines = ",\n".join("    " + json.dumps(case, ensure_ascii=False) for case in cases)
    (SHARED / name).write_text('{\n  "about": ' + json.dumps(about) + ',\n  "cases": [\n' + lines + "\n  ]\n}\n")
    print(f"shared/test/cases/{name}: {len(cases)}")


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

    def const_path(name):
        return unquote(re.search(r"const val " + name + r" = " + STR, icons).group(1))

    def icon_map(name):
        src = re.search(r"val " + name + r": Map<String, String> = linkedMapOf\((.*?)\n    \)", icons, re.S).group(1)
        out = {}
        # "key" to "path", to BOX + "path", or to a const's path (a tile's own icon, not a pickable one).
        entry = re.compile(r'^\s*"((?:[^"\\]|\\.)*)" to (?:(\w+) \+ )?(?:"((?:[^"\\]|\\.)*)"|(\w+)),', re.M)
        for m in entry.finditer(src):
            key, plus, text, ident = m.groups()
            if text is not None:
                out[unquote(key)] = (box if plus == "BOX" else const_path(plus) if plus else "") + unquote(text)
            else:
                out[unquote(key)] = const_path(ident)
        return out

    data = {
        "groups": groups,
        "tiles": tiles,
        "box": box,
        "lfgIcons": icon_map("LFG"),
        "moreIcons": icon_map("MORE"),
        "actionIcons": icon_map("ACTIONS"),
    }
    text = "// Made by tools/wheel_web_data.py from the app's Wheel.kt and WheelIcons.kt. Do not edit by hand.\n"
    text += "window.LFG_WHEEL = " + json.dumps(data, ensure_ascii=False, indent=1) + ";\n"
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text)
    print(f"{OUT.relative_to(ROOT)}: {len(tiles)} tiles, {len(data['lfgIcons']) + len(data['moreIcons'])} icons")

    shared = [{"tile": t["id"], "label": t["label"], "icon": data["lfgIcons"][t["id"]]} for t in tiles if t["id"] in data["lfgIcons"]]
    write_cases("wheel_tiles.json", ABOUT, shared)
    write_cases("wheel_icons.json", ICONS_ABOUT, [{"icon": k, "path": v} for k, v in (data["lfgIcons"] | data["moreIcons"]).items()])


if __name__ == "__main__":
    main()
