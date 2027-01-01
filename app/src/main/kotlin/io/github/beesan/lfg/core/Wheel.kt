// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** The headings the tiles are listed under where a wheel is edited. */
enum class WheelGroup(val label: String) {
    WHEELS("Wheels"), READ("Read"), AI("AI"), CARDS("Cards and sound"), LFG("LFG")
}

/**
 * What a slice of the wheel does: a tile. [id] names it in a saved wheel and
 * names its icon ([WheelIcons]); [about] is said in the wheel's middle, and
 * [more] where the tiles are listed to choose from.
 */
enum class WheelAction(val id: String, val label: String, val about: String, val group: WheelGroup, val more: String = about) {
    /** A slice that opens another wheel of the set ([WheelSlice.wheel]). Listed as "New wheel", which makes an empty one. */
    WHEEL("newwheel", "New wheel", "An empty wheel inside this one", WheelGroup.WHEELS, "An empty wheel inside this one. Name it, then fill it with slices like any other."),

    /** Only where tiles are listed: it adds a [WHEEL] slice that opens the AI wheel, made anew if it was removed. */
    AI("ai", "AI", "Translate, Explain, Recap and Ask", WheelGroup.WHEELS, "A ready-made wheel of Translate, Explain, Recap and Ask. You can customise it like any wheel."),
    BOXES("boxes", "Boxes", "This game's boxes", WheelGroup.WHEELS, "A wheel filled automatically with this game's boxes, plus New box."),

    READ_ONCE("readonce", "Read once", "Draw a box to read it once", WheelGroup.READ, "Draw a box and read it once, without saving it."),
    BOX("box", "Box", "Read one of this game's boxes", WheelGroup.READ, "Read one of this game's boxes: Box 1 unless another number is set. Its icon shows the number. In a game without that box, nothing happens."),
    NEW_BOX("newbox", "New box", "Draw another box", WheelGroup.READ, "Draw another box for this game."),
    READ_SCREEN("screen", "Read screen", "Read the whole screen now", WheelGroup.READ, "Read the whole screen now, like the Quick Settings tile."),
    READ_REGION("region", "Read box", "Draw a box and keep reading it", WheelGroup.READ, "Draw a box and keep reading it — handy for subtitles."),
    LOOKUP("lookup", "Lookup", "Start lookup on this line", WheelGroup.READ, "Start lookup on the line, like a tap of the shortcut."),
    FURIGANA("furigana", "Furigana", "Readings over kanji, on or off", WheelGroup.READ, "Show or hide readings over kanji in the game's text. Stays on or off until picked again."),
    KNOWN("known", "Known words", "Highlight words by Anki familiarity", WheelGroup.READ, "Mark words in the game's text by their Anki status: mature, learning, or new. On or off."),
    RECENT("recent", "Pick a line", "Choose an earlier line for the next slice", WheelGroup.READ, "Choose one of the recent lines read. The next slice acts on it instead of the newest line."),

    TRANSLATE("translate", "Translate", "This line in your language", WheelGroup.AI, "Translate this line into your language."),
    EXPLAIN("explain", "Explain", "The line, part by part", WheelGroup.AI, "Break the line down part by part, with follow-up questions."),
    RECAP("recap", "Recap", "The scene, or the story so far", WheelGroup.AI, "Recap the current scene, last session, or the story so far."),
    NEXT("next", "What next?", "Where the story wants you to go next", WheelGroup.AI, "What you're meant to do next to move the story on."),
    ASK("ask", "Ask", "Ask a question about the game", WheelGroup.AI, "Ask a question about the game, answered from the web without spoilers."),
    NUANCE("nuance", "Nuance", "Tone, politeness and feeling", WheelGroup.AI, "Tone, politeness and feeling: what the line says between the lines, and how it lands on a native speaker."),
    CULTURE("culture", "Culture", "References, customs and wordplay", WheelGroup.AI, "References, customs, idioms and wordplay in the line that a learner might miss."),
    GRAMMAR("grammar", "Grammar", "Grammar points in the line", WheelGroup.AI, "The grammar points in the line, one by one, and what each does here."),
    READINGS("readings", "Readings", "Every kanji with its reading", WheelGroup.AI, "Every kanji in the line with its reading in context."),
    SIMPLER("simpler", "Simpler", "The line in easier words", WheelGroup.AI, "Rewrite the line in simpler words in the language you're learning."),
    OTHER_WAYS("otherways", "Other ways", "How else it could be said", WheelGroup.AI, "Other ways the line could be phrased, and how each differs."),
    SPEAKER("speaker", "Speaker", "Who's talking, and how they speak", WheelGroup.AI, "Who's talking, and how they speak: dialect, gender, age and quirks."),
    PROMPT("prompt", "Prompt", "Ask your own saved question", WheelGroup.AI, "A question you write once and ask about any line. Each Prompt slice keeps its own question."),

