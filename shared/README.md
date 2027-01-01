# Shared files

What LearnFromGames and a second app on the same parts both use: test cases, the files they run
on, and code and data that is the same in both. LearnFromGames uses this folder as it is. The
other app keeps a copy of it, pinned to a commit of this repository, and changes nothing in it.

So a change here reaches both. Change a case only when the answer it asks for is wrong, and add
one when both apps should give the answer. An answer only one app should give belongs in that
app's own tests.

## What is here

| Folder | What | Whose, and its licence |
|---|---|---|
| `MICHI.md` | What is counted and sent to Michi, and when: the rules both apps keep | This project, GPL-3.0-or-later |
| `test/cases` | Inputs and the answers both apps must give | This project, GPL-3.0-or-later. All made up, but for the titles of a few real games. `name_suffixes.json` and the romaji cases follow [Japanese Character Name Dictionary](https://github.com/bee-san/Japanese_Character_Name_Dictionary) (MIT, also by Autumn) |
| `test/dictionary/mini.zip` | A made-up Yomitan dictionary of 20 entries, for the lookups | This project, GPL-3.0-or-later |
| `test/screens` | Drawn screens with text, no game's pictures: width, height and ARGB pixels, gzip'd | This project, GPL-3.0-or-later (`tools/make_test_screens.py` of this repository draws three of them) |
| `test/screenai` | What the screen reader answered for those screens, as it gave it | This project, GPL-3.0-or-later |
| `test/vad/voice.s16le` | A line read out by Windows' own voice, 16 kHz | Made for these tests |
| `test/vad/fireredvad_vad.onnx`, `firered_cmvn.ark` | The voice detector as published, to check the apps' own ports against | [FireRedVAD](https://github.com/FireRedTeam/FireRedVAD), Apache-2.0 |
| `assets/vad` | The voice detector's weights, as the apps ship them | FireRedVAD, Apache-2.0: `FIRERED-ATTRIBUTION.md` beside it |
| `assets/anki` | The note type both apps make in Anki when no other suits: its fields, its card and its style | This project, GPL-3.0-or-later |
| `sounds/res/raw/click_*.wav` | A key of a Hi75 keyboard going down and coming up, seven of each: a button's click | Cut from the "HI-75 soft" recordings of Josh Comeau's [button-sounds](https://github.com/joshwcomeau/button-sounds), MIT (`sounds/LICENSE`) |
| `sounds/res/raw/sound_*.wav` | The wheel's and a lookup's sounds. `tools/sounds` of this repository says when each is heard and how it is made | Made from those keys (MIT, `sounds/LICENSE`) and from notes and a swish rendered by [Earshot](https://github.com/Leonxlnx/earshot) (MIT) |
| `vocr` | The text finder's C files | [vita-vn-ocr](https://github.com/bee-san/vita-vn-ocr), GPL-3.0-or-later (`LICENSE` beside it) |
| `screenai-patches` | The changes to the screen reader that are not for one system only | Changes to [screenai_ocr](https://github.com/AuroraWright/screenai_ocr), MPL-2.0 |
| `tools` | What makes the dictionary and the weights | This project, GPL-3.0-or-later |

No game's pictures, sound or text may come in here, nor anything from a dictionary people use:
draw it or make it up.

## The cases

Each file of `test/cases` is JSON, `{"about": "...", "cases": [...]}`, one case to a line. `about`
says what is asked. Offsets into text are left out, because the apps count them differently.

`colours.json` is the list of colour schemes both apps have. Each keeps the colours in its own code,
and its test compares them with the list. Blood began as the second app's own look.

`ai_*.json` are what the apps ask of an AI service and how its answers are read. OpenRouter is the
usual one (`ai_request`, `ai_errors`, `ai_stream`). `ai_address.json` is an address for another
service as typed: the host, where its questions and model list go, or what is wrong with it.
`ai_service_request`, `ai_service_errors` and `ai_service_stream` are that service: OpenRouter's
request shape (no reasoning fields, no tools); lines and midway errors that name the host; a
service never reached (status 0; a local one says to check that it is running); reasoning fields
and a think block written before the answer left out of either service's answers.

`wheel_*.json` are the wheel's aiming, sizes, saved form and icons, and what changing its slices
does. `wheel_inside.json` is about wheels that a slice of another opens, their names, and icons of
one's own. `wheel_tiles.json` and `wheel_icons.json` are made from the app's own lists by
`tools/wheel_web_data.py`. An app may have only some of the tiles, and name one otherwise where it
does something else there; it has all the icons, so that a saved wheel looks the same in both.

`transfer.json` is a transfer file from one app to the other: the wheels, as the saved wheel form
has them, and the settings both apps share. What is missing or unknown in it reads as its usual
value; a version an app does not know is refused.

`guide_*.json` are route guides: what is read from [VN-Guide](https://github.com/kanjieater/VN-Guide)'s
files, how a route is followed, by hand, by the menus on the screen and by a box drawn round them, and
whose face a route shows. The guides, screens and people in them are made up; nothing is copied from
VN-Guide or a game.

`SharedCasesTest`, `SharedMichiTest` for `michi_*.json`, `SharedGuideTest` for `guide_*.json` and
`SharedAiWheelTest` for the wheel's AI slices run them here:
`./gradlew :app:testDebugUnitTest --tests '*Shared*Test'`.
The lookups need the dictionary engine built for the computer the tests run on, which
`tools/check.sh` does; without it that one test is skipped.

## The sounds

All are 16-bit, 48 kHz and mono, so that an app can play them as they are. LearnFromGames takes
`sounds/res` as a folder of Android resources, which is why they lie in `raw`. `sounds.json` says how
loud each one plays. Both apps play the same key coming up as went down, a little higher or lower by
chance (0.97 to 1.03).

## The Anki note type

Either app may come first; the second finds the note type by its name and uses it. Neither ever
changes one that is there: not its look, which may be the person's own by now, and not its fields,
because Anki then asks for a full sync. So a change in `assets/anki` only reaches people who have no
such note type yet. A new field goes at the end of `fields` and into `added_later`; no field is
renamed, moved or taken out.
