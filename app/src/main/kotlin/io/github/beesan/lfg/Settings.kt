// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.content.Context
import android.content.SharedPreferences
import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.ReadingGoals
import io.github.beesan.lfg.core.SharedSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The few choices the app has. Every one has a default, so none is ever asked for. */
data class Prefs(
    /**
     * One of the SHORTCUT_ values: a pair of buttons pressed together, or one button alone. Or the
     * buttons pressed at set-up, as [io.github.beesan.lfg.core.Shortcut] saves them.
     */
    val shortcut: String = SHORTCUT_L3_R3,
    /** Swap which face button adds a card and which closes, for pads printed the other way round. */
    val swapConfirm: Boolean = false,
    /**
     * The left stick steps by word and the D-pad by character, not the other way
     * round: for a handheld whose stick is where the thumb rests, as the AYN Thor's is.
     */
    val stickWords: Boolean = false,
    /**
     * When a tap on a game's text looks the word up: [TAP_ALWAYS], [TAP_SHORTCUT], only between
     * two presses of the shortcut, or [TAP_AUTO], which is the second on a device with a controller.
     */
    val tapLookup: String = TAP_AUTO,
    /** Days a line's screen is kept, unless a card or a recap took it; 0 keeps every one. */
    val keepScreensDays: Int = 14,
    /** The first run's downloads wait for an unmetered network. */
    val wifiOnly: Boolean = false,
    /** Dictionaries that name where their next release is are brought up to date once a day. */
    val updateDictionaries: Boolean = true,
    /** LFG looks for a newer version of itself once a day and fetches it. Installing it always waits for a tap. */
    val updateApp: Boolean = true,
    /** The title of the dictionary a tapped kanji is looked up in; empty for Bee's Ultimate Kanji Dictionary. */
    val kanjiDictionary: String = "",
    /** On a two-screen handheld, the screen the game is not on shows the game's lines as they are read. */
    val secondScreenPanel: Boolean = true,
    /**
     * On a two-screen handheld, every game keeps both screens and LFG stays on the game's screen, as on a
     * phone: the entry shows over the game, and the other screen is left to the game. Shared by every
     * profile, because it is the device's screens it is about. A game with [io.github.beesan.lfg.data.Game.oneScreen]
     * is the same for that game alone.
     */
    val oneScreenEveryGame: Boolean = false,
    /** On a two-screen handheld, the app's own pages open on the second screen, wherever they were started from. */
    val appOnSecondScreen: Boolean = true,
    /**
     * Where a looked-up word's entry shows on a two-screen handheld: [ENTRY_OVER_GAME], a
     * popup beside the word, or [ENTRY_OTHER_SCREEN], on the lines' screen. One screen always has the popup.
     */
    val entryPlace: String = ENTRY_OVER_GAME,
    /** How much of the game shows through the popup over it, as a percentage: 0 is solid. */
    val popupSeeThrough: Int = 12,
    /** [SELECT_WORD] or [SELECT_CHARACTER]: what a lookup marks, and how far the D-pad's Right goes. Rubi for Vita's Selection mode. */
    val selection: String = SELECT_WORD,
    /** The cursor and a tap land only on kana and kanji. Off, on Latin letters and digits too; punctuation is always passed over. */
    val japaneseOnly: Boolean = false,
    /** Sentence audio from a rolling buffer of game sound. Needs screen recording consent each session. */
    val sentenceAudio: Boolean = true,
    /** Android's voice reads the line onto a card the game gave no voice. */
    val spokenLines: Boolean = true,
    /** An animated picture of the moments before the card was made, instead of a still. */
    val animatedPicture: Boolean = false,
    /** A card's picture loses the black bars an emulator puts round the game. */
    val trimBars: Boolean = true,
    /** Daily reading goals on the stats screen; 0 is none. */
    val goalMinutes: Int = 60,
    val goalChars: Int = 5_000,
    /** Cards a day, a ring on the Today widget; 0 is none. Not part of the reading goals' streak. */
    val goalCards: Int = 10,
    /**
     * The Today widget's layout: "auto" lets the launcher's size pick it; "small",
     * "wide" or "large" fix it, for launchers (Cocoon) that never pass the size on.
     */
    val widgetSize: String = "auto",
    /** One of [Palette.SCHEMES]. */
    val colours: String = Palette.PINK,
    /** [Palette.THEME_SYSTEM], [Palette.THEME_LIGHT] or [Palette.THEME_DARK]. */
    val theme: String = Palette.THEME_SYSTEM,
    /** How dictionary entries look: an [EntryLook]'s id, or [EntryLook.MATCH] for the one that goes with [colours]. */
    val entryLook: String = EntryLook.MATCH,
    /** [TRANSLATE_OFF], [TRANSLATE_ASK] or [TRANSLATE_EVERY]. */
    val translate: String = TRANSLATE_OFF,
    /** The OpenRouter key translations and recaps use. Kept apart from the rest, so a backup never carries it. */
    val openRouterKey: String = "",
    /** The service asked: [AI_OPENROUTER], or [AI_ANOTHER] at [aiAddress]. */
    val aiService: String = AI_OPENROUTER,
    /** Another service's address, as typed; [service] says what it reads as. */
    val aiAddress: String = "",
    /** Another service's model. It has no usual one. */
    val aiOtherModel: String = "",
    /** Another service's key. Kept apart like [openRouterKey], and sent only to [otherKeyHost]. */
    val otherKey: String = "",
    /** The host [otherKey] was saved for: a different host is never sent it, and is asked for it again. */
    val otherKeyHost: String = "",
    /**
     * The OpenRouter model that translates and writes recaps: DeepSeek's newest Flash, chosen 2026-11-29 for being among
     * the cheapest that reads pictures (Ask with the screen) and searches the web. Replaced gpt-oss-120b, which reads no pictures.
     */
    val model: String = DEFAULT_MODEL,
    /** The language translations and recaps are written in. */
    val translateInto: String = SharedSettings.DEFAULT_LANGUAGE,
    /** How many lines before a line are sent with it, so its translation knows who is speaking. */
    val translateContext: Int = 10,
    /** Whether Ask may send questions about a game, with its last lines, to OpenRouter, which searches the web for them. */
    val ask: Boolean = false,
    /** The folder automatic backups and the lines file go to: a document tree's link, or empty for none. */
    val backupFolder: String = "",
    /** [BACKUP_OFF], [BACKUP_DAILY] or [BACKUP_WEEKLY]. */
    val backupEvery: String = BACKUP_OFF,
    /** How many automatic backups are kept; 0 keeps all. */
    val backupKeep: Int = 7,
    /** Whether backups carry the pictures of lines. */
    val backupPictures: Boolean = true,
    /** Each automatic backup also writes lfg-lines.csv, every line in the CSV GameSentenceMiner's ExStatic import reads. */
    val gsmFile: Boolean = false,
    /** When the last automatic backup was made, in milliseconds since 1970, and its size in bytes; 0 for none yet. */
    val backupLast: Long = 0,
    val backupLastSize: Long = 0,
    /** Folders the game inside an emulator is named from (Settings › Game names): document trees' links, or empty. */
    val cocoonFolder: String = "",
    val esdeFolder: String = "",
    val retroArchFolder: String = "",
    val edenFolder: String = "",
    val peanutsFolder: String = "",
    /** The Steam profile asked what is being played: a SteamID64, a profile link or a custom name. */
    val steamAccount: String = "",
    /** The Steam Web API key. Kept apart from the rest, like the OpenRouter key. */
    val steamKey: String = "",
    /**
     * Keep the lines read from ordinary apps, as a game's are. Off: chats and
     * mail can be private, so a lookup there leaves nothing behind but the
     * line a card is made from.
     */
    val keepAppLines: Boolean = false,
    /** A small LFG button over ordinary apps: a tap reads the screen, a long press reads a region. */
    val readButton: Boolean = false,
    /** Kept lines from apps count towards reading time and the goals, beside games. */
    val appsInReadingTime: Boolean = true,
    /**
     * Menu labels, a HUD's words and name plates are told apart from lines
     * ([io.github.beesan.lfg.core.InterfaceText]) and left out of the lines
     * list, the stats and the lines file. Turned off, every line is back.
     */
    val interfaceApart: Boolean = true,
    /** Rows of a game's text its two readers do not agree on are read again, and what two readings say is kept ([io.github.beesan.lfg.ocr.Vote]). */
    val readTwice: Boolean = false,
    /**
     * The game's pictures come from screen capture while it runs, not from Android's screenshots, which are held to one
     * every 333 ms ([io.github.beesan.lfg.capture.ScreenPictures]). Off until it is known what it costs a handheld's games.
     */
    val fasterReading: Boolean = false,
    /** Text only one of the two readers sees, mostly signs and shapes in a game's pictures, is not read at all. */
    val leaveScenery: Boolean = false,
    /** A game is linked to its visual novel on VNDB by itself when the match is certain, for its character names. */
    val namesAuto: Boolean = true,
    /** Character names also match with each honorific after them (七瀬さん). */
    val namesHonorifics: Boolean = true,
    /** Character cards keep what VNDB marks as spoilers. */
    val namesSpoilers: Boolean = false,
    /**
     * Keep the whole screen of every new line of game dialogue for good, with
     * what was read from it, for the player to send to train a better reader.
     * Asked once at set-up ([keepDialogueAsked]); nothing is sent by itself.
     */
    val keepDialogue: Boolean = false,
    val keepDialogueAsked: Boolean = false,
    /**
     * The tag of the language being learnt ([io.github.beesan.lfg.core.Language]), asked at set-up;
     * empty until it is answered.
     */
    val language: String = "",
    /** Readings are drawn over the kanji of a game's text: Furigana on the wheel. */
    val furigana: Boolean = false,
    /** Words of a game's text are marked by their Anki card: Known words on the wheel. */
    val knownWords: Boolean = false,
    /**
     * Known words look in every note in Anki, of any deck or note type, for the word in a field
     * of its own ([io.github.beesan.lfg.anki.AnkiWords]); off, only in the first field of the note type cards go to.
     */
    val knownAllAnki: Boolean = false,
    /** A game can have a wheel of its own ([Wheels]); the others use the shared one. */
    val wheelPerGame: Boolean = false,
    /** How long the shortcut is held before the wheel opens, in milliseconds. */
    val wheelHoldMs: Int = 350,
    /** With the shortcut still held, pointing at a slice that opens a wheel opens it at once, so letting go picks inside it. */
    val wheelOpenHeld: Boolean = true,
    /** [WHEEL_POINT]: each way of the D-pad is a slice, up to 8. [WHEEL_STEP]: left and right go round a wheel of any size. */
    val wheelDpad: String = WHEEL_POINT,
    /** How far a stick is pushed before it points at a slice, as a percentage of all the way. */
    val wheelReach: Int = 75,
    /** A tick is felt for each slice pointed at. */
    val wheelTick: Boolean = true,
    /** Each wheel opens pointing at the slice picked in it last. */
    val wheelStartLast: Boolean = false,
    /** The wheel stays open after a pick that opens nothing over the game: Keep or Copy several times. */
    val wheelStay: Boolean = false,
    /** Slices show their icons without their names. */
    val wheelIconsOnly: Boolean = false,
    /** The whole wheel scaled, as a percentage. */
    val wheelSize: Int = 100,
    /** How dark the game is behind the wheel, as a percentage. */
    val wheelDim: Int = 60,
    /** The app's buttons click as they are pressed and let go. */
    val buttonSounds: Boolean = true,
    /** Over a game the wheel ticks from slice to slice and thocks at a pick and lookup ticks from word to word. */
    val gameSounds: Boolean = true,
    /** How loud the app's own sounds are, as a percentage: one of [SOUND_VOLUME_STEPS]. */
    val soundVolume: Int = 100,
    /** Set-up has been gone through to its end; until then the app opens on it, at [setupStep] (a [io.github.beesan.lfg.core.SetupStep]'s name). */
    val setupDone: Boolean = false,
    val setupStep: String = "",
    /** Said at set-up: a controller is used, so the tutorial is the controller's and not the finger's. */
    val usesController: Boolean = false,
) {
    val goals: ReadingGoals get() = ReadingGoals(goalMinutes, goalChars)

    /** The settings both apps share, as a transfer file carries them. Keys and anything one app alone has stay here. */
    fun transferSettings(): SharedSettings = SharedSettings(
        colours = colours, theme = theme, model = model, language = translateInto,
        wheelSize = wheelSize, buttonSounds = buttonSounds, wheelSounds = gameSounds, soundVolume = soundVolume,
    )

    /** These settings with the shared ones a transfer file names; everything else stays as it is. */
    fun withTransferSettings(shared: SharedSettings): Prefs = copy(
        colours = shared.colours, theme = shared.theme, model = shared.model, translateInto = shared.language,
        wheelSize = shared.wheelSize, buttonSounds = shared.buttonSounds, gameSounds = shared.wheelSounds, soundVolume = shared.soundVolume,
    )

    /** Where questions go: OpenRouter, or the other service at [aiAddress]. */
    val service: io.github.beesan.lfg.ask.AiAddress
        get() = if (aiService == AI_OPENROUTER) io.github.beesan.lfg.ask.AiAddress.OpenRouter else io.github.beesan.lfg.ask.AiAddress.read(aiAddress)

    /** The service in use, as its messages name it: "OpenRouter", or another service's host. */
    val aiName: String get() = service.host.ifEmpty { "OpenRouter" }

    /** The model asked: OpenRouter's [model], else the other service's own. */
    val aiModel: String get() = if (aiService == AI_OPENROUTER) model else aiOtherModel.trim()

    /** The key for the service in use: another service's is sent only to the host it was saved for. */
    val aiKey: String
        get() = if (aiService == AI_OPENROUTER) openRouterKey.trim()
        else (service as? io.github.beesan.lfg.ask.AiAddress.Another)?.let { a -> if (otherKeyHost == a.host) otherKey.trim() else "" }.orEmpty()

    /** Translate and Explain are offered wherever a line shows: OpenRouter with a key, or another service with an address and a model. */
    val aiReady: Boolean
        get() = if (aiService == AI_OPENROUTER) openRouterKey.isNotBlank()
        else aiModel.isNotEmpty() && service is io.github.beesan.lfg.ask.AiAddress.Another

    /** Said when AI is not set up for the service in use. */
    val aiSetup: String
        get() = if (aiService == AI_OPENROUTER) "Add an OpenRouter key in Settings › Translation."
        else "Add the service's address and a model in Settings › Translation."

    /** Said where AI is not set up, naming the service in use: [what] is a clause like "Ask uses the model"; [tap] adds that tapping LFG sets it up. */
    fun aiNotReady(what: String, tap: Boolean = false): String = when {
        aiService == AI_OPENROUTER -> "$what in Settings › Translation, with your OpenRouter key." + if (tap) " Tap LFG to add one." else ""
        service.host.isEmpty() -> "$what in Settings › Translation." + if (tap) " Tap LFG to set it up." else ""
        else -> "$what in Settings › Translation, going to ${service.host}." + if (tap) " Tap LFG to set it up." else ""
    }

    /** Another service's address changed: a key saved for another host is forgotten, so it is asked for again. */
    fun withAddress(address: String): Prefs {
        val next = copy(aiAddress = address)
        val host = next.service.host
        return if (next.otherKey.isNotEmpty() && next.otherKeyHost != host) next.copy(otherKey = "", otherKeyHost = "") else next
    }

    /** Readings or strokes stand over the game's text, line after line. */
    val marksText: Boolean get() = furigana || knownWords

    /** [fasterReading], where it is of use: with [marksText] each picture is a screenshot, and screen capture's would only cost. */
    val readsCapture: Boolean get() = fasterReading && !marksText

    /**
     * Lines can be translated: by the model with a key, else on the device by Google Translate's offline models,
     * which have most languages but not all.
     */
    val translateReady: Boolean get() = aiReady || io.github.beesan.lfg.ask.OfflineLanguages.let { o ->
        val from = o.tag(learning)
        from != null && o.tag(translateInto).let { it != null && it != from }
    }

    /** The language being learnt; Japanese until the question is answered. */
    val learning: Language get() = Language.orJapanese(language)

    /**
     * These settings, a profile's, with what every profile shares taken from [from], the settings in use:
     * set-up, the keys, backups, the game folders, storage and downloads, LFG's own updates, the widget's size, and
     * whether menus are left out (turned off, it forgets the marks on every line, whichever profile read it).
     * A setting not named here is each profile's own.
     */
    fun withShared(from: Prefs): Prefs = copy(
        setupDone = from.setupDone, setupStep = from.setupStep,
        keepDialogue = from.keepDialogue, keepDialogueAsked = from.keepDialogueAsked,
        openRouterKey = from.openRouterKey, otherKey = from.otherKey, otherKeyHost = from.otherKeyHost, steamKey = from.steamKey, steamAccount = from.steamAccount,
        backupFolder = from.backupFolder, backupEvery = from.backupEvery, backupKeep = from.backupKeep,
        backupPictures = from.backupPictures, backupLast = from.backupLast, backupLastSize = from.backupLastSize, gsmFile = from.gsmFile,
        cocoonFolder = from.cocoonFolder, esdeFolder = from.esdeFolder, retroArchFolder = from.retroArchFolder, edenFolder = from.edenFolder, peanutsFolder = from.peanutsFolder,
        keepScreensDays = from.keepScreensDays, wifiOnly = from.wifiOnly, updateDictionaries = from.updateDictionaries, updateApp = from.updateApp,
        widgetSize = from.widgetSize, interfaceApart = from.interfaceApart, fasterReading = from.fasterReading,
        oneScreenEveryGame = from.oneScreenEveryGame,
    )

    val picking: io.github.beesan.lfg.core.Selection
        get() = io.github.beesan.lfg.core.Selection(selection != SELECT_CHARACTER, japaneseOnly && learning.japanese, learning.wordStart)

    companion object {
        const val SHORTCUT_L3_R3 = "l3r3"
        const val SHORTCUT_L1_R1 = "l1r1"

        /** The triggers: on pads that send them as buttons too, as the Thor's does. */
        const val SHORTCUT_L2_R2 = "l2r2"
        const val TAP_AUTO = io.github.beesan.lfg.core.TapGate.AUTO
        const val TAP_ALWAYS = io.github.beesan.lfg.core.TapGate.ALWAYS
        const val TAP_SHORTCUT = io.github.beesan.lfg.core.TapGate.SHORTCUT
        const val SHORTCUT_SELECT_START = "selectstart"

        /** One button alone, which the game then never receives. */
        const val SHORTCUT_L3 = "l3"
        const val SHORTCUT_R3 = "r3"
        const val SHORTCUT_SELECT = "select"
        const val SHORTCUT_START = "start"
        const val ENTRY_OVER_GAME = "game"
        const val ENTRY_OTHER_SCREEN = "other"
        const val SELECT_WORD = "word"
        const val SELECT_CHARACTER = "character"
        val SEE_THROUGH_STEPS = listOf(0, 6, 12, 20, 30, 40)
        const val DEFAULT_MODEL = SharedSettings.DEFAULT_MODEL
        const val OLD_DEFAULT_MODEL = "openai/gpt-oss-120b"
        const val AI_OPENROUTER = "openrouter"
        const val AI_ANOTHER = "another"
        const val TRANSLATE_OFF = "off"
        const val TRANSLATE_ASK = "ask"
        const val TRANSLATE_EVERY = "every"
        const val BACKUP_OFF = "off"
        const val BACKUP_DAILY = "daily"
        const val BACKUP_WEEKLY = "weekly"
        val CONTEXT_STEPS = listOf(0, 3, 5, 10, 15, 20)
        const val WHEEL_POINT = "point"
        const val WHEEL_STEP = "step"
        val WHEEL_HOLD_STEPS = listOf(250, 350, 500, 700)
        val WHEEL_REACH_STEPS = listOf(50, 75, 90)
        val WHEEL_SIZE_STEPS = SharedSettings.WHEEL_SIZES
        val WHEEL_DIM_STEPS = listOf(40, 60, 80)
        val SOUND_VOLUME_STEPS = SharedSettings.SOUND_VOLUMES
    }
}