    CARD("card", "Card", "An Anki card of the whole line", WheelGroup.CARDS, "Make an Anki card of the whole line, with screenshot and audio, without picking a word."),
    LAST_CARD("lastcard", "Update card image", "Put this screenshot on your last card", WheelGroup.CARDS, "Replace your last card's screenshot with the current screen, for when the right moment comes after the line."),
    HEAR("hear", "Hear", "Play this line's audio again", WheelGroup.CARDS, "Replay this line's game audio clip."),
    ALOUD("aloud", "Read aloud", "Speak the line using device voice", WheelGroup.CARDS, "Speak the line using Android's voice, for lines without game audio."),
    COPY("copy", "Copy", "Copy this line to the clipboard", WheelGroup.CARDS, "Copy this line to the clipboard."),

    LINES("lines", "Lines", "Browse recent lines", WheelGroup.LFG, "Browse the lines read recently in this game."),
    STATS("stats", "Stats", "Reading time and goals", WheelGroup.LFG, "View your reading time, speed and daily goals."),
    NAMES("names", "Names", "This game's characters", WheelGroup.LFG, "View this game's character names from VNDB."),
    GUIDE("guide", "Route guide", "Pick a route to follow", WheelGroup.LFG, "A wheel of the visual novel's routes from VN-Guide: pick one, and the answer to choose is outlined at each menu. Shown by itself for a game with a guide."),
    SEARCH("search", "Search", "Look up a word by typing it", WheelGroup.LFG, "Look up a word by typing it."),
    OTHER_SCREEN("screens", "Other screen", "Lines on the other screen, on or off", WheelGroup.LFG, "Turn the lines panel on the other screen on or off."),
    ONE_SCREEN("onescreen", "One screen", "One screen for this game, on or off", WheelGroup.LFG, "Turn one screen on or off for this game. The game keeps both its screens and LFG stays on the game's screen."),
    PAUSE("pause", "Pause reading", "Pause reading this game", WheelGroup.LFG, "Stop reading this game until you pick this slice again."),
    HIDE("hide", "Hide LFG", "Hide overlays until the shortcut", WheelGroup.LFG, "Hide LFG over the game until you press the shortcut."),
    SETTINGS("settings", "Settings", "LFG's settings", WheelGroup.LFG, "Open LFG's settings, on the other screen if you have one."),
    PROFILE("profile", "Profile", "Switch to your next profile", WheelGroup.LFG, "Switch to your next profile, with its own language and settings. Create profiles in Settings › Profiles."),
    BACK("back", "Back", "Back to the previous wheel", WheelGroup.LFG, "Go back to the previous wheel. Your back button already does this; this slice is for touch."),
    ;

    /** Asked of the model about one line, and answered in a card: the tiles that all work the same way. */
    val asksOfLine: Boolean
        get() = this == NUANCE || this == CULTURE || this == GRAMMAR || this == READINGS || this == SIMPLER ||
            this == OTHER_WAYS || this == SPEAKER || this == PROMPT

    /** Done at once with nothing opened over the game, so a wheel set to stay open can stay for it. */
    val quick: Boolean
        get() = this == COPY || this == HEAR || this == ALOUD || this == CARD || this == LAST_CARD ||
            this == FURIGANA || this == KNOWN || this == OTHER_SCREEN || this == ONE_SCREEN

    companion object {
        private val byId = entries.associateBy { it.id }

        fun of(id: String): WheelAction? = byId[id]
    }
}

/**
 * One slice of a wheel: what it does and, for [WheelAction.BOX], which of the
 * game's boxes it reads, counted from 1, the dialogue box; for
 * [WheelAction.WHEEL], the wheel it opens and, once looked up in its set
 * ([WheelSet.level]), that wheel's [name] and what is [inside] it; for [WheelAction.PROMPT], the
 * question it asks. [icon] (a name in [WheelIcons]) or [glyph] (one emoji or
 * character) is the player's own, drawn in place of the tile's.
 */
