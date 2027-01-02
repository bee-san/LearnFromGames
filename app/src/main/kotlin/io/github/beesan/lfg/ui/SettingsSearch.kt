// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.Normalizer
import java.util.Locale

/**
 * One thing Settings' search can find: a setting by the [name] its page shows,
 * a line of [detail], the [page] it is on with that page's title, and [words]
 * someone might type for it that the rest does not say. A page itself is a hit
 * too, its [name] and [pageName] the same.
 */
data class SettingHit(val name: String, val detail: String, val page: Page, val pageName: String, val words: String = "")

/**
 * Every setting, for Settings' search. Kept by hand: a setting added to a page,
 * renamed or moved is added, renamed or moved here too. No Android in it, so
 * tests can run it.
 */
object SettingsIndex {
    /** A page of Settings, then what is on it. */
    private fun page(page: Page, title: String, detail: String, words: String = "", settings: Section.() -> Unit = {}): List<SettingHit> =
        listOf(SettingHit(title, detail, page, title, words)) + Section(page, title).apply(settings).hits

    private class Section(val page: Page, val title: String) {
        val hits = mutableListOf<SettingHit>()

        fun setting(name: String, detail: String, words: String = "") {
            hits += SettingHit(name, detail, page, title, words)
        }
    }

    /**
     * In the order of the Settings list, and of each page. Only pages that open
     * with nothing chosen first: what is on a page inside one of them (a game's
     * boxes, the wheel's tiles, the sources) points at the page it is reached from.
     */
    val ALL: List<SettingHit> = listOf(
        page(Page.LANGUAGE, "Language", "The language you're learning", "japanese chinese korean spanish french german study learn"),
        page(Page.PROFILES, "Profiles", "A language and settings of its own for each", "second language two languages switch change user account person share") {
            setting("New profile", "Another language, starting with your current settings", "add create make")
            setting("Quick Settings tile", "A tile for each profile, to switch to it from anywhere", "quick tile add to quick settings shade notification quick switch")
            setting("Rename", "Call a profile what you like", "name")
        },
        page(Page.APPEARANCE, "Appearance", "Colours, light or dark, how entries look, and sounds", "look style display") {
            setting("Theme", "Light, dark, or match system", "dark mode night black white")
            setting("Colours", "Pink, Miku, Bunko and nine more", "colors color colour scheme palette accent mono amber teal purple phantom sheikah island solarized kon")
            setting("Dictionary entries", "How a word's entry looks over the game", "popup look style theme font text size bigger large compact dense plain book serif black cards")
            setting("Button sounds", "Buttons click when you press them", "click audio mute sfx")
            setting("Wheel and lookup sounds", "A tick as you move, a thock when you pick", "audio sfx mute tick click radial ring menu")
            setting("Sound volume", "How loud LFG's own sounds are", "audio loud quiet level sfx")
        },
        page(Page.BACKUP, "Backup", "Back up, restore, and back up on a schedule", "save copy move new device") {
            setting("Back up now", "Lines, stats, recaps, waiting cards and settings, in one file", "backup save export")
            setting("Restore", "Replaces what's here with a backup", "import load")
            setting("Export lines", "A spreadsheet of every line: time, game, text and characters", "csv export excel sheet")
            setting("Lines file for GSM", "Keeps every line in a file GameSentenceMiner can import", "gamesentenceminer exstatic csv")
            setting("How often", "Automatic backup: off, daily or weekly", "auto schedule every day week")
            setting("Folder", "Where automatic backups go", "auto directory location cloud sync drive")
            setting("Keep", "Older automatic backups are deleted", "auto how many delete old last")
            setting("Screenshots", "Backups with or without screenshots of lines", "pictures images screenshots size include")
        },
        page(Page.MICHI, "Michi", "Send your reading to Michi, a study tracker you run yourself", "tracker statistics stats sync upload export tidepool toggl server") {
            setting("Send reading to Michi", "Times, characters, cards and game titles", "tracker automatic auto sync upload share privacy")
            setting("Send the text of lines", "What you read on screen goes to your Michi, which counts the words in it", "michi words vocabulary count new upload share privacy")
            setting("Address", "Where Michi opens in a browser", "url link server host https tailscale")
            setting("Test connection", "Asks Michi what it has from this app", "michi check try")
            setting("Send now", "Sends what is new, without waiting", "michi sync upload")
            setting("Send everything again", "For a Michi that lost its data", "michi sync upload resend repair")
        },
        page(Page.TRANSLATION, "Translation", "Translate and explain lines with OpenRouter or another service", "ai llm translate") {
            setting("Translate", "When asked, or every line as it's read", "ai automatic auto explain")
            setting("Service", "OpenRouter, or another service like OpenAI, Groq or one on your PC", "ai llm openai deepseek groq ollama lm studio local server api")
            setting("OpenRouter key", "Kept on this device, and never in a backup", "api key ai openrouter token password")
            setting("Address", "Another service's address, as its guide gives it", "ai llm url host server endpoint local ollama")
            setting("Key", "Another service's key, if it needs one", "api key ai token password openai groq")
            setting("Ask", "Questions about a game go to the service; OpenRouter searches the web for them", "ai question chat web search")
            setting("Model", "Translates and explains lines, writes recaps and answers questions", "ai llm gpt claude gemini llama")
            setting("Into", "The language translations, explanations, recaps and answers are in", "english target")
            setting("Lines before", "Sent with the line, so the answer knows who's speaking", "context history ai")
            setting("List models", "Asks another service which models it has", "ai list pick choose models ollama llama")
            setting("Test key", "Checks that your OpenRouter key works", "api ai check try test the key")
            setting("Test", "Checks that the service answers", "api ai check try test the address service")
        },
        page(Page.DICTIONARIES, "Dictionaries", "Add, order and remove dictionaries", "dictionary yomitan yomichan jmdict jitendex") {
            setting("Add dictionary…", "Add a dictionary from a file on this device", "import install zip")
            setting("Starter set", "Hachidori's five: meanings, names, kanji, frequencies and grammar", "download default first")
            setting("Move up, Move down", "Entries show in the dictionaries' order", "sort priority first")
            setting("Remove", "Takes a dictionary off this device", "delete uninstall")
            setting("On cards", "Monolingual, bilingual, names or not on cards", "kind monolingual bilingual names jmnedict exclude main definition glossary")
            setting("Kanji", "The dictionary a tapped kanji is looked up in", "character hanzi")
            setting("Sources", "Who made each dictionary, and where it comes from", "show sources credits attribution licence license about")
            setting("Updates", "A dictionary's next release replaces it, and keeps its place", "automatic auto update check now new version")
            setting("Word audio", "Words said by people, from the Local Audio Server add-on for Anki", "pronunciation sound voice android.db yomichan")
        },
        page(Page.ANKI, "Anki", "The note type and deck cards go to, and known words", "flashcards ankidroid srs mining") {
            setting("AnkiDroid", "Connect LFG to AnkiDroid, where cards go", "connect install permission flashcards")
            setting("Note type", "Pick any AnkiDroid note type for your cards", "model template fields custom kiku lapis senren basic sentence translation")
            setting("Deck", "Pick which AnkiDroid deck cards go to", "flashcards deck custom")
            setting("Field mapping", "Choose which field each part of a card goes into", "map fields custom expression sentence picture audio glossary")
            setting("One dictionary in a field", "A field that holds one dictionary's entry alone", "single glossary dictionary field main definition")
            setting("Find automatically", "Looks for a Kiku, Lapis or Senren note type and its deck", "find again detect search refresh")
            setting("Highlight known words", "Marks words in the game's text by their Anki card or your list", "known words highlight mark colour color overlay")
            setting("Check all AnkiDroid decks", "Known words checks any deck or note type", "look in all of anki known words mature learning colour every all decks note types")
            setting("Your known words", "Words you know, pasted in, show as known with or without AnkiDroid", "known words list paste import vocabulary mature")
        },
        page(Page.CONTROLS, "Controls", "The lookup shortcut, whole words or characters, and where the entry shows", "controller gamepad pad buttons") {
            setting("Lookup shortcut", "One button starts and stops lookup", "hotkey button l3 r3 select start bind")
            setting("Or two buttons together", "A pair of buttons for lookup, which the game still receives", "hotkey shortcut combo l1 r1 l2 r2 l3 r3 select start")
            setting("Custom shortcut", "Bind any other controller button or pair", "hotkey button paddle m1 m2 bind press custom")
            setting("Stick and D-pad", "Which goes word by word, and which a character at a time", "dpad joystick analog cursor move")
            setting("Tap a word", "When a tap on a game's text looks the word up", "touch touchscreen finger")
            setting("Add card button", "Which face button adds the card; the other one closes", "a b swap confirm cancel nintendo xbox")
            setting("Selection", "A lookup marks the whole word, or one character", "highlight cursor")
            setting("Japanese characters only", "The cursor and a tap land only on kana and kanji", "skip digits numbers latin letters english")
            setting("Lines on the other screen", "On a two-screen handheld, the other screen lists the game's lines", "dual second display two screens")
            setting("LFG on the second screen", "On a two-screen handheld, LFG's own pages open on the second screen", "dual display two screens")
            setting("Use one screen for every game", "Games keep both screens · LFG's entry shows over the game", "single screen dual second display two screens ds 3ds emulator")
            setting("Dictionary entry", "A popup beside the word over the game, or on the other screen", "definition where place dual two screens")
            setting("Popup transparency", "How much of the game shows through the popup", "see-through transparent opacity")
        },
        page(Page.WHEEL, "Wheel", "Its slices, sub-wheels, and how it opens and points", "radial menu ring") {
            setting("Wheel scope", "Share one wheel, or customise per game", "wheel for each per game all shared")
            setting("Editing wheel", "The game whose wheel you're editing", "whose wheel choose game shared")
            setting("Edit wheel…", "Its slices, and the sub-wheels inside it", "tiles actions add remove change furigana known words")
            setting("Import and export", "Save a wheel to a file, or load one saved before", "copy wheel share save load")
            setting("Transfer to the desktop", "Your wheel and the settings both apps have", "copy share send pc windows export import transfer")
            setting("Reset wheel", "Restore the default wheel", "default restore undo")
            setting("Lookup shortcut", "Tap for lookup, hold for the wheel. Set in Controls.", "hotkey button open")
            setting("Hold for the wheel", "How long to hold the shortcut before the wheel opens", "delay time long press")
            setting("Open sub-wheels while holding", "Pointing at a sub-wheel slice opens it straight away", "open wheels while held inside nested")
            setting("D-pad", "Point directly at a slice, or step through the wheel", "dpad direction")
            setting("Stick reach", "How far to tilt the stick before it selects", "dead zone deadzone joystick analog sensitivity")
            setting("Vibrate on each slice", "Feel a tick for each slice pointed at", "vibration haptic rumble buzz tick")
            setting("Start on the last pick", "Each wheel opens pointing at the slice picked last", "remember")
            setting("Wheel after a pick", "Close, or stay open to pick another quick action", "keep open")
            setting("Slices", "Names and icons, or icons only", "labels text")
            setting("Wheel size", "Scales the whole wheel bigger or smaller", "scale big small")
            setting("Dim the game", "How dark the game is behind the wheel", "darken background")
        },
        page(Page.RECOGNITION, "Text recognition", "Reads the text on screen", "ocr reader") {
            setting("ScreenAI", "The text reader. Downloaded here.", "ocr download google")
            setting("Leave out menus and labels", "They stay tappable, but out of Lines, stats and recaps", "ocr interface hud filter hide")
            setting("Faster reading", "New lines come sooner, but it may slow the game down", "speed quick slow lag delay latency screen capture recording ocr")
            setting("Read unclear text twice", "Fewer mistakes, but some lines take a little longer", "ocr accuracy wrong misread vote vocr")
            setting("Leave out scenery", "Signs and shapes in the picture aren't read", "ocr background noise junk filter vocr")
            setting("Show furigana", "Readings over kanji in games", "furigana ruby reading kanji overlay")
        },
        page(Page.GAMES, "Games and apps", "Rename games, choose when apps are read", "game app list") {
            setting("Rename", "Give a game or an app another name", "title name rename game")
            setting("Read this app", "Automatic, on demand, always or never", "stop ignore off disable block")
            setting("Profile", "The profile LFG switches to when a game is played", "per game automatic switch language")
            setting("Use one screen for this game", "The game keeps both screens · LFG's entry shows over the game", "single screen dual second display two screens ds 3ds emulator")
            setting("Boxes", "Draw the dialogue box so only what's inside is read", "dialogue box draw region area text ocr always read continuous second subtitles")
            setting("Character names", "Link a game to its visual novel on VNDB", "vn cast search")
            setting("Route guide", "Follow a visual novel's route: the answer to pick, outlined at each menu, from VN-Guide", "walkthrough choices vn-guide ending save choice box")
        },
        page(Page.GAME_NAMES, "Game names", "Which game is open in an emulator: Cocoon, ES-DE, RetroArch, Eden, Peanuts Native and Steam", "emulator launcher front-end frontend") {
            setting("Cocoon", "The folder with Cocoon's files", "emulator launcher")
            setting("ES-DE", "The ES-DE folder; also names Peanuts Native games started there", "esde emulationstation emulator launcher peanuts native switch")
            setting("RetroArch", "The RetroArch folder, for games started from RetroArch itself", "emulator libretro")
            setting("Eden", "For Switch games started from Eden itself", "emulator yuzu")
            setting("Peanuts Native", "For Switch games in Peanuts Native, or started from ES-DE", "emulator native switch android data folder refuse denied")
            setting("Steam profile", "Your SteamID64, profile link, or custom profile name", "account droiddeck gamenative winlator pc")
            setting("Web API key", "From steamcommunity.com/dev/apikey. Kept on this device, and never in a backup.", "steam password droiddeck gamenative winlator")
            setting("Test Steam", "Checks what Steam says you're playing now", "ask steam test check try")
        },
        page(Page.CHARACTER_NAMES, "Character names", "A visual novel's cast from VNDB, for character lookups in that game", "vn people") {
            setting("Your games", "Choose the visual novel you're reading by hand", "vn manual link search choose pick add vndb")
            setting("Find visual novels automatically", "LFG asks you over the game", "automatic auto link ask by themselves")
            setting("Names with honorifics", "さん, くん and other endings look up as one word", "san kun chan sama suffix")
            setting("Show spoilers", "On cards, and the whole main cast to Ask", "hide traits descriptions ask characters")
        },
        page(Page.MEDIA, "Sound and pictures", "Sentence audio, spoken lines and animated pictures", "media image screenshot") {
            setting("Sentence audio", "The voice in the game's audio, added to the card", "record recording voice microphone")
            setting("This session", "Whether LFG is recording game audio, and a button to start", "record recording audio")
            setting("Spoken line", "Android's voice reads the line onto cards with no voice from the game", "tts text to speech audio")
            setting("Animated picture", "A short moving clip on the card, instead of a still", "gif video animation screenshot")
            setting("Trim black bars", "Crops card screenshots to the game, without the black bars", "crop letterbox borders screenshot")
        },
        page(Page.APPS, "Other apps", "Read browsers, chat and ebooks when you ask", "browser chat ebook book manga video subtitles") {
            setting("LFG button", "A small button over other apps. Tap it to read the screen.", "floating bubble overlay")
            setting("Keep lines from apps", "Saves lines read in other apps, like a game's", "privacy private history save chat mail")
            setting("Apps in reading time", "Lines kept from apps count towards reading time, goals and widgets", "stats count")
        },
        page(Page.PRACTICE, "Tutorial", "Practise a lookup, a card and the wheel without a game", "practice practise help how onboarding setup"),
        page(Page.STORAGE, "Storage", "What LFG keeps, and how long screenshots are kept", "space disk size memory full") {
            setting("Keep screenshots", "How long full screenshots saved with each line are kept", "keep screens pictures delete days week month always")
            setting("Clean up now", "Deletes screenshots older than that", "free space delete clear")
            setting("Only on Wi-Fi", "Wait for Wi-Fi for dictionaries, updates and offline translation", "wifi wi-fi metered mobile data cellular downloads")
        },
        page(Page.DIALOGUE, "Help improve LFG", "Save dialogue screenshots and share them to train a better reader", "contribute training samples ocr") {
            setting("Save dialogue screenshots", "Saves each new line of game dialogue with its screenshot", "save full dialogue samples training keep")
            setting("Send…", "Opens your email app with every saved screenshot in one zip", "email share")
            setting("Join the Discord", "Where to share a zip too big for email", "community chat")
            setting("Delete all", "Deletes every saved dialogue screenshot", "clear remove")
        },
        page(Page.HELP, "Help and diagnostics", "A report to send with a bug, or after a first run on a new device", "problem issue crash log debug support about") {
            setting("Get updates", "Downloads new versions of LFG automatically", "update upgrade new version release automatic download install")
            setting("Version", "Your installed version of LFG, and a check for newer ones", "update upgrade new version release check now install about")
            setting("Copy", "Copies the report to paste with what happened", "bug log clipboard")
            setting("Share…", "Sends the report with another app", "bug log send")
            setting("Reading speed", "Times how long LFG takes to read a line, in about 2 minutes", "test benchmark slow lag delay latency ocr performance")
            setting("Device check", "Tries LFG on this device, step by step, for a report", "test first run handheld new device controller screens battery heat sound report")
            setting("Shizuku", "Keeps reading on, and skips the screen recording question", "adb root sui permission accessibility restricted settings record")
        },
        page(Page.GOALS, "Reading goals", "How much to read, and how many cards to make, each day", "daily goal target streak") {
            setting("Time per day", "How long to read each day", "minutes hours daily goal")
            setting("Characters per day", "How many characters to read each day", "daily goal")
            setting("Cards per day", "How many cards to make each day", "daily goal anki mining")
            setting("Today widget", "The widget's layout: auto, small, wide or large", "home screen launcher size")
        },
    ).flatten()

    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")

