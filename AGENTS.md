# Notes for coding agents

What has gone wrong before, so it does not again. Read this before building, installing or releasing.

## The Thor runs main, and main has everything

On 2026-11-22 the Thor was running a build of a local branch with 49 commits that were never pushed, so the v0.1.3 release from `main` silently took away the dialogue box, one-button lookup and more. To stop that happening again:

- **Push to `main` often.** Finished work goes to `main` as soon as `tools/check.sh` passes, not to a side branch that waits. The user has asked for this.
- **Never install on the Thor from a branch that is not `main`.** Merge it into `main` and push first, then build from `main`.
- **Before building for the Thor or tagging a release**, check that nothing is left behind:
  ```sh
  git fetch
  git log --oneline origin/main..HEAD        # must be empty: pushed
  git log --oneline HEAD..origin/main        # must be empty: up to date
  for b in $(git branch --format='%(refname:short)' --no-merged origin/main); do echo "$b: $(git rev-list --count origin/main..$b) unmerged"; done
  ```
  An unmerged branch with real work is merged first or named to the user; it is never dropped quietly.
- **Compare with what is installed:** `adb -s f34c1a3d shell dumpsys package io.github.beesan.lfg | grep -E 'versionCode|versionName'`. If the installed build has features `main` lacks, stop and find the branch it came from.

## A fresh checkout or worktree does not build as it is