data class WheelSlice(
    val action: WheelAction,
    val box: Int = 0,
    val wheel: String = "",
    val icon: String = "",
    val glyph: String = "",
    val prompt: String = "",
    val name: String = "",
    /** For a wheel slice looked up in its set: the names of the first tiles in its wheel, said in the middle. */
    val inside: String = "",
    /**
     * In the routes or boxes wheels ([WheelLevels.guide], [WheelLevels.boxes]): what the slice does there,
     * one of [GUIDE_OFF], [GUIDE_CHOICE_BOX], [BOX_DELETE_MENU], [BOX_DELETE] + slot, or [GUIDE_ROUTE] + route id.
     */
    val guide: String = "",
    /** A picture drawn in place of the icon, round: a route's character's face, a file's path. */
    val face: String = "",
    /** In the routes or boxes wheels: what the slice says in the wheel's middle. */
    val said: String = "",
) {
    val label: String
        get() = when (action) {
            WheelAction.BOX -> "Box $box"
            WheelAction.WHEEL -> name.ifBlank { "Wheel" }
            WheelAction.GUIDE -> name.ifBlank { action.label }
            else -> action.label
        }
    val about: String
        get() = when {
            said.isNotEmpty() -> said
            action == WheelAction.BOX && box == 1 -> "Read the dialogue box"
            action == WheelAction.BOX -> "Read box $box"
            action == WheelAction.PROMPT && prompt.isNotBlank() -> prompt
            action == WheelAction.WHEEL -> inside.ifBlank { "An empty wheel" }
            else -> action.about
        }

    /** Whether the player gave it an icon of their own. */
    val custom: Boolean get() = icon.isNotEmpty() || glyph.isNotEmpty()

    /** The icon drawn, as a path on a 24-unit square ([WheelIcons]); a [glyph] is drawn in place of it. */
    val iconPath: String
        get() = WheelIcons.ALL[icon] ?: when (action) {
            WheelAction.WHEEL -> if (wheel == WheelSet.AI) WheelIcons.ALL.getValue("ai") else WheelIcons.ALL.getValue("wheel")
            WheelAction.GUIDE -> when {
                guide == GUIDE_OFF -> WheelIcons.GUIDE_OFF
                guide == GUIDE_CHOICE_BOX || guide == BOX_DELETE + "0" -> WheelIcons.GUIDE_CHOICE_BOX
                guide == BOX_DELETE_MENU -> WheelIcons.BOX_DELETE
                guide.startsWith(GUIDE_ROUTE) -> WheelIcons.GUIDE_ROUTE
                else -> WheelIcons.ALL.getValue(action.id)
            }
            WheelAction.BOX -> WheelIcons.BOX
            else -> WheelIcons.of(action)
        }

    /** The number drawn in a box's frame: not under an icon of the player's own. */
    val number: String get() = if (action == WheelAction.BOX && !custom) box.toString() else ""

    /** Whether this slice picks one of a route guide's routes in the routes wheel. */
    val isRoute: Boolean get() = action == WheelAction.GUIDE && guide.startsWith(GUIDE_ROUTE)

    /** Whether this slice is for the game's choice box (in Boxes or Delete box). */
    val isChoiceBox: Boolean get() = action == WheelAction.GUIDE && (guide == GUIDE_CHOICE_BOX || guide == BOX_DELETE + "0")

    /** When this slice deletes a box in the Delete box wheel, its box slot (0 for Choice box, 1+ for Box N); null otherwise. */
    val deleteBoxSlot: Int? get() = if (guide.startsWith(BOX_DELETE)) guide.removePrefix(BOX_DELETE).toIntOrNull() else null

    companion object {
        const val GUIDE_ROUTE = "route:"
        const val GUIDE_OFF = "off"
        const val GUIDE_CHOICE_BOX = "choicebox"
        const val BOX_DELETE_MENU = "deleteboxes"
        const val BOX_DELETE = "deletebox:"
    }
}

/** A wheel of a [WheelSet]: its name, and its slices clockwise from the top. */
data class Wheel(val name: String, val slices: List<WheelSlice> = emptyList())