    /** Without capitals or accents: "Thème" is "theme". */
    private fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)

    /** A hit as search reads it: its name, and everything about it, without capitals or accents. */
    private class Entry(val hit: SettingHit) {
        val name = fold(hit.name)
        val all = fold(listOf(hit.name, hit.detail, hit.pageName, hit.words).joinToString(" "))
    }

    // After [marks], which reading a hit needs.
    private val entries = ALL.map(::Entry)

    /**
     * The settings with every word of [query] somewhere in their name, detail,
     * page or extra words. First those whose name starts with the query, then
     * those whose name has it, then the rest, each in [ALL]'s order. Nothing
     * for a query of nothing.
     */
    fun search(query: String): List<SettingHit> {
        val words = fold(query).split(spaces).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        return entries.filter { entry -> words.all { it in entry.all } }
            .sortedBy { entry ->
                when {
                    entry.name.startsWith(whole) -> 0
                    whole in entry.name -> 1
                    else -> 2
                }
            }
            .map { it.hit }
    }
}

/** Where a setting is searched for: one line, with a button that empties it once something is typed. */
@Composable
fun SettingsSearchField(query: String, onQuery: (String) -> Unit, placeholder: String = "Search settings") {
    val shape = RoundedCornerShape(14.dp)
    val keyboard = LocalSoftwareKeyboardController.current
    val input = LocalInputModeManager.current
    val field = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(color = Lfg.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(Lfg.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier.weight(1f).focusRequester(field).padField(shape, singleLine = true).clip(shape).background(Lfg.Sunken).border(1.dp, Lfg.BorderStrong, shape)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text(placeholder, color = Lfg.Dim, fontSize = 16.sp)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            LfgButton(
                "✕",
                {
                    onQuery("")
                    // The button goes with the text, and the pad's focus with it: the pad is put on the field. Touch never left it.
                    if (input.inputMode == InputMode.Keyboard) runCatching { field.requestFocus() }
                },
                modifier = Modifier.semantics { contentDescription = "Clear" },
            )
        }
    }
}

/** What a search found, each a row that opens its page; or a line saying nothing was found. */
@Composable
fun SettingsSearchResults(hits: List<SettingHit>, onOpen: (Page) -> Unit) {
    if (hits.isEmpty()) {
        Hint("No setting matches")
        return
    }
    for (hit in hits) {
        Card(hit.name, if (hit.name == hit.pageName) "Page · ${hit.detail}" else "${hit.pageName} · ${hit.detail}", onClick = { onOpen(hit.page) })
    }
}