class Settings(context: Context) {
    private val app = context.applicationContext
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The OpenRouter and Steam keys, and where Michi is ([io.github.beesan.lfg.michi.Michi]), in a file of their own so a backup of the settings never holds them. */
    private val secrets = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(read(store))
    val prefs: StateFlow<Prefs> = _prefs

    /** The settings [store] holds: the ones in use, or those of a profile not in use, which is the same names in a file of its own. The two keys come from their own file either way. */
    private fun read(store: SharedPreferences) = Prefs().let { d ->
        Prefs(
            shortcut = store.getString("shortcut", d.shortcut) ?: d.shortcut,
            swapConfirm = store.getBoolean("swapConfirm", d.swapConfirm),
            tapLookup = store.getString("tapLookup", d.tapLookup) ?: d.tapLookup,
            stickWords = store.getBoolean("stickWords", d.stickWords),
            keepScreensDays = store.getInt("keepScreensDays", d.keepScreensDays),
            wifiOnly = store.getBoolean("wifiOnly", d.wifiOnly),
            updateDictionaries = store.getBoolean("updateDictionaries", d.updateDictionaries),
            updateApp = store.getBoolean("updateApp", d.updateApp),
            kanjiDictionary = store.getString("kanjiDictionary", d.kanjiDictionary) ?: d.kanjiDictionary,
            secondScreenPanel = store.getBoolean("secondScreenPanel", d.secondScreenPanel),
            oneScreenEveryGame = store.getBoolean("oneScreenEveryGame", d.oneScreenEveryGame),
            appOnSecondScreen = store.getBoolean("appOnSecondScreen", d.appOnSecondScreen),
            entryPlace = store.getString("entryPlace", d.entryPlace) ?: d.entryPlace,
            popupSeeThrough = store.getInt("popupSeeThrough", d.popupSeeThrough),
            selection = store.getString("selection", d.selection) ?: d.selection,
            japaneseOnly = store.getBoolean("japaneseOnly", d.japaneseOnly),
            sentenceAudio = store.getBoolean("sentenceAudio", d.sentenceAudio),
            spokenLines = store.getBoolean("spokenLines", d.spokenLines),
            animatedPicture = store.getBoolean("animatedPicture", d.animatedPicture),
            trimBars = store.getBoolean("trimBars", d.trimBars),
            goalMinutes = store.getInt("goalMinutes", d.goalMinutes),
            goalChars = store.getInt("goalChars", d.goalChars),
            goalCards = store.getInt("goalCards", d.goalCards),
            widgetSize = store.getString("widgetSize", d.widgetSize) ?: d.widgetSize,
            colours = store.getString("colours", d.colours) ?: d.colours,
            theme = store.getString("theme", d.theme) ?: d.theme,
            entryLook = store.getString("entryLook", d.entryLook) ?: d.entryLook,
            translate = store.getString("translate", d.translate) ?: d.translate,
            openRouterKey = secrets.getString("openRouterKey", d.openRouterKey) ?: d.openRouterKey,
            aiService = store.getString("aiService", d.aiService) ?: d.aiService,
            aiAddress = store.getString("aiAddress", d.aiAddress) ?: d.aiAddress,
            aiOtherModel = store.getString("aiOtherModel", d.aiOtherModel) ?: d.aiOtherModel,
            otherKey = secrets.getString("otherKey", d.otherKey) ?: d.otherKey,
            otherKeyHost = secrets.getString("otherKeyHost", d.otherKeyHost) ?: d.otherKeyHost,
            // The old default is the new one: it was kept for everyone who changed any setting, not chosen.
            model = (store.getString("model", d.model) ?: d.model).let { if (it == Prefs.OLD_DEFAULT_MODEL) Prefs.DEFAULT_MODEL else it },
            translateInto = store.getString("translateInto", d.translateInto) ?: d.translateInto,
            translateContext = store.getInt("translateContext", d.translateContext),
            ask = store.getBoolean("ask", d.ask),
            backupFolder = store.getString("backupFolder", d.backupFolder) ?: d.backupFolder,
            backupEvery = store.getString("backupEvery", d.backupEvery) ?: d.backupEvery,
            backupKeep = store.getInt("backupKeep", d.backupKeep),
            backupPictures = store.getBoolean("backupPictures", d.backupPictures),
            gsmFile = store.getBoolean("gsmFile", d.gsmFile),
            backupLast = store.getLong("backupLast", d.backupLast),
            backupLastSize = store.getLong("backupLastSize", d.backupLastSize),
            cocoonFolder = store.getString("cocoonFolder", d.cocoonFolder) ?: d.cocoonFolder,
            esdeFolder = store.getString("esdeFolder", d.esdeFolder) ?: d.esdeFolder,
            retroArchFolder = store.getString("retroArchFolder", d.retroArchFolder) ?: d.retroArchFolder,
            edenFolder = store.getString("edenFolder", d.edenFolder) ?: d.edenFolder,
            peanutsFolder = store.getString("peanutsFolder", d.peanutsFolder) ?: d.peanutsFolder,
            steamAccount = store.getString("steamAccount", d.steamAccount) ?: d.steamAccount,
            steamKey = secrets.getString("steamKey", d.steamKey) ?: d.steamKey,
            keepAppLines = store.getBoolean("keepAppLines", d.keepAppLines),
            readButton = store.getBoolean("readButton", d.readButton),
            appsInReadingTime = store.getBoolean("appsInReadingTime", d.appsInReadingTime),
            interfaceApart = store.getBoolean("interfaceApart", d.interfaceApart),
            readTwice = store.getBoolean("readTwice", d.readTwice),
            fasterReading = store.getBoolean("fasterReading", d.fasterReading),
            leaveScenery = store.getBoolean("leaveScenery", d.leaveScenery),
            namesAuto = store.getBoolean("namesAuto", d.namesAuto),
            namesHonorifics = store.getBoolean("namesHonorifics", d.namesHonorifics),
            namesSpoilers = store.getBoolean("namesSpoilers", d.namesSpoilers),
            keepDialogue = store.getBoolean("keepDialogue", d.keepDialogue),
            keepDialogueAsked = store.getBoolean("keepDialogueAsked", d.keepDialogueAsked),
            // Set up before the question existed, when there was only Japanese: not asked again.
            language = store.getString("language", null) ?: if (store.getBoolean("keepDialogueAsked", false)) Language.JAPANESE.tag else d.language,
            furigana = store.getBoolean("furigana", d.furigana),
            knownWords = store.getBoolean("knownWords", d.knownWords),
            knownAllAnki = store.getBoolean("knownAllAnki", d.knownAllAnki),
            wheelPerGame = store.getBoolean("wheelPerGame", d.wheelPerGame),
            wheelHoldMs = store.getInt("wheelHoldMs", d.wheelHoldMs),
            wheelOpenHeld = store.getBoolean("wheelOpenHeld", d.wheelOpenHeld),
            wheelDpad = store.getString("wheelDpad", d.wheelDpad) ?: d.wheelDpad,
            wheelReach = store.getInt("wheelReach", d.wheelReach),
            wheelTick = store.getBoolean("wheelTick", d.wheelTick),
            wheelStartLast = store.getBoolean("wheelStartLast", d.wheelStartLast),
            wheelStay = store.getBoolean("wheelStay", d.wheelStay),
            wheelIconsOnly = store.getBoolean("wheelIconsOnly", d.wheelIconsOnly),
            wheelSize = store.getInt("wheelSize", d.wheelSize),
            wheelDim = store.getInt("wheelDim", d.wheelDim),
            buttonSounds = store.getBoolean("buttonSounds", d.buttonSounds),
            gameSounds = store.getBoolean("gameSounds", d.gameSounds),
            soundVolume = store.getInt("soundVolume", d.soundVolume),
            // Set up before set-up had steps: not gone through again.
            setupDone = store.getBoolean("setupDone", store.getBoolean("keepDialogueAsked", false)),
            setupStep = store.getString("setupStep", d.setupStep) ?: d.setupStep,
            usesController = store.getBoolean("usesController", d.usesController),
        )
    }

