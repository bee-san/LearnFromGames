<div align="center">

<img src="docs/og.png" width="760" alt="LearnFromGames on an AYN Thor: a game's dialogue on the top screen, the line and an Add card button on the bottom screen">

# Learn From Games

**Learn Japanese from the games you're already playing.**

Tap a word in the game, read the entry, press once for an Anki card.

**[Download the APK](https://github.com/bee-san/LearnFromGames/releases/latest)** · [The manual](https://bee-san.github.io/LearnFromGames/) · [Releases](https://github.com/bee-san/LearnFromGames/releases) · [Issues](https://github.com/bee-san/LearnFromGames/issues)

<sub>Made for the AYN Thor · Android 13+ · GPL-3.0-or-later · after <a href="https://github.com/bpwhelan/GameSentenceMiner">GameSentenceMiner</a></sub>

</div>

<table>
<tr>
<td width="61%"><img src="docs/lfg-top.jpg" alt="Top screen: a visual novel's dialogue box, with the word 景色 marked across a line break"></td>
<td width="39%"><img src="docs/lfg-bottom.jpg" alt="Bottom screen: the entry for 景色 and an Add card button"></td>
</tr>
</table>

<sub>The real app, recorded on a two-screen emulator. Art: CC0, see [the manual](https://bee-san.github.io/LearnFromGames/)'s footer.</sub>

Japanese first, and twenty-five more languages: Chinese, Korean, Spanish, French, German and every language [hoshidicts](https://github.com/bee-san/hoshidicts) has a pack for.

## 1. Get started　はじめに

1. **Download** the arm64 APK, for Android 13 or newer.
2. **Open it once.** It fetches the dictionaries and the reader, about 180 MB.
3. **Allow its accessibility service.** That is how it sees the game. No screen-recording prompt.
4. **Install AnkiDroid.** Cards wait in LFG until it is there.

[Download the APK](https://github.com/bee-san/LearnFromGames/releases/latest) · [Get updates with Obtainium](https://github.com/ImranR98/Obtainium), or let LFG update itself. To build it yourself, see [Build](#build).

## 2. Two screens　二画面

1. Top screen: the game, untouched.
2. Tap a word, even one cut by a line break.
3. Bottom screen: the entry and Add card.
4. The pad stays the game's until L3 + R3.

One screen? The entry pops up over the game instead, and [the wheel](#wheel) does the rest.

A game that uses both screens itself keeps them. Settings › Games and apps: "Use one screen for this game", the wheel's One screen slice, or "Use one screen for every game" in Controls. Then LFG stays on the game's screen: the entry shows over the game, and nothing of LFG's goes to the other screen.

<a id="wheel"></a>

## 3. One screen　一画面

Hold the shortcut and a wheel opens over the game. Point, let go.

1. Hold L3 + R3, or your own LFG button. A tap is still lookup.
2. Point with a stick or the D-pad and let go. Or tap a slice.
3. The line on screen stays lit: it is the one the wheel acts on.
4. What it opens sits at the right: a translation, an explanation, a recap, an answer.
5. Slide it right to flick it away. The shortcut closes it too.

Six slices: AI, Card, Furigana, Read once, Boxes and Lines. AI and Boxes open a wheel of their own; B goes back. On two screens, what a slice opens fills the other screen.

## 4. How it reads　読み取り

LFG looks at the screen the way you do. Nothing hooks into the game.

| Knows the game in | Stays on your device |
| --- | --- |
| Cocoon, ES-DE, RetroArch, Eden, Peanuts Native, Steam | Reading, lookups, your lines |

Draw a box round a game's dialogue and only that is read. Lines leave the device only for AI translation, explanations and recaps, once you add a key for OpenRouter or another service, and for your own [Michi](#sending-your-reading-to-michi), if you turn on sending their text; without a key, Translate runs on the device. Your stats leave it only if you turn on Michi.

## 5. Controls　操作方法

1. **L3 + R3**, or any button you pick: start or stop lookup; hold for [the wheel](#wheel). The game hears nothing meanwhile.
2. **D-pad**: ← → by word, ↑ ↓ by line. ↑ past the top goes back through earlier lines.
3. **Left stick**: one character at a time.
4. **Right stick**: scroll the entry.
5. **L1 / R1**: the previous or next entry.
6. **L2 / R2**: the next meaning, picked for the card, or the next box or dictionary name, which **A** opens and closes. Hold to go on.
7. **A** adds the card, **B** closes, **X** steps through the word's kanji and the words its entry links to, **Y** plays the word.
8. **Start**, on a word already in Anki: its card takes this line. On any other word: you know it, or no longer.

Or skip the pad and tap the word on the game.

## 6. Making cards　カード

<img src="docs/screens.png" width="420" align="right" alt="The stand-in game on the top screen and the entry with Add card on the bottom">

One press. The card lands in AnkiDroid with:

- the sentence
- the word, marked
- the definition
- a picture of the game

If you want them:

- the game's voice for the line
- a moving picture

Kiku, Lapis and Senren note types are found by themselves. Every line is kept, so you can make cards after you play.

<br clear="right">

## 7. Stats　記録

Reading time, characters, speed and streak, for each game and overall.

<img src="docs/stats.png" width="640" alt="Stats: reading time, characters, speed and streak">

Set daily goals for time, characters and cards. Characters leave out punctuation and spaces; cards count while they wait for AnkiDroid too. Two home screen widgets show today as rings and the week as bars.

<img src="docs/widgets.png" width="480" alt="The two home screen widgets">

### Sending your reading to Michi

Michi is a study tracker you run yourself. In Settings › Michi, enter its address, press **Save**, and turn on **Send reading to Michi**. It is off until you do. **Test connection** says whether Michi answers and what it already has from LFG.

LFG sends your whole history the first time, then what is new: every half hour while you read, about ten minutes after you stop, and twice a day for anything left. With nothing new, it sends nothing. Without a network, or on a low battery, it waits. When Michi can't be reached, it tries again later with longer and longer pauses. **Send now** doesn't wait.

| | Sent | Never sent |
|---|---|---|
| Lines | An ID, the time, the number of characters, the game, and that it is Japanese. The text only with **Send the text of lines** | Its translation, pictures and sound |
| Cards | A number, the time, the line, the game, and whether AnkiDroid has it | The word, and what is on the card |
| Games and apps | An ID and the title | |

**Send the text of lines** is a switch of its own, and off until you turn it on. What you read on screen then goes to the Michi address set there, so that Michi can count your new words by itself. The lines it already has go once more, with their text; Michi knows them by their ID, so no line counts twice. Turn it off and no more text is sent, but the words Michi has counted stay there. Michi keeps the words and how often they came, not the lines, and needs its dictionary for it. If that was installed later, press **Send again**.

Only Japanese lines that Stats counts are sent. Menus, names, the tutorial and other languages stay on the device, and so do other apps when **Apps in reading time** is off.

The address has to start with `https`, except for a Michi on the same device (`http://localhost`). No backup holds it. LFG sends no key: whoever can reach your Michi can add to it, so keep it on a private network such as Tailscale. If LFG says that Michi still asks for a key, update Michi.

**Send everything again** fills a Michi that lost its data. It adds nothing twice.

## 8. Dictionaries　辞書

Five come with it. Add any Yomitan dictionary zip.

| Dictionary | For |
| --- | --- |
| [Jitendex](https://jitendex.org) | definitions |
| JMnedict | names |
| [Bee's Ultimate Kanji Dictionary](https://github.com/bee-san/bees-ultimate-kanji-dictionary) | kanji |
| [Jiten](https://jiten.moe) | frequency |
| [Bee's Ultimate Grammar Dictionary](https://github.com/bee-san/bees-ultimate-grammar-dictionary) | grammar |

Pitch accent is drawn over the reading. Add local-audio-yomichan to hear the word. A visual novel's cast, found on [VNDB](https://vndb.org), becomes a dictionary of its own.

---

## How it works

```mermaid
flowchart LR
    A[Game on screen] --> B[VOCR<br/>has the text changed<br/>and stopped moving?]
    B --> C[ScreenAI<br/>reads it, with a box<br/>for every character]
    C --> D[Rows grouped into<br/>sentences, furigana dropped]
    D --> E[Tap strips on the game<br/>Controller cursor]
    D --> F[(Lines saved)]
    E --> G[hoshidicts lookup]
    G --> H[Entry on the panel]
    H --> I[AnkiDroid card]
    F --> J[Stats]
```

Reading and lookup run on the device. The network is used for the first-run downloads (the starter dictionaries from GitHub, jitendex.org's releases and api.jiten.moe; ScreenAI's files from Chromium's package store), for a daily look at each dictionary's publisher for a newer release, and, only when you turn them on, for translation, recaps and Ask (questions about a game, answered with OpenRouter’s web search) through OpenRouter, for game names from Steam's Web API, and for sending your stats, and the text of lines if you want, to your own Michi.

## Everything it has

Area by area. All of it works on the Android 13 emulator; what has also run on the Thor or against real apps is under the table.

| Area | What it has |
| --- | --- |
| Tap, read, mine | First run from a clean install. Background reading. Tap strips, the second-screen panel, the one-screen popup. Add card with the picture. Lines saved. |
| Controller | L3 + R3 lookup mode: word, line and character steps, held repeat, entry change, add, close. Any button but the D-pad as the shortcut, which the game never receives. X through the word's kanji, then the words its entry links to. Start giving this line to the card a word already has, or marking a word with none as known. The stick and the D-pad changing places. Select drawing a game's dialogue box with the stick or a finger, the game read in it only afterwards, lookup coming back on the box's first line, and the box read once instead. |
| Dictionaries and lines | Add, order and remove Yomitan dictionaries; Rubi's .vjdict files can be added too. Full entry rendering with pitch accent and frequency. Each dictionary can be marked monolingual, bilingual, names or not on cards: a card's main definition is then the first of each, as Hoshi Reader does, and a name's entry (JMnedict, a game's cast) goes last, apart. A note's field can be given one dictionary, whose entry it then holds alone. Meanings tapped in the entry (or stepped through with L2 and R2) become the card's main definition, with the whole entry in its glossary. Word audio from local-audio-yomichan's `android.db`: a play button, Y in a game, and the card's ExpressionAudio field. Cards from a stored line after the session. Lines has a search: every kept line with what is typed, in the game read last or in all of them. |
| Sound, then motion | Sentence audio added to a card when the next line appears, trimmed to the voice by Silero VAD. Android's voice for a card without one. Animated WebP of the line appearing. |
| Stats | Reading time, characters, speed and streak over 7 days, 30 days, 12 months or all time, against the period before, and a bar for each day or month. Daily goals for hours and characters: today against each, the days that met them, a goal streak, and a goal line on the chart. Two home screen widgets: today against the goals as rings (time, characters and, with a cards-a-day goal, cards; at 4 × 4 the week as small rings too), and the last seven days as bars ([picture](docs/widgets.png)). On [Rubi](https://github.com/bee-san/Rubi_for_vita)'s reading-time rule. |
| Michi | Reading times, characters, cards and game titles sent to a [Michi](#sending-your-reading-to-michi) of your own, if wanted. The text of lines only with a second switch. |
| Languages | Twenty-six, each with its own dictionaries and its Wiktionary dictionary fetched when picked. Inflected words found from their dictionary form by hoshidicts' language packs. Japanese alone has kana repair for pixel fonts, furigana, pitch accent, VNDB's names and VOCR as the change probe. |
| Set-up and tutorial | One question a screen: language, controller and its LFG button, AnkiDroid, games only or everywhere, an OpenRouter key. A practice screen read as a game, with the real lookup, card and wheel; Settings › Tutorial opens it again. |
| Reading | ScreenAI, downloaded in the app, reads the screen once the text holds still; VOCR notices the change. Text the two do not agree on can be read twice, and scenery left out (both off at first). Menus and labels stay tappable but out of the second-screen panel, Lines, stats and recaps. Furigana is never taken for text. Every line kept once, also when shown again. A game can be read automatically, on demand, always or never, and paused from the wheel. |
| Boxes | Box 1, the dialogue box, drawn with a finger or the stick: the game is then read inside it only. Box 2 onwards (a quest log, a name plate) read when picked, or always with box 1. Read once: a box read a single time, as in Rubi. Read box: a box drawn and kept reading. Settings › Games and apps shows each game's boxes on its last picture. |
| Other apps | Text an app draws itself (browsers, chat, ebooks) is read exactly, without OCR. Read when asked: the LFG button over other apps, quick settings tiles (Read screen, Read box) or the shortcut. "LFG" in Android's text-selection menu looks up any selected text. Their lines are kept, and count towards reading time, only if you say so. |
| Over the game's text | Tap a word to look it up. Furigana over kanji, and known words marked by their Anki card (mature or learning) or by your own list, pasted in or added to with an entry's Known button, each on or off from the wheel. A line's only new word has a thicker line under it. "Check all AnkiDroid decks" looks in every deck and note type. |
| Lookup | Popup beside the word, or on the other screen of a two-screen handheld; its transparency set in Controls. Whole words or single characters. Kana and kanji only, if wanted. Search: a word looked up by typing it. A link in a definition opens the word it points at, and Back returns. |
| The wheel | Hold the shortcut. Its tiles: AI, Translate, Explain, Recap, What next?, Ask, Nuance, Culture, Grammar, Readings, Simpler, Other ways, Speaker, your own saved prompts, Boxes, Read once, Read screen, Read box, Lookup, Furigana, Known words, Pick a line, Card, Update card image, Hear, Read aloud, Copy, Lines, Stats, Names, Route guide, Search, Other screen, One screen, Pause reading, Hide LFG, Settings, Profile. Sub-wheels of your own; one wheel for all games or one each; export and import; a transfer file for the desktop app with the wheel and the settings both apps share. Tunable: hold time, stick reach, D-pad pointing or stepping, a tick you hear and feel, size, labels, how much the game dims. |
| AI | Translate with no key and no internet (ML Kit, marked as Google's), or with OpenRouter or another service of your own (its address, a key if it needs one, and a model); every line as it is read, if wanted, leaving out lines that ML Kit's Language ID finds are in another language. A line that comes back in the same game takes the translation it had. Explain, then up to twelve questions a line, three offered after each answer, kept with the line. The wheel's questions about the line. Ask about the game, answered with a web search on OpenRouter, with the screen sent if you like. Recap: the scene, the story so far in arcs, and what next. Answers show as they are written. Prompts carry the lines before, the characters named in them and, for Japanese and Chinese, each word's dictionary reading. Default model DeepSeek Flash; any OpenRouter model can be set, and the key tested. Another service takes the plain request, with no web search; its models can be listed and picked, and the key is kept for its address only. |
| Cards | Kiku, Lapis and Senren note types and their deck found by themselves; any note type, deck and field mapping chosen by hand; LFG's own note type otherwise. Sentence with the word marked, definition, the picture cut to the game without black bars (AVIF), word audio, sentence audio, SentenceTranslation, and the explanation with its questions in MiscInfo. A card of a whole line from the wheel, and "Update card image" for the last one. A word already in Anki can have its card given the line it was met in again: sentence, picture, sound and translation change, the word's own fields stay. Cards made while AnkiDroid cannot be reached wait and go later, and LFG says when they have gone, or which ones AnkiDroid refused, to try again or discard. |
| Character names | A visual novel found on VNDB by its Steam ID or title (or linked by hand), confirmed over the game, then a dictionary of its cast built on the device: names with about 270 honorifics, portraits, descriptions with spoilers hidden unless asked. Names, on the wheel, lists the game's characters. |
| Route guide | For visual novels [VN-Guide](https://kanjieater.github.io/VN-Guide/) has a guide for, found by the game's visual novel on VNDB: open the wheel, pick Route guide, then your route (a character's route shows their face). At each menu the answer to pick is outlined on the game, and a small note says when to save. It moves on by itself. Draw a Choice box, from the same wheel, where the answers show, so only that is looked at. After GameSentenceMiner's VN guide. |
| Games | The game inside Cocoon, ES-DE, RetroArch, Eden, Peanuts Native and Steam (by your Steam profile and Web API key) named by itself; any game or app renamed. Steam games have their store header as a cover. A game can switch to a profile of its own as it starts. A game that uses both screens itself can keep them: "Use one screen for this game" on its row. |
| Profiles | A language and settings for each, switched from a quick settings tile, the wheel or by game. Keys, backups and game folders shared. |
| Backup and export | Lines, stats, recaps, waiting cards and settings in one file, with or without screenshots; automatic daily or weekly into a folder of your choice, keeping the last few. Lines as a spreadsheet, and a file GameSentenceMiner can import kept up to date. Keys never go in a backup. |
| Updates | LFG fetches its new releases by itself and installs them after a tap. It goes straight to the newest, however many came out in between: Install checks once more, and gets a newer one first. With no internet, the one already downloaded goes in. Dictionaries with a known next release (Jitendex, JMdict, JMnedict, Jiten) updated daily, keeping their place. Downloads can wait for Wi-Fi. |
| Look and sound | Light, dark or the system's; thirteen colour schemes, from Blood red to Solarized. Six looks for dictionary entries, from compact to large. Buttons that click; a wheel and lookup you hear; a volume for both, quieter in headphones, never on a card's audio. |
| Help | Settings › search finds any setting by name or what you would call it. A diagnostics report to copy or share. Dialogue screenshots saved and sent, to train a better reader. Full screenshots kept for as long as you choose, and cleaned up on request. |

Not yet run on the emulator or the Thor, only checked by unit tests: links in a definition, and giving a card another line. Android may refuse Peanuts Native's folder; its games are named when started from ES-DE, which is checked against ES-DE's log and not yet with a game in Peanuts Native.

### Against real apps

- **PPSSPP 1.20.4** (its Japanese menus; no game was run in it): read, tap
  strips placed, tap lookup and the panel all work. It showed two faults, now
  fixed: a moving background made the first pass read slightly different text
  on every frame, so the screen never counted as still and was never read
  (text now settles when only a character in twenty differs, and is read
  anyway after six seconds of never holding still); and with dozens of pieces
  of text on screen the panel listed them all and pushed the entry off it.
  Still wrong there: icons beside labels are read as stray characters
  ("[1) オーディオ"). Every menu label was saved as a line; menus and labels
  are now told apart (`core/InterfaceText.kt`, and `core/LineSorter.kt` for
  text that arrives six pieces or more at once, as a menu's does) and kept out
  of Lines and the stats, but this has not been run against PPSSPP again, nor
  against any game: the rules are checked on written-out sequences of
  readings (`LineSorterTest`).
- **Lapis 1.7.0 and Senren 5.1.0**, imported into AnkiDroid from their release
  decks: a card made from the game lands in the right fields of each. Kiku
  2.1.0's fields are checked against the mapping but no card was made in it.
  While cards are going to the app's own note type it looks again each time,
  so one of the three installed later is picked up without "Find again".
- **The release build** on the Android 15 emulator: reading with ScreenAI,
  lookup, the styled entry and a card all work after shrinking.
- **Sentence audio on the AYN Thor** (Android 13), with the stand-in game on
  the top screen: Android's question comes up over the game as it opens, and
  after one tap a card made from a line gets the voice, cut from the music and
  added to its AnkiDroid note (SentenceAudio in Kiku). This holds with the
  Thor's volume at nothing too. A sound that began after LFG started listening
  (a game opened afterwards, or a voice played as a sound of its own) used to
  be recorded as silence; LFG now begins listening again whenever one more
  thing starts to play, missing only its first tenth of a second or two. A game
  on the Thor's lower screen is another matter: the Thor plays no sound from an
  app there. Not run with a real game.

### Not done, or not known

- The plan's "Prove first" questions that need the device are all still open:
  whether the controller stays with the game after a touch on the Thor's
  bottom screen, AYN firmware and quickly changing overlay windows, AnkiDroid
  answering after a cold start there, and what background reading costs in
  battery and heat. The emulator answered the others (see below).
  Settings › Help and diagnostics › Device check goes through each of them, and
  the ones below that need a handheld, and makes one report to share. Its
  battery check gives numbers, not a verdict. It has run only on the emulator.
- How long it takes from text appearing to a word that can be looked up has not
  been measured on a handheld. Settings › Help and diagnostics › Reading speed
  measures it, step by step; it has run on the emulator.
- The dialogue box has run on the Android 13 emulator with the stand-in game:
  not on a handheld, and not on a real game. The box LFG offers the first
  time a game is read, where its first lines were, is not yet tried on a real
  game. There is no box for each of a game's screens, so a game whose text
  moves about is better left on its whole screen.
- Character names have not yet been measured on the Thor: build time,
  import time and disk size for a large cast, and how the card looks in the popup.
- Assyrian Neo-Aramaic is offered but not read well: ScreenAI has no
  recogniser for Syriac script.
- Every other language was read and looked up on the emulator with one
  screen (2026-11-29). Not yet on a real phone.
- A text hook as a second source of lines (the plan's "after that, if wanted")
  is not built. The intent is for the app to be the texthooker itself, not to
  listen to another one.

### How fast it is

`tools/bench.sh` runs the stand-in game through three phases and prints the
app's CPU use and its own step timings (logcat tag `LfgPerf`). These figures
are from the release build on a 4-core x86_64 emulator with software graphics,
at 1080p; they say where the time goes, not what a handheld will show.

| Phase | Before | After |
| --- | --- | --- |
| The same line sitting on screen | 31.5% of a core | 7.6% |
| Advancing a line every 4 s | 48.2% | 40.0% |
| Advancing and looking a word up | 53.1% | 45.2% |
| From text read to text tappable | read + 180 ms for the picture | read + 8 ms |

What changed: a picture identical to the last one is not copied or probed
again (the probe was 110 ms of every look); after ten seconds unchanged the
screen is looked at half as often; the screenshot is copied off the main
thread; and the card's picture is written behind the reading instead of in
front of it. What is left, per look: copying the screenshot out of graphics
memory (40 ms here), the probe on a changing screen (90 ms), and a full
reading per new line.

A reading is much shorter than it was then:

| One reading by ScreenAI | Time | Measured on |
| --- | --- | --- |
| The rows around the text (25 November 2026) | 43 ms | AYN Thor |
| The same, with text looked for at its own size (27 November 2026) | 36 ms, where it took 107 | x86_64 emulator, median of the 931 screens below |

The second has not been timed on the Thor. Most of the wait for a line is not the
reading but LFG looking about every 0.4 s and waiting for the text to hold still.
Settings › Help and diagnostics › Reading speed times all of it on the device it
runs on.

**Faster reading** (Settings › Text recognition, off at first, Android 13 and older)
shortens that wait. While sentence audio or animated pictures already record the
screen, the game's pictures come from that recording, which Android does not limit
to three a second as it does screenshots. LFG first checks that both give the same
pixels, and goes back to screenshots whenever they do not. It is not used while
furigana or known words show, nor behind an open entry. Same build, setting off and
on, in both orders, on the 4-core x86_64 Android 13 emulator with software graphics
(26 December 2026), from the whole line being on screen to its words being there to
look up:

| | Off: median / nine in ten within | On | Pages each |
| --- | --- | --- | --- |
| A line that appears at once, no 。 at its end | 500 / 634 ms | 454 / 504 ms | 80 |
| The same, ending in 。 | 177 / 337 ms | 168 / 223 ms | 40 |
| A line typed out | 509 / 696 ms | 508 / 642 ms | 90 |
| A line typed out over a moving picture | 1,082 / 1,277 ms | 1,058 / 1,353 ms | 48 |
| Of those, not read within 4 s of the button | 1 | 5 | |
| LFG's CPU use, moving picture | 20% of a core | 33% | |
| Frames the game drew in 40 s | 1,036 and 1,096 | 875 and 942 | |

So there it takes the slowest waits off still scenes, and costs the game about one
frame in seven while its picture moves, as Android draws the screen a second time.
A handheld's graphics chip may well do better; it has not been tried on one.

A second round, on the debug build with its native code now optimised as in a
release (it was built at -O0, which made VOCR and libwebp several times slower
there than for anyone using the app), before and after on the same emulator:

| | Before | After |
| --- | --- | --- |
| Is this the last picture again? (every look) | 15 ms | 1.2 ms |
| Writing a line's screen (behind the reading) | 235 ms | 110 ms |
| CPU, the same line on screen | 8.8% | 7.0% |
| CPU, advancing a line every 4 s | 44.9% | 39.4% |
| CPU, advancing and looking up | 48.8% | 44.4% |
| Sentence audio: finding speech in 30 s | 1.06 s | 0.80 s |

The check fingerprints every fourth row where Android keeps the pixels instead
of copying them into Java (`lfg_pixels.cpp`); pictures go through libwebp at a
quick setting (127 ms and 128 KB a 1080p screen, against Android's 337 ms and
123 KB: `PixelsBench`); and the voice detector's spectrum is an FFT. Reading
only around the text VOCR found was tried and left out: 17% quicker, but 0.8
points fewer lines read exactly on the OCR bench, and text VOCR misses (a
choice menu) would go unread.

A dialogue box the player draws is another matter: nothing outside it is
looked at. With a box 1,802 × 282 around the stand-in game's dialogue, on the
x86_64 emulator, looking for a change took 20 ms where it took 51, and reading
a line 90 ms where it took 278. The box is read with 60 pixels of room around
it (of a 1080p screen): cut closer, 86.6% of the OCR bench's lines were read
exactly against the whole screen's 87.6%; with the room, 87.2%
([#23](https://github.com/bee-san/LearnFromGames/issues/23)).

```sh
adb shell am instrument -w -e count 40 io.github.beesan.lfg/.PixelsBench   # debug build, after the OCR bench's pages are pushed
```

A tap, with the five starter dictionaries: the lookup is 2–5 ms (finding it
and reading its answer), building the entries 3–8 ms, and the popup shows them
in 28–45 ms. The popup's page and every dictionary's stylesheet (a grammar
dictionary's alone is 48 KB) load once; each lookup then swaps in only its
entries, where loading a whole new page took 100–280 ms. Only the first tap
after the service starts pays for that load. The controller's word steps ask
hoshidicts only how long each word is (`match_length`), not for its entries.

`host-build/lfg_dict_host bench <directory of imported dictionaries>` times
lookups on the desktop over every dictionary there: with the five, 0.3–0.8 ms
a lookup and about 6 ms for the word steps of a whole line.

<details>
<summary><b>How well it reads real games</b> (1,570 hooked lines from 167 Vita and PSP games)</summary>

`tools/ocr_bench.py` scores the readers on real game screens whose text is
known: Vita and PSP pages captured with the game's own text hooked
(psandvita's paired data, Rubi's training data), each page letterboxed to
1920x1080 as a handheld shows it. The readers run on the device through the
debug-only `OcrBench` instrumentation, with the app's own clean-up. On the
x86_64 emulator, 931 screens:

| Reader | Character errors | Lines exactly right | Time per screen (median) |
| --- | --- | --- | --- |
| ScreenAI (the reader) | 3.6% | 88% | 36 ms, read as the app does: around the text VOCR found (27 November 2026) |
| VOCR (the change probe) | 4.4% | 86% | 100 ms |

VOCR6 was fine-tuned on these games; on the two held out from it, it misses
5.5% of characters, ScreenAI 6.7%. VOCR reads no vertical text, which is why
it only watches for changes. meikiocr, LFG's first reader, scored 5.1% (75%
exact, 545 ms) and missed lines that are only "……"; ScreenAI replaced it, and
its 45 MB download and ONNX models are gone. ScreenAI read ellipses as any number
of dots; it now counts them by the room they take, which halved its errors.
Every reader's text then goes through `ocr/TextClean.kt`, Rubi's rules for
OCR text (one form of each mark, ー or 一 and ッ or ヶ by context, a text box's
border read as text dropped) and two from the bench (a 「 or 」 read as a
letter; a line of English or numbers with nothing Japanese dropped), which
removes 43% of what ScreenAI read off the dialogue (menus, scene art).

```sh
tools/ocr_bench.py prepare ~/path/to/paired-data OUT     # then push, run and score: see the script's header
```

That data is private. `tools/ocr_bench.py vndb` makes a set anyone can have, of games
VOCR never learnt from: 1,610 rows of text on 679 VNDB screenshots of 171 games (PS
Vita, PSP and PC), out of [vita-vn-ocr](https://github.com/bee-san/vita-vn-ocr)'s test
sets. On it, read as the app reads, on the x86_64 emulator (26 December 2026):

| | Character errors | Rows exactly right | Gained / lost | Time per screen (median) |
| --- | --- | --- | --- | --- |
| ScreenAI around the text VOCR found (what the app does) | 2.1% | 86.9% | | 66 ms |
| The same with "Read unclear text twice" on | 1.8% | 89.9% | 49 / 0 | 74 ms more, on the 53% of screens with something to read again |
| The same with "Leave out scenery" on | 2.2% | 86.7% | 0 / 3 | no more |
| ScreenAI on the whole screen | 1.7% | 89.3% | 86 / 48 | 139 ms |
| VOCR | 4.8% | 80.2% | 115 / 223 | 50 ms |

**Read unclear text twice** (Settings › Text recognition, off at first) is a vote.
VOCR and ScreenAI read 74% of the rows alike, and are then right 98.2% of the time.
Where they differ, ScreenAI reads that part again, with 60 pixels round it, and what
two of the three readings say is kept; when all three differ, the first stays.
Columns are left to ScreenAI, since VOCR reads none: on 372 columns nothing changed. As the
app reads them, 4.6% of their characters are wrong, 77.2% of columns are exactly right and
6 are missed.

**Leave out scenery** (off at first too) drops a row where VOCR saw no text at or near
it. On 344 screens with every piece of text marked, 11 of the 22 rows read where
there is none went, and with them 26 menu labels, 2 signs and a speaker's name, but no
dialogue or choice. On the rows above it lost three answers of PC menus.
It does little because ScreenAI is already given only the rows around what VOCR found.

The columns and the marked screens were scored again on 29 December 2026, from the same
readings: `tools/ocr_bench.py` had put the text marked on 35 pages of columns and 39 of
the marked screens in the wrong place. The rows in the table were not touched by it.

These are single screenshots, many of them JPEGs, not a game being played, and the
PC rows were labelled by other readers agreeing and checked by hand in part. Neither
setting has been tried on a handheld. On the drawn screens below, neither changes a
whole piece.

```sh
git clone https://github.com/bee-san/vita-vn-ocr && tools/ocr_bench.py vndb vita-vn-ocr OUT
adb shell am instrument -w -e language ja -e engines screenai-bands,vote,seen io.github.beesan.lfg/.OcrBench
tools/ocr_bench.py score OUT --against screenai-bands && tools/ocr_bench.py scenery OUT
```

</details>

<details>
<summary><b>How well it reads</b> (scores on a drawn test set)</summary>

`tools/make_ocr_corpus.py` draws twelve harder screens with their true text
(wrapped sentences, furigana, busy backgrounds, no text box, 720p, letterboxed,
choices, dark-on-light, novel pages, vertical, status text, name plates), and
`tools/score_ocr.py` scores what the readers made of them. These are drawn
screens, not real games.

| Reader | Whole pieces read exactly | Mean character accuracy | Extra pieces |
| --- | --- | --- | --- |
| ScreenAI, rows as read | 11 of 20 | 0.875 | 11 |
| ScreenAI, grouped | 18 of 20 | 0.995 | 0 |
| meikiocr (since removed), rows as read | 10 of 20 | 0.873 | 10 |
| meikiocr (since removed), grouped | 17 of 20 | 0.992 | 0 |

"Grouped" is what the app does with a reading (`core/Blocks.kt`): rows that
sit like the lines of one text box become one piece, so a wrapped sentence is
one line in the store and on a card, and a word cut by the line break can be
tapped and is marked on both rows; furigana is dropped. What is still wrong:
ScreenAI took 頷 for 領; meikiocr, the reader before it, dropped a digit and a comma in status text;
and one case is the corpus's own fault (its vertical punctuation is drawn where
no game puts it). A small kana-only name plate set as close to its line as
furigana, over a kanji, is taken for furigana.

</details>

<details>
<summary><b>Where this differs from the plan</b></summary>

- **What counts as a game.** The plan reads whatever app is in front. In
  testing that put tap strips over Android's file picker and swallowed taps on
  its labels. An app is now read automatically only while it is fullscreen (no
  status or navigation bar on its screen) and shows few text items of its own
  (a phone held sideways hides the bars for every app; a game draws its text
  into one picture), or if it declares itself a game or is a known emulator. Settings › Games and apps has Automatic, On demand, Always and Never for each.
- **Pictures of the game.** From Android 14 the service pictures the game's
  own window, so the app's mark and popup are never in a frame. On Android 13
  it pictures the whole screen: reading pauses while a word is marked on the
  game, and text under other windows (a system dialog) is ignored.
- **Note type ties.** Hachidori stops and asks when two supported note types
  hold the same number of notes, or none has any. This app never asks: a tie
  goes to the older note type and an unused one is still used.
- **`cards.payload`** is an extra column: the card's content, so a card made
  without AnkiDroid can be sent later.

</details>

<details>
<summary><b>What the emulator answered from the plan's "Prove first"</b></summary>

- A service is handed real gamepad buttons (not ones injected with `adb shell
  input`), and a D-pad that arrives as an axis reaches a focused overlay
  window. The game sees the shortcut's own buttons; nothing after that.
- bee-san/hoshidicts builds with NDK r29 and needs CMake 3.31. JMdict (528,000
  entries) imports in well under a second on a desktop core.
- screenai_ocr builds with the NDK and reads the test screens exactly as on the
  desktop. On a 4-core x86_64 emulator a 1080p frame takes 115–130 ms.
- VOCR reads a 1080p frame in 20–30 ms on a desktop core.
- AnkiDroid answers while closed, creates the note type and deck, and takes a
  field update on an existing note.
- The accessibility switch survives a reboot and the service rebinds by itself.
- arm64, under `qemu-aarch64`: hoshidicts imports JMdict and answers lookups
  byte for byte as on x86_64; VOCR (its NEON path) reads the test screens the
  same; ScreenAI reads the same characters, with character boxes up to 9 px
  from the x86_64 ones.

</details>

## Install

Releases are on GitHub, one APK for each kind of device (arm64 for handhelds, x86_64 for emulators), and [Obtainium](https://github.com/ImranR98/Obtainium) can follow them. Each release lists its APKs' SHA-256, to check a download against.

### If Play Protect warns

Play Protect warns about apps that are not from Google Play and ask for what LFG asks for. To install anyway, tap **More details › Install anyway**, or use `adb install`.

What LFG asks for, and why:

- **Accessibility service** (reads windows, takes screenshots): to see the game's text. Reading and lookup happen on the device.
- **Microphone** (`RECORD_AUDIO`): Android needs it to record the game's sound for sentence audio. Only used once sentence audio is on; it never hears the microphone.
- **Install apps** (`REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`): to install LFG's own updates from its GitHub releases, only when you tap to.

Lines leave the device only for AI translation, explanations, recaps and questions, and only once you set one up: OpenRouter with a key, or another service with its address and a model. Without one, Translate runs on the device. When and how much you read, and the titles, leave it only once you turn on [Michi](#sending-your-reading-to-michi), and the text of lines goes there only once you turn that on as well.

## Build

Needs JDK 17, the Android SDK (platform 36), NDK 29.0.14206865, and CMake 3.31
or later on `PATH` (the SDK's own CMake packages are too old for hoshidicts).

```sh
git submodule update --init --recursive
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

`tools/check.sh` runs everything the GitHub check does: unit tests, lint and
both APKs. To run it before every push:

```sh
git config core.hooksPath .githooks   # once per clone; skip a push's check with --no-verify
```

A release is one shrunk APK per kind of device (about 15 MB for arm64, 17 MB
for x86_64):

```sh
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-arm64-v8a-release.apk, app-x86_64-release.apk
```

It is signed with your own key if `keystore.properties` (not kept in git) is
beside `settings.gradle.kts`, and with the debug key otherwise, which installs
but can never be updated by a properly signed build:

```sh
keytool -genkeypair -v -keystore release.jks -alias lfg -keyalg RSA -keysize 4096 -validity 10000
printf 'storeFile=release.jks\nstorePassword=…\nkeyAlias=lfg\nkeyPassword=…\n' > keystore.properties
```

`.github/workflows/release.yml` does the same on GitHub when a tag like
`v0.2.0` is pushed, and attaches the APKs to a release for Obtainium; its
header lists the four secrets it needs. `check.yml` runs the tests and lint on
every push.

ScreenAI's library is built separately, once, and is not kept in git. Without
it the app still builds, but nothing reads the screen.

```sh
ANDROID_NDK=/path/to/ndk/29.0.14206865 tools/build_screenai.sh   # about 8 minutes; fills app/src/main/jniLibs
```

The dictionary and VOCR boundaries also build and run on the build machine:

```sh
cmake -S app/src/main/cpp -B host-build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build host-build
./host-build/lfg_dict_host import JMdict_english.zip dicts
./host-build/lfg_dict_host lookup "dicts/JMdict [2026-11-17]" 見たんだ
gunzip -c shared/test/screens/dialogue.argb.gz > dialogue.argb
./host-build/lfg_vocr_host app/src/main/assets/vocr/VOCR6.2_N_w8g2.vocr app/src/main/assets/vocr/textspot8_t64n8c16_w8.vtsp dialogue.argb
```

The same tests build for arm64 and run under `qemu-aarch64`:

```sh
cmake -S app/src/main/cpp -B arm64-tests -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static -DLFG_HOST_TESTS=ON -DCMAKE_EXE_LINKER_FLAGS=-static
cmake --build arm64-tests
qemu-aarch64 arm64-tests/lfg_dict_host lookup "dicts/JMdict [2026-11-17]" 見たんだ
```

## Trying it without a handheld

```sh
./gradlew :app:assembleDebug :fakegame:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
adb install fakegame/build/outputs/apk/debug/fakegame-debug.apk
```

To score ScreenAI on the corpus (through the host `run_ocr` that
`tools/build_screenai.sh`'s sources also build):

```sh
python3 tools/make_ocr_corpus.py corpus
LFG_CORPUS=$PWD/corpus ./gradlew :app:testDebugUnitTest --tests '*OcrCorpusReport*'
tools/score_ocr.py corpus --show
```

`fakegame` is a dialogue box whose text types itself out and advances on a tap
or a button, with a tone as its "voice". Started with `--ez music true` it
plays music throughout instead, and speaks `voice.s16le` (16 kHz, 16-bit, mono;
the tests' own is `shared/test/vad/voice.s16le`) from its external
files folder on two lines in three, which is how voice trimming is checked.
`tools/virtual_pad.py` plays a gamepad on the emulator. Do not use `uiautomator dump` while testing: it suspends
accessibility services while it runs.

## Layout

- `app/src/main/cpp` — `lfg_dict` (hoshidicts to JSON), `lfg_vocr`, `lfg_screenai`, `lfg_webp`, `lfg_pixels` (frame fingerprints, quick WebP), `lfg_jni`, and host tests
- `app/src/main/kotlin/io/github/beesan/lfg`
  - `core` — the line record, grouping rows into text blocks, tap hit-testing, settle detection, the text cursor, reading-time rules
  - `ocr` — VOCR, ScreenAI, its download, and TextClean
  - `dict` — the engine's JNI face, entries as text and as HTML, dictionary management
  - `lookup` — lookup from a character, by touch or controller
  - `anki` — note type detection and field filling, AnkiDroid calls, cards, sentence audio
  - `data` — the Room store
  - `capture` — the accessibility service, the reading pipeline, sound capture
  - `overlay` — tap strips, mark, popup, panel, controller input
  - `ui` — set-up, lines, settings, stats
  - `widget` — the home screen widgets
  - `ask` — translation and recaps through OpenRouter or another service
  - `backup` — backup and restore, by hand and on a schedule
  - `michi` — sending the reading history to a Michi
  - `games` — naming the game inside an emulator, and covers
  - `Diagnostics.kt` — the report in Settings › Help and diagnostics
- `fakegame` — the stand-in game
- `third_party/hoshidicts`, `third_party/libwebp` — submodules
- `shared` — test cases, test screens, VOCR's runtime, the voice detector's weights and ScreenAI's patches: what a second app uses too (`shared/README.md`)
- `tools` — `build_screenai.sh`, `make_test_screens.py`, `make_ocr_corpus.py`, `score_ocr.py`, `ocr_bench.py`, `bench.sh`, `check.sh`, `virtual_pad.py`

## Licences

The app is GPL-3.0-or-later, as hoshidicts is.

- VOCR's runtime (bee-san/vita-vn-ocr) is GPL-3.0-or-later. **Its weights, in
  `app/src/main/assets/vocr`, are for non-commercial use only**; the attribution
  files beside them say why.
- screenai_ocr (AuroraWright) is MPL-2.0. The model files it runs are Google's,
  published for Chromium; no licence for them was found, so the app downloads
  them from Chromium's package store and never ships them.
- The looks for dictionary entries (`app/src/main/assets/looks`) are adapted from
  [Furoshiki](https://github.com/sommepo/furoshiki)'s popup themes, GPL-2.0-or-later; so are the colours Bunko and Kon.
- libwebp is BSD-3-Clause. AnkiDroid's API is LGPL-3.0.
- ML Kit's on-device translation (`com.google.mlkit:translate`) is Google's and is not open source: it comes
  under the [ML Kit terms](https://developers.google.com/ml-kit/terms), which ask that its translations be
  shown as Google's. The text it translates stays on the device; ML Kit itself sends Google figures on how
  it is used. A GPL app that links it is a question for whoever distributes the app.
- FireRedVAD (FireRedTeam) is Apache-2.0. Its model's weights ship from `shared/assets/vad`, run by the app's own port of it.
- What is in `shared` is listed there with its licence.
- Button sounds: the "HI-75 soft" recordings of Josh Comeau's [button-sounds](https://buttons.joshwcomeau.com/),
  cut into `shared/sounds/res/raw/click_*.wav`, are MIT:

  > MIT License
  >
  > Copyright (c) 2026-present Josh Comeau
  >
  > Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
  >
  > The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
  >
  > THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

- The wheel's and lookup's sounds (`shared/sounds/res/raw/sound_*.wav`) were made for LFG from the Hi75
  recordings above and from marimba notes and a swish that [Earshot](https://github.com/Leonxlnx/earshot)
  (MIT) renders in code. `tools/sounds` says how each is made.

## Thanks

LFG stands on [GameSentenceMiner](https://github.com/bpwhelan/GameSentenceMiner), [hoshidicts](https://github.com/bee-san/hoshidicts), [VOCR](https://github.com/bee-san/vita-vn-ocr), [screenai_ocr](https://github.com/AuroraWright/screenai_ocr), [AnkiDroid](https://github.com/ankidroid/Anki-Android), [PlayTranslate](https://github.com/dominostars/playtranslate) (reading a line at once when it ends a sentence, and Yomitan's update rule), [Silero VAD](https://github.com/snakers4/silero-vad), [Droid Sentence Miner](https://github.com/WilsonNet/droid-sentence-miner) (evening out a line's loudness), [Jitendex](https://jitendex.org), JMdict, JMnedict, [Jiten](https://jiten.moe), [Bee's Ultimate Kanji Dictionary](https://github.com/bee-san/bees-ultimate-kanji-dictionary), [Bee's Ultimate Grammar Dictionary](https://github.com/bee-san/bees-ultimate-grammar-dictionary), [VNDB](https://vndb.org), [Japanese Character Name Dictionary](https://github.com/bee-san/Japanese_Character_Name_Dictionary) and [Hachidori](https://github.com/bee-san/hachidori), and on the Kiku, Lapis and Senren note types.

The plan and screen designs this was built from: <https://claude.ai/artifact/PahaxprErjPmLGocbz6pPW>