/**
 * The player's wheels, by id: [TOP], which the shortcut opens, and every wheel
 * a slice of another opens. Changed where the wheel is edited, each change
 * giving a new set; kept as JSON ([encode]), which is also the file a wheel is
 * copied to another device in.
 */
data class WheelSet(val wheels: Map<String, Wheel> = DEFAULT.wheels) {
    val top: Wheel get() = wheels[TOP] ?: Wheel("Wheel")

    operator fun get(id: String): Wheel? = wheels[id]

    /** The slices of wheel [id] as the wheel over a game shows them: each wheel slice with its wheel's name. */
    fun level(id: String): List<WheelSlice> = wheels[id]?.slices.orEmpty().map { named(it) }

    fun named(slice: WheelSlice): WheelSlice {
        if (slice.action != WheelAction.WHEEL) return slice
        val wheel = wheels[slice.wheel]
        val tiles = wheel?.slices.orEmpty().map { if (it.action == WheelAction.WHEEL) wheels[it.wheel]?.name ?: "Wheel" else it.label }
        return slice.copy(name = wheel?.name ?: "Wheel", inside = tiles.take(INSIDE_SAID).joinToString(", ") + if (tiles.size > INSIDE_SAID) "…" else "")
    }

    /**
     * Wheel [id] with [action] added at [at], or at its end: the set, and where
     * the new slice is. "New wheel" makes an empty wheel for its slice to open;
     * AI opens the AI wheel, made anew if it has gone.
     */
    fun add(id: String, action: WheelAction, at: Int? = null): Pair<WheelSet, Int> {
        val wheel = wheels[id] ?: return this to -1
        val pos = (at ?: wheel.slices.size).coerceIn(0, wheel.slices.size)
        var all = wheels
        val slice = when (action) {
            WheelAction.WHEEL -> {
                val made = generateSequence(1) { it + 1 }.map { "w$it" }.first { it !in all }
                val count = all.keys.count { it != TOP && it != AI }
                all = all + (made to Wheel("Wheel ${count + 2}"))
                WheelSlice(WheelAction.WHEEL, wheel = made)
            }
            WheelAction.AI -> {
                if (AI !in all) all = all + (AI to DEFAULT.wheels.getValue(AI))
                WheelSlice(WheelAction.WHEEL, wheel = AI)
            }
            WheelAction.BOX -> WheelSlice(WheelAction.BOX, box = 1)
            else -> WheelSlice(action)
        }
        val slices = wheel.slices.toMutableList().apply { add(pos, slice) }
        return WheelSet(all + (id to wheel.copy(slices = slices))) to pos
    }

    /** Wheel [id] without its slice at [index]. A wheel no slice opens any more goes with it. */
    fun remove(id: String, index: Int): WheelSet = change(id) { it.filterIndexed { i, _ -> i != index } }.pruned()

    /** The slice at [index] of wheel [id] changes places with the one [by] round from it; the set, and where the slice is now. */
    fun move(id: String, index: Int, by: Int): Pair<WheelSet, Int> {
        val slices = wheels[id]?.slices ?: return this to index
        if (index !in slices.indices || slices.size < 2) return this to index
        val to = Math.floorMod(index + by, slices.size)
        return change(id) { list -> list.toMutableList().apply { this[index] = list[to]; this[to] = list[index] } } to to
    }

    /** The slice at [index] of wheel [id], changed. */
    fun edit(id: String, index: Int, change: (WheelSlice) -> WheelSlice): WheelSet =
        change(id) { list -> list.mapIndexed { i, s -> if (i == index) change(s) else s } }

    fun rename(id: String, name: String): WheelSet = wheels[id]?.let { WheelSet(wheels + (id to it.copy(name = name.takeCharacters(NAME_LENGTH)))) } ?: this

    private fun change(id: String, slices: (List<WheelSlice>) -> List<WheelSlice>): WheelSet {
        val wheel = wheels[id] ?: return this
        return WheelSet(wheels + (id to wheel.copy(slices = slices(wheel.slices))))
    }

    /** Only the wheels that can be reached from [TOP]. */
    fun pruned(): WheelSet {
        val kept = LinkedHashSet<String>()
        val todo = ArrayDeque(listOf(TOP))
        while (todo.isNotEmpty()) {
            val id = todo.removeFirst()
            if (!kept.add(id)) continue
            wheels[id]?.slices?.forEach { if (it.action == WheelAction.WHEEL) todo += it.wheel }
        }
        return WheelSet(wheels.filterKeys { it in kept })
    }

