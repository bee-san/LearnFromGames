# What goes to Michi

[Michi](https://github.com/bee-san/michi) is a study tracker people run themselves. Both apps send it
what was read, and the same reading must give the same characters, time and cards from either. These
are the rules. The cases are `test/cases/michi_*.json`; Michi's own `docs/API.md` says what it takes.

## Characters

Letters and digits of any language count. Punctuation, spaces, symbols and full-width Latin letters
and digits do not. The app counts and sends the number (`chars`) with every line, with its text or
without, so switching the text on or off changes no total.

## Lines

A line is counted once for each time the game shows it.

- **The same text again is the same line until another line came between.** An empty box between makes
  no difference, however long: the player hid the box, opened a menu or the scene faded. A game that
  really says the same words twice in a row is counted once. That is rare, and such lines are short;
  a line counted twice each time the box is hidden is neither.
- **After another line it is a new one**, long or short.
- **A character read wrong makes no new line.** From 10 characters on one may differ, from 20 two. In
  a shorter line one may, if the two look alike (そうだね and そうだれ, not そうだね and そうだよ).
- **One number for another is a new line**: 三時 and 四時 are never a slip of the reader.
- A line that is typed out is one line. One kana, kanji, letter or digit alone is none.

## Time

The apps send when each line appeared, and Michi works out the time, so there is one rule: a line is
given the time to the next one, at most 2.5 times what the game's pace would take for it, from 2
seconds to 5 minutes. Another game's line next is a break, and the last line has no time.

## Cards

A card counts when it was made, also while it waits for Anki. It is taken out again if Anki refuses it
or the person throws it away. A word Anki has already is no card; if the card had waited, it counts.
A card is sent with its game, because it can reach Michi before its line does.

## Titles

A game goes by its name, without region or version tags in brackets.

## When

Every half hour while something is read, and once it stops: ten minutes after the last line, or as the
game is left where the app can tell. "Send now" sends at once.

- **No answer, or a fault of Michi's own (5xx):** everything is kept and tried again by itself after 10
  minutes, then 20, 40, up to 5 hours.
- **Any other refusal** (a wrong address, a redirect, an older Michi): everything is kept, and nothing
  more is sent until the person has changed something or pressed "Send now". The settings say what to do.
- **A row Michi leaves out** is kept, sent again the next time, and what Michi said of it is shown.
- A redirect is never followed, so what is read only goes to the address that was entered. That is
  https, or this device.

## Settings

The address; "Send reading to Michi", off until it is switched on; and "Send the text of lines", off as
well. What is sent without the text cannot be read back: times, games' names and numbers.
