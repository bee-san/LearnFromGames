# The entry drawn natively, without a WebView

Status: written 2026-12-07. The native view (`ui/EntryNative.kt`) replaces `EntryWebView` everywhere an entry is shown; the WebView stays behind a setting (Settings › Controls › "Draw entries", `Prefs.nativeEntries`) until the native one has been seen on the Thor.

## Goal

Draw a lookup's entries in an ordinary Android view instead of a WebView, as fast or faster, looking and behaving the same.

## How sameness is kept

A rewrite of the entry in another language is where features get lost. So nothing about the entry is rewritten:

- **The markup is the same.** The native view draws the HTML `EntryHtml` already makes (`listBody`, `page`), parsed into a small DOM (`entry/Dom.kt`).
- **The stylesheet is the same.** `EntryHtml.colours` + `BASE_CSS` + each dictionary's scoped `styles.css`, parsed and cascaded by `entry/Css.kt`. Nothing is translated into Kotlin styles by hand.
- **The script is the same, in Kotlin.** `STATE_SCRIPT`'s functions set attributes on the page; `EntryNativeView.applyState` sets the same attributes on the DOM, and the same CSS rules then decide what shows. Its `onclick`s (`lfgToggle`, `lfgPick`, `event.stopPropagation()`) are done in `EntryNativeView.click`, bubbling from the element tapped as a browser does.
- **The links are the same.** A tap finds the element hit, walks up to its link or `onclick` as the browser would, and goes through the same dispatch as `shouldOverrideUrlLoading`.

So a change to `EntryHtml` (a new button, a new class, a rule) shows in both views at once.

## What the WebView entry does (the checklist)

Each line is checked by a test (`NativeEntryEngineTest`) or by the side-by-side pictures (`tools/entry_bench.sh … shots`).

Markup and look (`EntryHtml.body`, `BASE_CSS`):

1. Headword with furigana as `<ruby>`, kana shared at either end left bare.
2. In a list, each kanji of the headword is a link (`KANJI_URL`) with a dotted underline; pressed, it is tinted.
3. Pitch graph (SVG polyline and dots, the last hollow), coloured by kind.
4. Buttons: audio (when the word has audio), note (when word notes are on), card (four states, four icons, dashed while adding, green in Anki, grey waiting), the second card button only while in Anki.
5. Pressed buttons and links are tinted (`:active`).
6. Pitch tags and frequency chips (two-coloured, rounded, clipped), wrapping.
7. Inflection path, dimmed.
8. A card per dictionary: border, radius, shadow, see-through over a game (`glass`).
9. Dictionary name as a pill; in a list a fold row with a chevron that turns.
10. Senses numbered; a lone sense has no number; tags as grey pills before the meaning.
11. Plain glossaries: one as text, several as a list; line breaks kept (`pre-line`).
12. Structured content: every Yomitan tag (`span div ol ul li table tr td th thead tbody tfoot details summary ruby rt rp a img br`), `data-sc-*` attributes, inline styles from Yomitan's list, `lang`, `title`, colspan and rowspan, `details` open or closed.
13. Each dictionary's own stylesheet, scoped to its block: nesting (`&`), `@media`, `var()` with fallbacks, `calc()`, `color-mix()`, `radial-gradient()`, `::before`/`::after` with `content`, list markers as strings, `:first-child` and the like, attribute selectors of every kind.
14. Jitendex's glossary as one line with `; ` between meanings (`ul[data-sc-content="glossary"]`).
15. Pictures from the dictionary's own files, sized in px or em, no wider than the card.
16. Links to another word underlined in the accent colour; links elsewhere plain and dead.
17. The "back" button above a kanji's or linked word's entries.
18. Entries apart by a rule; the controller's entry has its headword in the accent colour.
19. Language of the headword (`lang`) picks the font: Japanese, Chinese or Korean shapes; right-to-left text.
20. The popup's text is 112% (`textZoom`).
21. A message in place of entries (`lfg-message`).
22. Light and dark palettes, every colour scheme.

Behaviour (`STATE_SCRIPT`, `EntryWebView`):

23. `lfgState`: card buttons' state and name, the current entry marked, scrolled to it when the controller moves.
24. `lfgFold`/`lfgToggle`: a tap on a dictionary's name folds it in every entry and tells `FoldedDictionaries`.
25. `lfgPick`/`lfgPicked`: a tap on a meaning picks it (`EntryLink.SENSE`); picked ones outlined. A tap on a link inside a meaning does not also pick it.
26. `lfgPad`: the controller's buttons written on the entry's own, only on the controller's entry.
27. `lfgShow`: a new lookup's entries swapped in and the list back at the top.
28. Links: card, update, note, kanji, back, audio by index, find by entry and place; the one-entry page plays its word's audio itself.
29. Scrolling: by touch with fling, by the stick (`scrollBy`), a page at a time (`EntryScroller.page`), back to the top (`toTop`).
30. Not focusable; no scroll bar; nothing ever navigated to; no network.
31. Hidden until drawn after a new lookup (the veil): not needed natively, the entries are drawn in the frame they arrive in.
32. `prewarm`: natively, the stylesheets are parsed ahead.
33. `Perf` steps: `entry.html`, `entry.load`, `entry.swap`; the native view adds `entry.native.*`.
34. A long press selects text to copy (a word, widened by dragging), as a WebView's does.
35. TalkBack reads the page's text and its buttons by their names (`aria-label`), and a double tap presses them.
36. Pictures that move (GIF, animated WebP) move; SVG pictures are drawn.
37. Overscroll at either end, as Android's own lists show it.

## Measured

See "Benchmark" in the PR and `tools/entry_bench.sh`, which runs `EntryBenchActivity` (debug builds) on a device.