    fun encode(): String = buildJsonObject {
        put("v", 1)
        putJsonObject("wheels") {
            for ((id, wheel) in wheels) putJsonObject(id) {
                put("name", wheel.name)
                putJsonArray("slices") {
                    for (s in wheel.slices) addJsonObject {
                        if (s.action == WheelAction.WHEEL) put("wheel", s.wheel) else put("tile", s.action.id)
                        if (s.action == WheelAction.BOX) put("box", s.box)
                        if (s.icon.isNotEmpty()) put("icon", s.icon)
                        if (s.glyph.isNotEmpty()) put("glyph", s.glyph)
                        if (s.prompt.isNotEmpty()) put("prompt", s.prompt)
                    }
                }
            }
        }
    }.toString()

    companion object {
        const val TOP = "top"
        const val AI = "ai"
        const val NAME_LENGTH = 24

        /** How many of a wheel's tiles are named where its slice is pointed at. */
        const val INSIDE_SAID = 4
        const val PROMPT_LENGTH = 300

        val DEFAULT = WheelSet(
            mapOf(
                TOP to Wheel(
                    "Wheel",
                    listOf(
                        WheelSlice(WheelAction.WHEEL, wheel = AI), WheelSlice(WheelAction.CARD), WheelSlice(WheelAction.FURIGANA),
                        WheelSlice(WheelAction.READ_ONCE), WheelSlice(WheelAction.BOXES), WheelSlice(WheelAction.LINES),
                    ),
                ),
                AI to Wheel("AI", listOf(WheelAction.TRANSLATE, WheelAction.EXPLAIN, WheelAction.RECAP, WheelAction.ASK).map { WheelSlice(it) }),
            ),
        )

        /**
         * The set [text] holds, or null when it is not a wheel. A tile this
         * version does not know is left out, and a slice that opens a wheel
         * the file does not have; a file with no top wheel is not a wheel.
         */
        fun decode(text: String): WheelSet? = try {
            val root = Json.parseToJsonElement(text).jsonObject
            val found = root.getValue("wheels").jsonObject
            val wheels = found.mapValues { (_, value) ->
                val wheel = value.jsonObject
                fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content.orEmpty()
                Wheel(
                    wheel.text("name").takeCharacters(NAME_LENGTH),
                    (wheel["slices"] as? JsonArray).orEmpty().mapNotNull { item ->
                        val s = item as? JsonObject ?: return@mapNotNull null
                        val opens = s.text("wheel").ifEmpty { s.text("tile").takeIf { it == AI }.orEmpty() }
                        val action = if (opens.isNotEmpty()) WheelAction.WHEEL else WheelAction.of(s.text("tile"))
                        when {
                            action == null || action == WheelAction.AI -> null
                            action == WheelAction.WHEEL && opens !in found -> null
                            else -> WheelSlice(
                                action,
                                box = if (action == WheelAction.BOX) (s.text("box").toIntOrNull() ?: 1).coerceIn(1, MAX_BOX) else 0,
                                wheel = opens,
                                icon = s.text("icon").takeIf { it in WheelIcons.ALL }.orEmpty(),
                                glyph = WheelIcons.lastGlyph(s.text("glyph")),
                                prompt = s.text("prompt").takeCharacters(PROMPT_LENGTH),
                            )
                        }
                    },
                )
            }
            if (TOP in wheels) WheelSet(wheels).pruned() else null
        } catch (_: Exception) {
            null
        }

        /** The highest box a Box tile can be set to. */
        const val MAX_BOX = 9
    }
}

/** The wheel's levels that fill themselves: the game's boxes, and its guide's routes. */
object WheelLevels {
    /**
     * A game's [count] boxes (Box 1 always among them, drawn or not), the route guide's Choice box,
     * New box to add another, and Delete box while any box is drawn.
     */
    fun boxes(count: Int, choiceDrawn: Boolean = false, hasDrawn: Boolean = false): List<WheelSlice> =
        (1..maxOf(count, 1)).map { WheelSlice(WheelAction.BOX, it) } + listOfNotNull(
            WheelSlice(
                WheelAction.GUIDE, guide = WheelSlice.GUIDE_CHOICE_BOX, name = "Choice box",
                said = if (choiceDrawn) "Route choices · X redraw · Y delete" else "Draw where route choices show",
            ),
            WheelSlice(WheelAction.NEW_BOX),
            WheelSlice(
                WheelAction.GUIDE, guide = WheelSlice.BOX_DELETE_MENU, name = "Delete box",
                said = "Remove a box to recreate it",
            ).takeIf { hasDrawn },
        )