    fun update(change: (Prefs) -> Prefs) {
        val next = change(_prefs.value)
        write(store.edit(), next).apply()
        secrets.edit().putString("openRouterKey", next.openRouterKey).putString("otherKey", next.otherKey).putString("otherKeyHost", next.otherKeyHost).putString("steamKey", next.steamKey).apply()
        _prefs.value = next
    }

    /** The settings a profile not in use was left with ([io.github.beesan.lfg.Profiles]), from its own [file]; null when it holds none. */
    fun saved(file: String): Prefs? = app.getSharedPreferences(file, Context.MODE_PRIVATE).takeIf { it.all.isNotEmpty() }?.let(::read)

    /** [prefs] kept in [file] for a profile no longer in use. Written before it returns: the settings in use change straight after. */
    fun save(file: String, prefs: Prefs) {
        write(app.getSharedPreferences(file, Context.MODE_PRIVATE).edit(), prefs).commit()
    }

    private fun write(to: SharedPreferences.Editor, next: Prefs): SharedPreferences.Editor =
        to.putString("shortcut", next.shortcut)
            .putBoolean("swapConfirm", next.swapConfirm)
            .putString("tapLookup", next.tapLookup)
            .putBoolean("stickWords", next.stickWords)
            .putInt("keepScreensDays", next.keepScreensDays)
            .putBoolean("wifiOnly", next.wifiOnly)
            .putBoolean("updateDictionaries", next.updateDictionaries)
            .putBoolean("updateApp", next.updateApp)
            .putString("kanjiDictionary", next.kanjiDictionary)
            .putBoolean("secondScreenPanel", next.secondScreenPanel)
            .putBoolean("oneScreenEveryGame", next.oneScreenEveryGame)
            .putBoolean("appOnSecondScreen", next.appOnSecondScreen)
            .putString("entryPlace", next.entryPlace)
            .putInt("popupSeeThrough", next.popupSeeThrough)
            .putString("selection", next.selection)
            .putBoolean("japaneseOnly", next.japaneseOnly)
            .putBoolean("sentenceAudio", next.sentenceAudio)
            .putBoolean("spokenLines", next.spokenLines)
            .putBoolean("animatedPicture", next.animatedPicture)
            .putBoolean("trimBars", next.trimBars)
            .putInt("goalMinutes", next.goalMinutes)
            .putInt("goalChars", next.goalChars)
            .putInt("goalCards", next.goalCards)
            .putString("widgetSize", next.widgetSize)
            .putString("colours", next.colours)
            .putString("theme", next.theme)
            .putString("entryLook", next.entryLook)
            .putString("translate", next.translate)
            .putString("aiService", next.aiService)
            .putString("aiAddress", next.aiAddress)
            .putString("aiOtherModel", next.aiOtherModel)
            .putString("model", next.model)
            .putString("translateInto", next.translateInto)
            .putInt("translateContext", next.translateContext)
            .putBoolean("ask", next.ask)
            .putString("backupFolder", next.backupFolder)
            .putString("backupEvery", next.backupEvery)
            .putInt("backupKeep", next.backupKeep)
            .putBoolean("backupPictures", next.backupPictures)
            .putBoolean("gsmFile", next.gsmFile)
            .putLong("backupLast", next.backupLast)
            .putLong("backupLastSize", next.backupLastSize)
            .putString("cocoonFolder", next.cocoonFolder)
            .putString("esdeFolder", next.esdeFolder)
            .putString("retroArchFolder", next.retroArchFolder)
            .putString("edenFolder", next.edenFolder)
            .putString("peanutsFolder", next.peanutsFolder)
            .putString("steamAccount", next.steamAccount)
            .putBoolean("keepAppLines", next.keepAppLines)
            .putBoolean("readButton", next.readButton)
            .putBoolean("appsInReadingTime", next.appsInReadingTime)
            .putBoolean("interfaceApart", next.interfaceApart)
            .putBoolean("readTwice", next.readTwice)
            .putBoolean("fasterReading", next.fasterReading)
            .putBoolean("leaveScenery", next.leaveScenery)
            .putBoolean("namesAuto", next.namesAuto)
            .putBoolean("namesHonorifics", next.namesHonorifics)
            .putBoolean("namesSpoilers", next.namesSpoilers)
            .putBoolean("keepDialogue", next.keepDialogue)
            .putBoolean("keepDialogueAsked", next.keepDialogueAsked)
            .putString("language", next.language)
            .putBoolean("furigana", next.furigana)
            .putBoolean("knownWords", next.knownWords)
            .putBoolean("knownAllAnki", next.knownAllAnki)
            .putBoolean("wheelPerGame", next.wheelPerGame)
            .putInt("wheelHoldMs", next.wheelHoldMs)
            .putBoolean("wheelOpenHeld", next.wheelOpenHeld)
            .putString("wheelDpad", next.wheelDpad)
            .putInt("wheelReach", next.wheelReach)
            .putBoolean("wheelTick", next.wheelTick)
            .putBoolean("wheelStartLast", next.wheelStartLast)
            .putBoolean("wheelStay", next.wheelStay)
            .putBoolean("wheelIconsOnly", next.wheelIconsOnly)
            .putInt("wheelSize", next.wheelSize)
            .putInt("wheelDim", next.wheelDim)
            .putBoolean("buttonSounds", next.buttonSounds)
            .putBoolean("gameSounds", next.gameSounds)
            .putInt("soundVolume", next.soundVolume)
            .putBoolean("setupDone", next.setupDone)
            .putString("setupStep", next.setupStep)
            .putBoolean("usesController", next.usesController)
}