- `git submodule update --init --recursive`. Without `--recursive`, hoshidicts' own submodules (glaze, zstd, libdeflate…) are empty and CMake fails.
- Copy `local.properties` from the main checkout (it points at the SDK in `~/.local/share/chimahon-android-sdk`).
- **ScreenAI is not in git.** `app/src/main/jniLibs/<abi>/libchromescreenai.so` is ignored and made by `tools/build_screenai.sh`. Without it the APK builds fine but has no ScreenAI, and the app has no reader. Copy it from the main checkout, take it out of the release APK of the same tag, or run the script.
- **Check every APK before installing it:** `unzip -l <apk> | grep '\.so'` must list `libchromescreenai.so`, `liblfg.so`, `liblfg_avif.so` and `libandroidx.graphics.path.so` (and ML Kit's `libtranslate_jni.so` and `liblanguage_id_l2c_jni.so`, which Gradle brings by itself).

## Releases

- Push a `vX.Y.Z` tag on `main`. `.github/workflows/release.yml` builds both signed APKs and makes the GitHub release, with notes generated from pull requests only: work pushed straight to `main` needs the notes written by hand (`gh release edit vX.Y.Z --notes-file …`, with the user's go-ahead).
- Versions so far bump the last number, features included.
- The workflow takes about a quarter of an hour. `gh run watch` outlives a ten-minute command: ask `gh run view <id> --json status,conclusion` in a loop instead.
- Build the release at the desk once before tagging when a library was added (`./gradlew :app:assembleRelease`, signed with the debug key when there is no keystore): the shrinker only runs there, and the debug build says nothing about it.
- Four old branches show as unmerged in the check above and are not: `backup/local-main-526df5f`, `claude/determined-mccarthy-8a0eb3`, `recap-current-game` and `sentence-audio-lower-screen`. Their work is on `main` under other commits (checked 2026-11-26).
- From v0.1.16 a build's version code comes from its version name (`app/build.gradle.kts`): major × 1,000,000 + minor × 1,000 + patch, so 0.1.16 is 1016. The workflow and a desk build of the same tag get the same code. Releases up to v0.1.15 carry the workflow's run number (v0.1.3 is 4). `LFG_VERSION_CODE` still sets a code by hand.
- The release key lives in `~/.config/lfg-release/` and in the repository's secrets. Never make a new one or overwrite the secrets.

## The AYN Thor (adb serial `f34c1a3d`)

- **From v0.1.16 a GitHub release installs over what the Thor runs, and LFG updates itself there.** A release's code comes from its version (0.1.16 is 1016), which is above the desk build on the Thor (1015, made for v0.1.15). A release older than v0.1.16 is still refused as a downgrade. A desk build of a tag gets the same code by itself and installs over the same version, signed with the release key:
  ```sh
  cp ~/.config/lfg-release/keystore.properties .
  LFG_VERSION_NAME=vX.Y.Z ./gradlew :app:assembleRelease
  rm keystore.properties
  ```
  Then check the `.so` list above, and `adb -s f34c1a3d install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk`. Android refuses a code below the one installed (`adb shell dumpsys package io.github.beesan.lfg | grep versionCode`): a desk build with no `LFG_VERSION_NAME` is 0.1.0, code 1000.
- **Never uninstall LFG to get round a signature or version error:** it wipes the user's lines, cards and dictionaries.
- After `adb install -r` the reading service is off until it is switched off and on again. Keep AYN's Game Assistant in the list:
  ```sh
  GA=com.odin.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service
  adb -s f34c1a3d shell settings put secure enabled_accessibility_services $GA
  adb -s f34c1a3d shell settings put secure enabled_accessibility_services "$GA:io.github.beesan.lfg/io.github.beesan.lfg.capture.LfgAccessibilityService"
  ```
- "Install it" means the finished, working app: it is not done until the install succeeded, the service is running, and nothing crashed in `logcat`.

## The emulator

- `lfg_api33` (Android 13, as the Thor) on port 5560. Test there, not on API 35: an Android 14 API passed on 35 and crashed on 33.
- Never run `uiautomator dump` while testing: it suspends accessibility services.
- **Right after `adb install -r` the service is connected but sees no windows**, even once it is switched off and on: nothing is read, and `LfgPerf` in logcat shows only `front` at about 0.1 ms with no `shot`. Force-stop the app, switch the service off and on again, and test from the second start. A failure seen only on the first run after an install is this, not the code.
- `am force-stop` switches the service off. A running app writes its settings back over a `settings.xml` pushed under it, so stop it first.
- LFG opening on the second screen is `toSecondScreen()` in `MainActivity`: only on a start from out of sight. Moved while showing (the Thor's swap-screens), it stays where it is put.
- The app's pages are on the second screen (`input -d 2 tap`, `adb emu screenrecord screenshot --display 1`); games, and the tutorial, on the first. A row's place differs between the two: the second is narrow, so take a picture before tapping by coordinates.
- `tools/virtual_pad.py` talks to plain `adb`: set `ANDROID_SERIAL=emulator-5560`. The pad it makes counts as a connected controller, and goes when the script ends.
- Never read `shared_prefs/secrets.xml`. A test that needs an OpenRouter key types a made-up one into the app (`input text`) and deletes it in Settings › Translation afterwards.
- No internet for a test: `adb shell cmd connectivity airplane-mode enable`, and `disable` after.
- A new dependency needs one build without `--offline` before `--offline` works again.

## Reading

- **ScreenAI gives a row a word at a time on some pictures**, where the game sets its words apart (Pokémon) or a sentence ends mid-row. `ScreenAi.joined` puts the row together again before anything else sees it. Without it the words of two rows group as columns (`Blocks`), and a word alone is taken for a menu's label and hidden (`InterfaceText`).
- To see what the readers make of real screens: push PNGs to the app's `ocrbench/` folder and run `OcrBench` (debug build). `-e language ja` reads as the app does, `-e clean false` leaves `TextClean` out, and the `probe` engine is VOCR as the settle detector sees it. The emulator's own corpus is in `ocrbench.vita/`: move it back when done.
- A backup's `files/frames` are the screens the lines were read from, and `game_lines.box` says where: the way to reproduce a reading bug from the owner's own play.
- Before Android 14 (the Thor) a picture is of the whole screen, entry and all. While a word is looked up the game is only watched (`ReadingPipeline.watch`), and the entry stands aside for a clean picture when the story's text changes. Only rows where the story is, or as long as a line, count (`telling`): over a picture that moves, the probe reads scraps that differ at each look, and the entry blinked.
- **The entry hides only when the reader agrees the text changed** (`readsAlike` in `ReadingPipeline.watch`): what the probe takes for a change is read by ScreenAI on that picture and on the last clean one, ours painted out of both. Only what hides text is painted out (`OverlayHost.drawnOn`): the entry's shadow was too, and took the top half of the word's own row, which then read as other rubbish at each look (2026-11-30). Standing aside counts as for nothing when the new reading says the same (`Reading.sameStory`), or the wait between blinks never grows. To count blinks: the stand-in game with `--ez scene true --ez busy true`, lookup opened and left alone, and `the text changed behind the entry` in logcat. One just after opening can be real (the page before was still the one read); add `--ei auto 12000` to see that every page turned is still followed.
- **Every loop that takes whole-screen pictures must watch past furigana and known-word marks**, as captureLoop does: a region kept reading once skipped every picture while they were drawn over its own lines, and froze on its first subtitle (2026-11-28, emulator, Android 13). The same picture seen again counts as text that held still: a line that ends without 。 in a still scene was otherwise never read.
- **Card pictures are AVIF** (`anki/Avif.kt`, libavif and libaom in `liblfg_avif.so`, loaded only when a card is made); a WebP frame is kept when the AVIF is no smaller. A moving picture is animated AVIF, animated WebP only when the AVIF cannot be made. Frames are WebP: encoding AVIF on the reading path would slow it. Cards need `<img>` (Anki), which is why the picture is an image and not a video.
- **A card's moving picture is kept as video until the card is made** (`capture/VideoRing.kt`): with screen capture on, the capture's display feeds the phone's own H.264 encoder, and the last ten seconds stay as a few hundred KB, decoded only for a card (`FrameRing.animation`). Before, 80 raw frames (31 MB) were copied out ten times a second. A phone with no encoder for the size keeps the old `ImageReader` copies. Frames shown while ours covered the game are left out, and a frame like the one before is never kept twice. Not yet seen on the emulator or the Thor.
- **A screen that screen capture says has not changed is not photographed again** (`capture/ScreenChanges.kt`, `quiet` in `captureLoop`): Android composes the capture's display only when something on the screen moves, and each frame out of the encoder says so. Only on the default screen, only after a picture that was read, never while text settles, was asked for or forgotten (`ReadingPipeline.wantsPicture`), nor with ours on the game; and at least one picture every two seconds whatever it says. `LfgPerf` counts the looks spared as `quiet`. Not yet seen on the emulator or the Thor.
- **A screenshot's pixels are read from its graphics buffer** (`Pixels.argb(HardwareBuffer, …)`, `lfg_pixels.cpp`): no Bitmap is made for a picture that is only probed or watched; one is copied out only to save the picture of lines kept (`Picture`, `Uncopied`). The first screenshot of a run is read both ways: if they differ, or the buffer is the slower (`LfgPixels` in logcat says which), screenshots are copied out as before for the rest of the run.
- Known words: your own list is a file a language (`files/known-words/<tag>.txt`, in every backup); "Look in all of Anki" (`Prefs.knownAllAnki`, off by default) asks AnkiDroid by first-field checksum, then a `*:re:` search of every field for what that missed. Not yet timed on the Thor with a big collection.
- A frequency dictionary that counts words (`frequencyMode: occurrence-based`) takes no part in a word's average rank; one that says so but holds ranks (yomitanfrequencies.org) is marked as ranks when imported (Hachidori #684). Bee's Ultimate Kanji Dictionary's ranks are characters', used only for a tapped kanji (#724).
- Lines kept from one look share a `timestamp`. Every query orders by `rowid` after it, and a list sorted by time afterwards starts oldest first, or the top row lands under the bottom one.
- **Furigana is never text** (`Blocks.isFuriganaOf`, GameSentenceMiner's furigana filter with measured limits, always on): kana smaller than the row under it, tight over a kanji. It comes at up to 0.65 of its row's height; a speaker's name is as small but further off, so the larger it is the nearer it must be. Raising the size limit alone drops names.
- A picture asked for as a window of ours leaves the screen may still show it: LFG's entry was read as the game's text, headword, reading and all. `OverlayHost.oursGoneAt` says when one last left, and a whole-screen picture from the quarter second after is let go.
- **ScreenAI looks for text at the text's own size** (tools/screenai/0006): `Bands.textHeight` gives the smallest probe box's height and the detector scales so that text is 24 px tall, and `Bands` cuts columns as well as rows. A larger or smaller size is not better: what ScreenAI loses jumps about from one size to the next (a line read at 40 and 52 px is lost at 48), so judge a change on the whole OCR bench, never one screen. A page with a column of text keeps the detector's own size. Emulator OCR bench 2026-11-27: 107 ms → 36 ms a read, 3.3% → 3.4% of characters wrong. Not yet timed on the Thor.
- **A game's box 2 onwards can be "always read"** (`DialogueBox.always`, a 7th number in its saved form): it is read with box 1 in the same picture, cut round them all with the game between painted black (`ReadingPipeline.Cut`, `Frame.keepOnly`), so one settle and one read cover them. With no box 1 the whole screen is read already and the flag does nothing. Text in such a box is always a line, never a menu's or scenery; and a game's box read once from the wheel keeps its lines whatever "keep app lines" says. Tested on the emulator by splitting the stand-in game's box across its two rows.
- **A dialogue box is offered once a game** (`core/BoxSuggestion.kt`, `offerBox` in `ServiceRegionRead.kt`): after six lines read on the whole screen, if most sit in one place, that place is shown lit in the box picker with Keep or No (`PickFor.offered`). Asked once whatever the answer (`DialogueBoxes.offered`); a game whose text moves about is given up on after twelve lines. Not over lookup, the wheel, a box being drawn or the VNDB question.
- `Blocks.follows` joins rows up to 0.9 of a row's height apart. Wider was tried for Pokémon's low rows of kana (2026-11-26) and joined a menu's choices and buttons on other games: left as it is.

## Languages

- The rules that take an inflected word back to its dictionary form are hoshidicts' language packs (`third_party/hoshidicts/languages/<code>`), the same ones Hachidori ships. Gradle's `languagePacks` task copies each pack's two JSON files into the APK's assets; Japanese is built into the engine. `core/Language.kt` has one entry a pack and `SetupTest` fails when the two disagree, so a new pack upstream needs its line there.
- Moving the hoshidicts submodule forward: dictionaries people already imported must still open. Import one with the old `lfg_dict_host`, build the new one (`cmake -S app/src/main/cpp -B <dir> && cmake --build <dir> --target lfg_dict_host`), and compare `all <dir> <text>` from both.
- A dictionary belongs to the language it was added under (`InstalledDictionary.language`); only the language being learnt is listed, fetched and looked up in.
- A dictionary added again, or a visual novel's names built again, is imported into `dictionaries-adding` and swapped in on the lookup thread, keeping its place in the order. Imported over the live folder, a failed import deleted the dictionary in use.
- What is Japanese's alone asks `Language.japanese`: `TextClean`'s clean-up (which drops a line with nothing Japanese in it), `KanaRepair`, VOCR as the probe, readings in the AI prompts. Anything new that assumes kana or kanji goes behind it too.
- `TextClean` counts `…` and `。` as Japanese, so English with an ellipsis in it ("Reading the screen…") is kept as a line when Japanese is being learnt. Text of the app's own that a game's reading could see is kept out of the picture, not left to the clean-up.
- **ScreenAI reads a script only with its recogniser** (`Language.script`, kept by `ScreenAiFiles.wanted`). Before v0.1.21 the download kept only Japanese, Chinese and Latin, so Korean, Arabic, Cyrillic, Greek, Georgian and Hebrew read as nothing. Those files now go to `models/screenai-scripts`, fetched again only for a language whose recogniser the old `models/screenai` lacks; a new folder because ScreenAI starts afresh only for another path. A new language in a new script needs its line in `Language.script`. Syriac has no recogniser.
- To test a language end to end: `am start -n io.github.beesan.lfg.fakegame/.GameActivity --es lang ko` (zh, ko, en, es, de, fr, ru, ar, vi, el) shows the stand-in game's pages in it, Arabic set from the right. The OCR bench with `-e language <tag>` uses Japanese's clean-up only for `ja`.
- A language whose pack says `scanStart: word` is looked up from the start of the word touched (`Selection.wordStart`); Japanese, Chinese, Korean and German from the character.
- The AI prompts name the language (`Language.orJapanese(line.language)` for one line, `prefs().learning` for a game) and must come out unchanged for Japanese: `AskLanguageTest` pins them, so a prompt changed on purpose is changed there too.

## Set-up and the tutorial

- Set-up is `core/SetupFlow.kt` (which steps there are) and `ui/SetupScreen.kt`; the tutorial is `ui/PracticeActivity.kt`, which the service reads as a game (`LfgAccessibilityService.practiseOn`). Words there follow the owner's rule: few, plain, every sentence worth reading.
- **Android presses the focused button for a stick click, Start or Select that nothing took, and goes Back for B.** On a page of the app the shortcut itself (L3 + R3) therefore presses whatever has the pad's focus. A page that asks for controller buttons takes them in `dispatchKeyEvent` first, as `MainActivity` does for "Pick your LFG button" and `PracticeActivity` does throughout; and nothing there is focused that a stray press must not reach.
- **Any button but the D-pad can be the LFG button** (`Shortcut.TAKEN`). Where it is picked, A, B, X and Y count only when held for `Shortcut.HOLD_MS` (`MainActivity.dispatchKeyEvent`, `MainViewModel.shortcutHeld`); a short press is given to the page on letting go, so it still presses and goes back. As a one-button shortcut, a face button opens lookup over a game, but in lookup or a wheel's card it keeps its own work there (`oneButton`): B closes.
- **What touch does on a card, the pad does too**: L1 is Again (translate, explain after "Start over?", the tile's answer, the recap shown), R1 clears the recap's chat (`cardAgain`, `cardClearChat`), Start saves a note or sends a question typed in a card. The question boxes on the Ask, Recap and Line pages are `padField`s, so the pad passes through them. The lines' panel on the second screen takes no pad input itself: everything on it has a pad route through the wheel's cards, and its earlier lines through lookup.
- **Up past the top of the screen steps into the game's earlier lines** (`LookupController.move`, `earlier` from `OverlayHost.earlierLine`, `EarlierLines.step`), the lines the panel lists: Up again goes further back, Down comes forward and, past the newest, back to the screen's top row. The word is looked up as a tap on the panel's row does (`lookIn`). On two screens the panel keeps that row in sight; on one the entry opens at the top of the screen with the line above it (`renderPopup` with no span).
- Overriding `dispatchKeyEvent` in an activity fails lint with `RestrictedApi` (it mistakes it for androidx.core's): `@SuppressLint("RestrictedApi")` with a line saying why.
- The tutorial's guide is a strip along the top because the entry opens above the word, two thirds of the screen high: anything lower is covered while a word is looked up.
- The service reads the tutorial only inside the box `PracticeActivity` reports (`practiceBox`), and not before it has one: read whole, the guide's own words become the game's lines. Its lines go when it ends, but for those a card was made from.
- A word already in Anki counts as the tutorial's card (`alreadyInAnki`): the card button would otherwise open AnkiDroid and take the player out of it.
- On a two-screen handheld the tutorial opens on the game's screen and the pages stay on the other. It ends with `finish()` alone: starting `MainActivity` from there carries the app's pages onto the game's screen.
- To see set-up again on the emulator: `am force-stop` the app first (a running app writes its settings back over yours), take `setupDone`, `keepDialogueAsked` and `language` out of `shared_prefs/settings.xml`, then switch the service on again, since a force-stop switches it off.

## The first time a game is opened

- **A game new to LFG is asked about once** (`ui/GameWelcomeActivity.kt`, rules in `core/GameWelcome.kt`): use LFG on it, or not; "No" sets Never. Nothing is read until it is answered (the capture loop skips the game while `welcomed` is false). Backed out of, it is asked again once the game has been away ten seconds. Games with lines kept before it came (v0.1.24 asked about them too) were marked answered by migration 10 to 11; ordinary apps and the tutorial are never asked.
- While it is up the service hears no buttons, and the activity swallows the shortcut's stick clicks, Start and Select: Android would take them for a press of the focused choice.
- **Never means nothing over the game**: it is not front, so no wheel, furigana or marks, and the shortcut does nothing there (`neverFront`), not even read it once. Changing the answer is in Settings › Games and apps.

## Which visual novel a game is

- A new game is asked about its cast in the first-time question's second step, which searches VNDB itself and links or declines. **The question over the game** (`OverlayHost.askVn`) is for the rest: a game known before the first-time question, or one whose search there failed (offline). `CharacterNames.onGameSeen` looks once a run (`findFor`), sets `vndb_suggested` and emits `toAsk`; the service asks whenever that game is in front, until answered (`CharacterNames.asks`).
- `adb logcat -s LfgNames` says what the look found: "VNDB has nothing for …" or "VNDB's v… may be …".

## Settings, sounds and translation

- **Settings pages are built from `ui/SettingsKit.kt`**: rows (`Card`, `SettingText`, `Plain`) go in a `Group("Title")`; on/off is `OnOff` (a switch), a few options `Choice` (a segmented row), numbers `Stepper`. Names are a few words and details a short phrase, never a sentence; anything longer is a `Hint` under the group, or left out. A new page gets an entry in `SETTINGS_GROUPS` with its icon.
- **A card of one thing's settings** (a game's in Games and apps) is parts under a `CardSection` heading, and its buttons go in `Buttons`: the same width side by side, or stacked full width when they do not fit. On the Thor's lower screen (about 470 dp) a picture, words and two buttons in one row left the words a letter a line (2026-12-08).
- **Settings › search is a list kept by hand** (`SettingsIndex.ALL` in `ui/SettingsSearch.kt`): a setting added, renamed or moved gets its row there, with the words people would type for it. `SettingsSearchTest` checks that every row points at a page Settings can open by itself.
- **Colours are `core/Palette.kt`**: a scheme is a `Palette` in `DARK`, in `LIGHT` or in both, and its line in `SCHEMES`. One in only one of the two is that way whatever the theme says (`Palette.fixed`: Bunko and Island light, Phantom and Sheikah dark), and Appearance says so under the theme. A palette holds colours only: Furoshiki's looks (its `shared/popup/themes/*.css`, GPL-2.0-or-later) also set type, corners and borders, which LFG does not take. `PadHintsTest` holds a new scheme's text, accent and buttons to a contrast of 4.5. The picker shows five to a row.
- A new setting is a field of `Prefs` and a line in both `Settings.read()` and `Settings.update()`. One whose default must differ for people already set up is read from a setting they have (`setupDone` from `keepDialogueAsked`), not migrated.
- **Button sounds** play as `USAGE_ASSISTANCE_SONIFICATION`, which game-sound capture never records; a sound played as media would end up on cards. Material's `Button` ignores `LocalIndication`, so `LfgButton` clicks through `rememberClickSource()`, and only inside `ClickSounds { }`: the overlays over a game stay silent.
- **The wheel's and lookup's sounds** are `ui/GameSounds.kt`, one entry a sound, played as sonification like the buttons'. Over a game only what the player did is heard (`lookup.Heard`: a step, a card asked for, made or failed), never a line arriving by itself. With headphones connected, these and the buttons' sounds play at half the volume (`ui/Headphones.kt`): the owner finds them right from the speakers and too loud in headphones. The tick is one sound, the same every time. The files are made by `tools/sounds` (its README has the recipe and why each was chosen); the owner likes the Hi75 thock and a PSP menu's tick, and pure synthesised pops read as cheap.
- **The wheel's top right corner says today's time, characters and cards** (`WheelView.drawToday`), counted as the widgets' rings count them (`StatsWidgets.load`, `WidgetData.brief`) each time the wheel opens, each figure in its ring's colour. It goes to the bottom right when the line left undimmed is in that corner. Not yet seen on the emulator or the Thor.
- **Hearing a sound on the emulator, which has no ears:** `adb shell dumpsys audio | grep "new player"` gives each `SoundPool`'s `piid` (the app makes two: `GameSounds` first, the buttons' when a page opens), and `grep "piid:<n> state:started"` lists one line for each sound played, with its time.
- A field for a key is a password to the keyboard as well (`KeyboardType.Password`), or the keyboard suggests the key and learns it.
- **A card keeps each dictionary's senses apart** (`CardContent.dictionaries`, `anki/CardDefinition.kt`), with the kind its dictionary had when the card was made (Settings › Dictionaries, `DictionaryRepository.kinds`, kept by title and carried to an update's new title). With a monolingual or bilingual dictionary holding the word, MainDefinition is the first of each and Glossary the rest, both filled; otherwise a card is as it always was. "Not on cards" is still looked up in. JMdict and Jitendex are bilingual unless set otherwise. Names dictionaries (JMnedict, and every cast LFG builds from VNDB) are kept out of MainDefinition unless they alone have the word: they end Glossary in a `<div class="names">`, or fill a field mapped to "Names dictionary". A field can also be given one dictionary (`AnkiTarget.dictionaryFields`, Settings › Anki › Field mapping): it then holds that dictionary's senses alone, or nothing, whatever the mapping or kinds say.
- **Senses picked in the entry** (`lookup/SensePicks.kt`, `CardContent.selected`) make a card's MainDefinition, with the whole entry in Glossary. A tap on a meaning picks it or lets it go (`lfgPick` in the entry's script, `EntryLink.SENSE` with the entry and the place in one number); L2 and R2 step one picked meaning through the controller's entry. Picks hold only for the entries they were made in (`LookupState.picksOf`).
- **L2 and R2 stop at each dictionary's name on the way, and A there folds it away or opens it** (`SensePicks.stops`, `LookupState.onName`, `LookupController.press`): no button of its own. A dictionary folded away is its name alone, so its meanings are not stepped to. The page marks the name and brings it into sight (`lfgAt` in the entry's script, checked in Chromium). Not yet tried on the emulator or the Thor.
- **While the controller drives, its buttons are written where they act** (after Furoshiki's popup; never for touch): over a game the popup has L1 and R1 along its top with the entries they step through (`EntryPagerView`, `lookup/EntryPager.kt`), and the controller's entry has Y on its audio button, A on its card button and Start on the second card button (`.lfg-key` in `EntryHtml`, filled by `lfgPad`, passed as `keys` to `EntryWebView.showList` only from `OverlayHost.showEntries(pad = true)`). The line of hints the popup had along its bottom went with it (the owner, 2026-12-07); the lines' panel on the second screen still has it (`hintsText`). The names follow "swap A and B" and are shapes for a PlayStation pad (`core/PadKeys.kt`, by `InputDevice.vendorId`). Not yet seen on the emulator or the Thor.
- **X steps through the headword's kanji, then the words its entry links to** (`LookupController.stepKanji`), as tapping one does, while word notes are off (`Notes.WORD_NOTES`): the next at each press, one with no entry passed over, and the word again after the last.
- **A link in a definition opens the word it points at** (`EntryHtml.linkQuery`: Yomitan's `?query=…`; a web link stays plain text). In a list of entries it is `lfgdict://find/<entry>/<place>`, the place being the word's in `EntryHtml.links(entry)`, which the page and `LookupController.followLink` both read, so they cannot disagree. Only entries matching the whole word show (`Linked.whole`). Where a word was reached from is a stack (`LookupController.trail`): Back, B or the entry's back button goes one step, and `LookupState.backTo` names where to. A new word picked in the line empties it.
- **A word already in Anki can be given the line again** (`CardMaker.update`, `LookupController.updateCard`): the second button beside "in Anki" (`EntryHtml.UPDATE_URL`), Start on the pad. Only the line's fields change (`NoteTypes.lineFields`: sentence, translation, voice, MiscInfo, the picture when the line has one, the main definition when meanings were picked); the word's own fields keep what is in them, edits by hand included. The line the note quoted before lets go of it (`LineStore.detachNote`), or a later "Translate again" there would write over the new sentence's. Its row in `cards` is `Card.STATE_UPDATED`, which shows as a card but is not counted as one made. In the tutorial it only says the word is in Anki. Not yet run against AnkiDroid: on the emulator, check the note's fields and tags after it.
- **A card's SentenceTranslation** (Kiku, Lapis since it was added, Senren's `sentenceTranslation`; `Slot.TRANSLATION`) is always filled: the line's own translation, else one made after the card (`Translator.forCard`), by the model with a key and by ML Kit without a key or internet, fetching its models first if need be. It lands by `CardMaker.refreshTranslation`, which also follows "Translate again" where the field still holds the old one. The app's own LFG note type has it when LFG makes it (`NoteTypes.OWN_FIELDS`); one made earlier is still found by the fields it had (`OWN_CORE`), and gets no translation rather than a second LFG note type.
- **Translate needs no key** (`Prefs.translateReady`): without one, `Translator.translate` goes to ML Kit at once, fetching the language's models first and waiting up to 45 s (`Translator.WAIT_MS`). Explain, the wheel's questions, Ask and Recap still need a key (`aiReady`): check which of the two a screen means when gating it.
- **The default model is `~deepseek/deepseek-flash-latest`** (`Prefs.DEFAULT_MODEL`, chosen 2026-11-29 from OpenRouter's `/api/v1/models`: about $0.04 in and $0.50 out a million tokens, reads pictures, takes the web search tool). gpt-oss-120b read no pictures, so Ask with the screen always failed. A saved `openai/gpt-oss-120b` is read as the new default (`Prefs.OLD_DEFAULT_MODEL`): it was saved for everyone who changed any setting, not chosen.
- **On two screens a question is written on LFG's own page there** (`OverlayHost.startTyping`, the wheel's Ask in `openCard`): an overlay on the second screen gets no keyboard above it, and a card being typed in moves over the game. The wheel's Ask opens the Ask page (`ACTION_ASK_GAME`), a recap's or an explanation's "Ask…" the Recap or Line page with the box focused, as the lines' panel does. One screen keeps the card over the game.
- **Answers stream** (`OpenRouter.request(…, onText)`, `"stream": true`): the deltas are put back together into an ordinary response (`OpenRouter.streamed`), so `answer` and `sources` read it as before. Over a game, `OverlayHost.on*Text` take the text so far into `Answer.partial` while `busy`, and drop a piece that arrives after the answer; an explanation being written hides its QUESTIONS marker (`Explainer.shown`). The recap's story is JSON and is not streamed.
- **What prompts are told besides the lines** (`ask/PromptContext.kt`, made in `App.promptContext`): the characters the lines name (`names/Cast.kt`, kept per visual novel in `files/cast/<vn>.json` when its names are built, and fetched from VNDB once for one built before), and for Japanese and Chinese the line's words with their dictionary readings (`dict/LineWords.kt`, the same split as stepping by word). Only names already in the lines are sent, never aliases or descriptions: either could spoil. A name of one character is too often a plain word to look for.
- **ML Kit's Language ID** (`ask/LineLanguageId.kt`, its model inside the APK) is asked only before "Every line" sends a line by itself: one it is sure is another language is left untranslated (`core/LineLanguage.kt`). A short line, kanji alone for Japanese, and a language it does not know (Old Irish, Assyrian) always go. It brings `liblanguage_id_l2c_jni.so`.
- **ML Kit** stands in for Translate only when OpenRouter cannot be reached (`OpenRouter.Failure.offline`), never for a wrong key. Its models come by Android's download manager and work without Google Play services (seen on the emulator). Its translations are marked as Google's, which its terms ask for. It brought appcompat with it, and with appcompat lint's `AppCompatCustomView`, which is switched off in `app/build.gradle.kts`.

## The wheel maker (docs/wheel)

- **A web page for making a wheel** (`docs/wheel/index.html`, served by GitHub Pages at `/LearnFromGames/wheel/`): it saves the same file as Settings › Wheel › Save as…, and reads one with `WheelSet.decode`'s rules, written again in its script. A change to the wheel's file format changes both.
- Its tiles and icons are `docs/wheel/tiles.js`, made from `core/Wheel.kt` and `core/WheelIcons.kt` by `tools/wheel_web_data.py`. `WheelWebTest` fails when they differ: a new tile or icon means running the script again.

## Updates

- LFG updates itself from its GitHub releases. `core/Updates.kt` has the three steps, each callable alone: `check` (asks GitHub: once a day as the app opens, and daily from `update/UpdateWorker.kt`), `download` (the APK for this device into `cacheDir/update`, held to GitHub's `digest` when it gives one) and `install` (a `PackageInstaller` session). `Updates.state` is what Home's banner and Settings › Help and diagnostics show. GitHub's address is the one constant `LATEST`.
- **Installing only ever follows a tap**, on Home's button or in Settings, never the worker: an install ends LFG and stops the game being read. The worker checks and downloads, no more.
- A debug build never checks (`Updates.asks`): it is signed with another key, so no release goes over it.
- `update/UpdateReceivers.kt`: `InstallReceiver` hears how the install went and opens Android's question the first time; `UpdatedReceiver` (`MY_PACKAGE_REPLACED`) deletes the download and says "LFG x is installed", only for a version LFG installed itself.
- Android asks once to let LFG install apps, and once whether to update; after that an update goes in with no question. It ends LFG: the reading service opens LFG's pages again as it starts (`Updates.reopens`), since only an app with such a service may, and reads on (seen on the emulator; not yet on the Thor).
- Android says nothing when its question is backed out of. The button comes back when LFG's pages are in front again (`Updates.inFront`), and after a minute whatever happens.
- **To try it on the emulator:** two release builds (`LFG_VERSION_NAME=v0.1.90`, then `v0.1.91`; with no keystore both are signed with the debug key) made with `LATEST` pointed at `http://127.0.0.1:<port>/latest` and `android:usesCleartextTraffic="true"` on `<application>`, both put back straight after building. Serve a folder holding the newer APK and a `latest` file in GitHub's form (`tag_name`, `html_url`, `assets` with `name`, `browser_download_url`, `size`, `digest`) with `python3 -m http.server`, `adb reverse tcp:<port> tcp:<port>`, install the older one. Home's banner is under any other notice (sentence audio's "Start"): Settings › search "version" always shows it. Afterwards a debug build is a lower version: `adb install -r -d`.
- An update goes in only with a version code above the one installed, which is why the code comes from the version name (see Releases). "Get updates" is `Prefs.updateApp`, the device's and not a profile's.

## Profiles

- The profile in use **is** the ordinary settings (`Settings`, the `settings` file); one not in use is the same keys in a file of its own (`profile-<id>`), with its Anki target beside it in `profiles`. Changing profile (`Profiles.use`) puts one away and takes the other out, so nothing else in the app knows of profiles.
- **A new setting is each profile's own** unless it is added to `Prefs.withShared` (set-up, keys, backups, game folders, storage and downloads, LFG's own updates, the widget's size, leaving out menus). Wheels, boxes and dictionaries are not a profile's.
- A profile with no name goes by its language's (`ProfileRules.shown`), so it follows a change of language.
- **Tiles:** six `ProfileTile` services in the manifest, off until there are two profiles (`Profiles.syncTiles`). A tile redraws by watching `profiles.list` while it is listening: `TileService.requestListeningState` does nothing for them while the shade is open. Android 13 leaves the tile of a deleted profile greyed out in the shade until the user drags it away.
- Changing to another language over a game reads that game's text as the new language. That is the user's to choose, not a bug to guard.
- A backup carries `profiles.xml` and each `profile-*.xml`; one made before profiles puts back only `settings.xml`.
- A game can have a profile (Settings › Games and apps), kept as `game.<id>` in the `profiles` store. The service changes to it once as the game comes to the front (`GameArrivals`): not again after LFG's pages or a lost emulator name, so a profile changed by hand mid-game stays; a link changed starts that afresh.

## Words the user reads

- The owner's rule (2026-11-26), for set-up and everywhere else: few words; each sentence holds only what is needed; no technical jargon; a sentence not worth reading is taken out. Say what happens for the person ("LFG spots a game by itself"), not how it works.
- A screen asks one thing. What LFG can see for itself (a controller already there, AnkiDroid installed, downloads done) is not asked.
- Say only what is true of every case: "nothing leaves your device" stopped being true the moment a line could be sent to be translated.

## Before building on a technology

- **Ask whether it is still the right one** before building more on it: what Android or the phone already does (a native view, a hardware encoder, a system API), and whether the reason it was chosen still holds. LFG's dictionary entry was a WebView for no reason anyone could give, costing memory and speed. Measure before keeping a heavy choice, and write the reason down here when it is kept.

## Working with helpers

- Helpers sharing one checkout are each given their own files and told not to run Gradle: a build while another is mid-edit fails for both. Compile once they are all back, and expect a test or a caller to need mending.

## Before pushing

- The pre-push hook runs `tools/check.sh` (unit tests, lint, both APKs). Switch it on in a new clone with `git config core.hooksPath .githooks`.
- A Room schema change adds an `AutoMigration` and its exported schema in `app/schemas`.
- Commit messages from an agent end with its `Co-Authored-By:` line.

## Talking to the user

- Short and to the point. Do the thing, say what was done in a line or two, and do not explain what was not asked.