    /** The boxes currently drawn on screen, to delete one from the wheel. */
    fun deleteBoxes(drawnSlots: List<Int>, choiceDrawn: Boolean): List<WheelSlice> =
        drawnSlots.map { slot ->
            WheelSlice(
                WheelAction.BOX, box = slot, guide = WheelSlice.BOX_DELETE + slot,
                said = if (slot == 1) "Delete Box 1 · read whole screen" else "Delete Box $slot",
            )
        } + listOfNotNull(
            WheelSlice(
                WheelAction.GUIDE, guide = WheelSlice.BOX_DELETE + "0", name = "Choice box",
                said = "Delete Choice box",
            ).takeIf { choiceDrawn },
        )

    /** One route of a guide, as the routes wheel shows it: [at] says how far it is when it is the one followed. */
    data class Route(val id: String, val title: String, val face: String = "", val followed: Boolean = false, val at: String = "")

    /** The routes wheel: each route of the game's guide, plus Off while one is followed. */
    fun guide(routes: List<Route>, following: Boolean): List<WheelSlice> =
        routes.map { r ->
            WheelSlice(
                WheelAction.GUIDE, guide = WheelSlice.GUIDE_ROUTE + r.id, name = r.title, face = r.face,
                said = if (r.followed) "Following · ${r.at}" else "Follow this route",
            )
        } + listOfNotNull(
            WheelSlice(WheelAction.GUIDE, guide = WheelSlice.GUIDE_OFF, name = "Off", said = "Stop following the guide").takeIf { following },
        )
}

/** What the One screen slice says in the wheel's middle, and what it says it has just done. */
object OneScreenTile {
    const val ON = "On · pick to turn off"
    const val OFF = "Off · pick to turn on"
    const val EVERY_GAME = "On for every game"

    /** Its state for a game: one screen for every game wins over the game's own switch. */
    fun note(everyGame: Boolean, gameOn: Boolean): String = when {
        everyGame -> EVERY_GAME
        gameOn -> ON
        else -> OFF
    }

    /** Why it cannot act now: with one screen for every game there is nothing for it to change; null when it can. */
    fun whyNot(everyGame: Boolean): String? = EVERY_GAME.takeIf { everyGame }

    /** What it says once picked, for the game's setting as it is now. */
    fun said(gameOn: Boolean): String = if (gameOn) "One screen on for this game" else "One screen off for this game"
}

/** How big a wheel of so many slices is drawn, in the design's units: it grows with its tiles. */
object WheelSize {
    fun outer(count: Int): Float = maxOf(170f, 80f + 17f * count)
    fun inner(count: Int): Float = maxOf(70f, Math.round(outer(count) * 0.42f).toFloat())
}

/**
 * Fits the wheel's middle circle: a top visual (face or stick dial) over a centred
 * multi-line name and note, keeping every line inside the circle of radius `safe`.
 */
object WheelMiddle {
    /** Horizontal chord inside a circle of radius [safe] at vertical offset [dy] from its centre. */
    fun chord(safe: Float, dy: Float): Float {
        val d = abs(dy)
        return if (d >= safe) 0f else 2f * sqrt(safe * safe - d * d)
    }

    /** One measured line of a text block: its [top] and [bottom] from the block's top, and its [width]. */
    data class Line(val top: Float, val bottom: Float, val width: Float)

    /** A measured text block: its total [height], each line's extent, and whether every character [fits]. */
    data class Block(val height: Float, val lines: List<Line>, val fits: Boolean)

    /** Widest horizontal chord that stays inside [safe] across every vertical offset spanned by [block] at [top]. */
    fun maxChord(safe: Float, top: Float, block: Block): Float {
        if (block.lines.isEmpty()) return chord(safe, top)
        val farthest = block.lines.maxOf { maxOf(abs(top + it.top), abs(top + it.bottom)) }
        return chord(safe, farthest)
    }

