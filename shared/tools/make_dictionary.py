#!/usr/bin/env python3
"""Writes dictionary/mini.zip: a tiny made-up Yomitan dictionary for tests (two term
banks, a tag bank, a kanji bank, a frequency and a pitch accent, a picture, styles.css).

Usage: python3 shared/tools/make_dictionary.py
"""
import json
import pathlib
import zipfile

OUT = pathlib.Path(__file__).resolve().parent.parent / "test" / "dictionary" / "mini.zip"


def sc(*content):
    return [{"type": "structured-content", "content": list(content)}]


def div(part, *content, **kw):
    node = {"tag": "div", "data": {"part": part}, "content": list(content)}
    node.update(kw)
    return node


def ruby(text, reading):
    return {"tag": "ruby", "content": [text, {"tag": "rt", "content": reading}]}


# The score of a word, how common it is, is made up like the rest: only their order matters.
def main() -> None:
    index = {
        "title": "Mini Test Dictionary",
        "revision": "1.0.0",
        "format": 3,
        "sequenced": True,
        "author": "tests",
        "description": "A tiny dictionary for unit tests.",
        "sourceLanguage": "ja",
        "targetLanguage": "en",
    }
    tags = [
        ["v1", "partOfSpeech", 0, "Ichidan verb", 0],
        ["adj-i", "partOfSpeech", 0, "I-adjective", 0],
        ["★", "popular", -1, "high priority entry", 0],
        ["culture", "expression", 0, "Culture, customs, history", 0],
        ["place", "name", 0, "Place", 0],
    ]
    bank1 = [
        [
            "食べる", "たべる", "v1 vt", "v1", 70,
            sc(div("text", "to eat", " ", ruby("野菜", "やさい"), " ", {"tag": "span", "data": {"part": "keyword"}, "content": "food"})),
            1, "",
        ],
        [
            "猫", "ねこ", "", "", 60,
            sc(div("text", "cat"), div("related", {"tag": "a", "href": "?query=犬&wildcards=off", "content": "犬"})),
            2, "",
        ],
        [
            "高輪ゲートウェイ", "たかなわゲートウェイ", "place", "", 4,
            sc(div("text", "Takanawa Gateway, a station in Tokyo.")),
            3, "",
        ],
        [
            "浅葱色", "あさぎいろ", "", "", 13,
            sc(div("text", "pale blue-green, the colour of scallion leaves.")),
            4, "",
        ],
        [
            "さりげない", "", "", "adj-i", 30,
            sc(div("text", "casual, unconcerned")),
            5, "",
        ],
        [
            "ドキドキ", "", "", "", 25,
            sc(div("text", "heart pounding")),
            6, "",
        ],
        [
            "ほうとう", "", "culture", "", 5,
            sc(div("text", "houtou, a noodle stew from Yamanashi")),
            7, "",
        ],
        [
            "生", "いき", "", "", 50,
            sc(div("text", "raw, fresh")),
            8, "",
        ],
        [
            "アマビエ", "", "culture", "", 2,
            sc(
                div("text", "Amabie, a plague-warding yokai"),
                div("picture", {"tag": "img", "path": "img/amabie.svg", "width": 40.0, "height": 56.67, "sizeUnits": "em", "alt": "Amabie picture", "title": "Amabie"}),
                {"tag": "table", "content": [{"tag": "tbody", "content": [{"tag": "tr", "content": [{"tag": "th", "content": "Year"}, {"tag": "td", "content": "1846"}]}]}]},
            ),
            9, "",
        ],
    ]
    bank2 = [
        [
            "生", "なま", "", "", 49,
            sc(div("text", "raw, draft (beer)")),
            10, "",
        ],
        [
            "猫", "びょう", "", "", 1,
            sc(div("text", "cat (suffix)")),
            11, "",
        ],
        [
            "食べる", "たべる", "★", "v1", 71,
            sc(div("text", "second bank entry for 食べる")),
            12, "",
        ],
        [
            "かわいい", "", "", "adj-i", 40,
            sc(div("text", "cute")),
            13, "",
        ],
        [
            "すごい", "", "", "adj-i", 41,
            sc(div("text", "amazing")),
            14, "",
        ],
        [
            "ネコ", "", "", "", 55,
            sc(div("text", "cat (katakana)")),
            15, "",
        ],
        # Shorter or plainer matches that the spelling-variant tests must rank
        # below the word the sentence is about.
        [
            "カワイ", "", "", "", 6,
            sc(div("text", "Kawai (a name)")),
            16, "",
        ],
        [
            "素", "す", "", "", 7,
            sc(div("text", "plain")),
            17, "",
        ],
        [
            "ケーキ", "", "", "", 35,
            sc(div("text", "cake")),
            18, "",
        ],
        # A common word and a rare one that starts with it in other kana.
        [
            "だ", "", "", "", 90,
            sc(div("text", "to be")),
            19, "",
        ],
        [
            "ダナ", "", "", "", 8,
            sc(div("text", "Dana (a name)")),
            20, "",
        ],
    ]
    kanji = [
        ["猫", "ビョウ", "ねこ", "", ["cat"], {"strokes": 11, "grade": 8, "freq": 1700, "jlpt": 2}],
        ["生", "セイ, ショウ", "い.きる, う.まれる, なま", "", ["life", "raw"], {"strokes": 5, "grade": 1, "freq": 30, "jlpt": 4}],
    ]
    meta = [
        ["食べる", "freq", {"value": 198, "displayValue": "198"}],
        ["食べる", "pitch", {"reading": "たべる", "pitches": [{"position": 2}]}],
        ["猫", "freq", {"value": 1200, "displayValue": "1200"}],
    ]
    styles = 'div[data-sc-part="text"] { margin: 0.2em 0; }\n'

    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("index.json", json.dumps(index, ensure_ascii=False, indent=1))
        z.writestr("styles.css", styles)
        z.writestr("tag_bank_1.json", json.dumps(tags, ensure_ascii=False))
        z.writestr("term_bank_1.json", json.dumps(bank1, ensure_ascii=False))
        z.writestr("term_bank_2.json", json.dumps(bank2, ensure_ascii=False))
        z.writestr("kanji_bank_1.json", json.dumps(kanji, ensure_ascii=False))
        z.writestr("term_meta_bank_1.json", json.dumps(meta, ensure_ascii=False))
        z.writestr("img/amabie.svg", '<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><rect width="8" height="8" fill="#39c"/></svg>')
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