    /** Whether every line of [block], drawn starting at [top] relative to the circle's centre, stays inside [safe]. */
    fun fitsCircle(safe: Float, top: Float, block: Block): Boolean {
        if (!block.fits) return false
        for (line in block.lines) {
            val d = maxOf(abs(top + line.top), abs(top + line.bottom))
            if (d >= safe || line.width > chord(safe, d)) return false
        }
        return true
    }

    /**
     * Whether a stack of a [topHeight]-tall visual (face or dial), [gap], [name], [smallGap] and [more],
     * centred vertically in the circle of radius [safe], stays inside [safe] without clipping or ellipsis.
     */
    fun fitsStack(safe: Float, topHeight: Float, gap: Float, name: Block, smallGap: Float, more: Block): Boolean {
        val total = topHeight + gap + name.height + smallGap + more.height
        val start = -total / 2f
        if (start < -safe || start + total > safe) return false
        val nameTop = start + topHeight + gap
        val moreTop = nameTop + name.height + smallGap
        return fitsCircle(safe, nameTop, name) && fitsCircle(safe, moreTop, more)
    }
}

/** Which slice of the wheel a stick, the D-pad or a finger points at. */
object WheelAim {
    /**
     * How far from the middle a stick must be pushed to point: near its rim, so a
     * stick springing back to the middle, or let go one way at a time, points at
     * nothing on the way and leaves the slice it was pushed to.
     */
    const val DEAD = 0.75f

    /**
     * The slice of [count] that a push to ([x], [y]) points at, y growing
     * downwards, counted clockwise from straight up; null while it is nearer
     * the middle than [dead], and on a wheel with no slices.
     */
    fun slice(x: Float, y: Float, count: Int, dead: Float = DEAD): Int? {
        // A wheel with no tiles yet (a new one, or one emptied in Settings) has nothing to point at.
        if (count <= 0 || x * x + y * y < dead * dead) return null
        val degrees = Math.toDegrees(atan2(x.toDouble(), -y.toDouble()))
        // Each slice is centred on its way, so a push half a slice either side of it is still that slice.
        val turned = (degrees + 360.0 + 180.0 / count) % 360.0
        return (turned / (360.0 / count)).toInt() % count
    }

    /** The slice [by] round from [current] of [count], clockwise for more: the D-pad stepping round. From nothing, the top slice. */
    fun step(current: Int?, by: Int, count: Int): Int? = when {
        count <= 0 -> null
        current == null -> 0
        else -> Math.floorMod(current + by, count)
    }

    /** The slice the D-pad's held directions point at: one alone, or two together for a slant. */
    fun pad(up: Boolean, down: Boolean, left: Boolean, right: Boolean, count: Int): Int? {
        val x = (if (right) 1f else 0f) - (if (left) 1f else 0f)
        val y = (if (down) 1f else 0f) - (if (up) 1f else 0f)
        // The D-pad is pushed all the way or not at all, whatever reach a stick is set to.
        return slice(x, y, count, dead = 0.5f)
    }
}

/**
 * The lookup shortcut, pressed and let go. Let go soon, it is a tap: lookup
 * on or off, as always. Held past [holdMs], which Settings › Wheel sets, it
 * opens the wheel, and letting go picks the slice pointed at.
 */
class ShortcutHold(private val holdMs: () -> Long = { HOLD_MS }) {
    enum class Release { TAP, HOLD, NONE }

    private var downAt = -1L
    private var held = false

    /** Whether the shortcut is down and has not been let go. */
    val pressed: Boolean get() = downAt >= 0

    fun press(now: Long) {
        downAt = now
        held = false
    }

    /** True once, the first time it is asked after the shortcut has been down for [holdMs]. */
    fun holdReached(now: Long): Boolean {
        if (downAt < 0 || held || now - downAt < holdMs()) return false
        held = true
        return true
    }

    /** The hold came to nothing (there was no wheel to open): letting go is then a tap after all. */
    fun cancelHold() {
        held = false
    }

    fun release(): Release {
        if (downAt < 0) return Release.NONE
        val result = if (held) Release.HOLD else Release.TAP
        downAt = -1
        held = false
        return result
    }

    companion object {
        const val HOLD_MS = 350L
    }
}
