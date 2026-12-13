// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import io.github.beesan.lfg.core.TextLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.text.Normalizer

/*
 * Route guides: kanjieater's VN-Guide (github.com/kanjieater/VN-Guide), a
 * walkthrough of a visual novel's routes as the choices to pick, followed
 * while the game is played. Ported from GameSentenceMiner's VN guide
 * (GSM_Overlay/vn_guide.js and vn_guide_catalogue.js, GPL-3.0): the formats,
 * how a step is a save, a load or a choice, and how a choice is seen on the
 * screen and seen to be made. GSM's text-hook evidence is left out: LFG only
 * reads the screen.
 */

/** What a step asks of the player. */
enum class StepKind { CHOICE, SAVE, LOAD }

/** One step of a route: [text] the Japanese instruction, the choice's words for a choice; [english] VN-Guide's own note, or empty. */
data class GuideStep(val text: String, val kind: StepKind, val english: String = "")

/** A route of a guide; [reviewed] once VN-Guide's reviewers have checked it; [portrait] the picture VN-Guide shows for it on VNDB, or empty. */
data class GuideRoute(val id: String, val title: String, val reviewed: Boolean, val portrait: String = "")

/** A game's guide: its routes in the order VN-Guide gives them, and the edition it was written for ([target]). */
data class Guide(val title: String, val target: String, val routes: List<GuideRoute>)

/** A game VN-Guide has a guide for: its folder ([slug]) and the visual novel on VNDB it is of. */
data class GuideGame(val slug: String, val vndbId: String, val title: String, val alttitle: String = "")

/** A guide's files could not be read: the message can be shown as it is. */
class GuideException(message: String) : Exception(message)

object GuideFormat {
    private val json = Json { ignoreUnknownKeys = true }

    /** A folder or route name VN-Guide may use: letters, digits, _ and -. */
    /** Only a picture of VNDB's characters is taken as a route's portrait. */
    val portraitUrl = Regex("^https://t\\.vndb\\.org/ch/\\d{1,4}/\\d{1,9}\\.(?:jpg|webp|png)$")

    /** The name a route's [portrait] is kept under beside its guide: portrait_29_27929.jpg. */
    fun portraitFile(portrait: String): String = "portrait_" + portrait.substringAfter("/ch/").replace('/', '_')

    fun safeId(value: String?): Boolean = value != null && Regex("^[\\p{L}\\p{N}_-]{1,160}$").matches(value)

    private fun parse(text: String): JsonElement = try {
        json.parseToJsonElement(text)
    } catch (_: Exception) {
        throw GuideException("The guide's file isn't JSON.")
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** A game's guide.json. */
    fun guide(text: String): Guide {
        val data = parse(text) as? JsonObject
        val title = data?.get("title").string()
        val routes = data?.get("routes") as? JsonArray
        if (data == null || title == null || routes == null || routes.isEmpty() || routes.size > 200) throw GuideException("This isn't a VN-Guide game.")
        val seen = HashSet<String>()
        val list = routes.map { element ->
            val route = element as? JsonObject
            val id = route?.get("id").string()
            val name = route?.get("title").string()
            if (route == null || id == null || !safeId(id) || name == null || !seen.add(id)) throw GuideException("The guide has a route it can't use.")
            val portrait = route["portrait"].string()?.takeIf { portraitUrl.matches(it) }.orEmpty()
            GuideRoute(id, name.take(300), (route["reviewed"] as? JsonPrimitive)?.booleanOrNull == true, portrait)
        }
        val target = ((data["guide_target"] as? JsonObject)?.get("label")).string().orEmpty().take(300)
        return Guide(title.take(300), target, list)
    }

    /** A route's steps, route_<id>.json. */
    fun route(text: String): List<GuideStep> {
        val data = parse(text) as? JsonArray
        if (data == null || data.isEmpty() || data.size > 5000) throw GuideException("This route has no steps LFG can follow.")
        return data.map { element ->
            val step = element as? JsonObject
            val simple = step?.get("simpleJp").string()
            if (step == null || simple == null || simple.isBlank() || simple.length > 2000) throw GuideException("A step of this route has no instruction.")
            val load = (step["isLoad"] as? JsonPrimitive)?.booleanOrNull == true
            GuideStep(simple.trim(), kindOf(simple, load), step["enGuide"].string().orEmpty().trim().take(2000))
        }
    }

    /**
     * A load before a save: VN-Guide marks only some loads ([isLoad]), and an
     * ordinary one can start with セーブ ("load the save made at …").
     */
    fun kindOf(text: String, isLoad: Boolean = false): StepKind {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return when {
            isLoad || Regex("ロード|\\bload\\b", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> StepKind.LOAD
            Regex("セーブ|\\bsave\\b", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> StepKind.SAVE
            else -> StepKind.CHOICE
        }
    }

    /** games.json, VN-Guide's older list: the games with a finished guide, by VNDB ID. */
    fun legacyCatalogue(text: String): List<GuideGame> {
        val data = parse(text) as? JsonObject ?: throw GuideException("VN-Guide's list of games isn't readable.")
        return data.mapNotNull { (id, element) ->
            val game = element as? JsonObject ?: return@mapNotNull null
            val slug = game["slug"].string()
            val title = game["title"].string()
            if (!safeId(slug) || title.isNullOrBlank() || (game["has_guide"] as? JsonPrimitive)?.booleanOrNull != true || !vndbId(id)) return@mapNotNull null
            GuideGame(slug!!, id, title.take(300), game["alttitle"].string().orEmpty().take(300))
        }
    }

    /** A game folder's catalog.json, the newer way a game is listed; null when it is not one LFG can use. */
    fun catalogEntry(slug: String, text: String): GuideGame? {
        val data = parse(text) as? JsonObject ?: return null
        val id = data["vndb_id"].string()
        val title = data["title"].string()
        if (!safeId(slug) || id == null || !vndbId(id) || title.isNullOrBlank()) return null
        return GuideGame(slug, id, title.take(300), data["alttitle"].string().orEmpty().take(300))
    }

    /** The folders of a GitHub tree listing that hold both a catalog.json and a guide.json. */
    fun foldersInTree(text: String): List<String> {
        val data = parse(text) as? JsonObject
        val tree = data?.get("tree") as? JsonArray ?: throw GuideException("GitHub's list of VN-Guide's files isn't readable.")
        if ((data["truncated"] as? JsonPrimitive)?.booleanOrNull == true) throw GuideException("GitHub listed only part of VN-Guide.")
        val paths = tree.mapNotNullTo(HashSet()) { entry ->
            val e = entry as? JsonObject
            e?.get("path").string()?.takeIf { e?.get("type").string() == "blob" }
        }
        return paths.mapNotNull { path ->
            val parts = path.split('/')
            parts.takeIf { it.size == 2 && it[1] == "catalog.json" && safeId(it[0]) && "${it[0]}/guide.json" in paths }?.get(0)
        }.sorted()
    }

    /** A VNDB visual novel's ID, such as v17. */
    fun vndbId(id: String): Boolean = Regex("^v[0-9]+$").matches(id)
}

/**
 * A row of text on the screen as a choice is looked for in it: its words
 * without marks or spaces, and where it is, as parts of the screen's width
 * and height. [isolated] when it is a piece of text alone, not one row of a
 * longer piece.
 */
data class ChoiceRow(
    val text: String,
    val x1: Double,
    val y1: Double,
    val x3: Double,
    val y3: Double,
    val isolated: Boolean,
    val number: Int? = null,
    val numbered: Boolean = false,
    /** Read in the game's choice box: every row there is an answer of the menu. */
    val boxed: Boolean = false,
) {
    val height get() = y3 - y1
    val center get() = (x1 + x3) / 2
}

/** A choice of the guide found on the screen: the menu's [options] as read, the guide's own first. */
data class ChoiceMatch(val text: String, val observed: String, val exact: Boolean, val menu: Boolean, val options: List<String>, val row: ChoiceRow? = null)

object Choices {
    private val lead = Regex("^(?:[▶▷►●○・]\\s*|\\d{1,2}[.)．、]\\s*)")
    private val marks = Regex("[\\p{P}\\p{S}\\s]")
    private val saveControl = Regex("セーブ|ロード|上書き|保存先|^(?:(?:quick|auto)?(?:save|load)(?:game|data|slot)?|overwrite)$", RegexOption.IGNORE_CASE)

    /**
     * Words to compare: marks, symbols and spaces are left out (a reader's
     * dash-like glyphs among them), and a list's ▶ or "1." before them. The
     * long vowel mark ー is a letter and stays. Case is left out too: guides
     * write a menu's "LV1" as "Lv1". An answer of marks alone keeps them.
     */
    fun normalize(value: String): String {
        val plain = Normalizer.normalize(value, Normalizer.Form.NFKC).trim().replace(lead, "")
        val words = plain.replace(marks, "").lowercase()
        if (words.isNotEmpty()) return words
        // An answer of marks alone (Clannad's "………。"): dots of any kind and number are one, so a reader's "・・・。" is it too.
        return plain.replace(Regex("\\s"), "").replace(dots, "…")
    }

    private val dots = Regex("[.・･‥…]+")

    fun isSaveControl(text: String): Boolean = saveControl.containsMatchIn(text)

    /**
     * The rows of [lines], read on a screen [width] by [height], as choices are looked for in them;
     * [boxed]: read in the game's choice box, where each row is an answer.
     */
    fun rows(lines: List<TextLine>, width: Int, height: Int, boxed: Boolean = false): List<ChoiceRow> {
        if (width <= 0 || height <= 0 || lines.size > 500) return emptyList()
        val out = ArrayList<ChoiceRow>()
        for (line in lines) {
            if (line.vertical) continue
            val isolated = line.rows.size == 1
            line.rows.forEachIndexed { r, box ->
                val text = if (isolated || line.chars.isEmpty()) line.text else {
                    line.chars.filter { line.rowOf(it) == r }.joinToString("") { line.text.substring(it.start, it.end) }
                }
                val source = Normalizer.normalize(text, Normalizer.Form.NFKC).trim()
                if (source.isEmpty() || source.length > 100 || '\n' in source) return@forEachIndexed
                val x1 = box.left.toDouble() / width
                val y1 = box.top.toDouble() / height
                val x3 = box.right.toDouble() / width
                val y3 = box.bottom.toDouble() / height
                if (x3 <= x1 || y3 <= y1 || y3 - y1 > 0.09) return@forEachIndexed
                val number = Regex("^(\\d{1,2})[.)、]\\s*(?=[^\\d\\s])").find(source)?.groupValues?.get(1)?.toInt()
                out += ChoiceRow(
                    normalize(text), x1.coerceIn(0.0, 1.0), y1.coerceIn(0.0, 1.0), x3.coerceIn(0.0, 1.0), y3.coerceIn(0.0, 1.0),
                    isolated || boxed, number, Regex("^\\d{1,2}[.)、]").containsMatchIn(source), boxed,
                )
            }
        }
        return out
    }

    private fun codePoints(text: String) = text.codePoints().toArray()

    /**
     * How alike a row read and a choice are, 1 for the same; 0 unless they
     * differ by one or two of a reader's slips. Short choices must match
     * exactly: they are too easily confused.
     */
    fun similarity(observed: String, target: String): Double {
        if (observed.isEmpty() || target.isEmpty()) return 0.0
        if (observed == target) return 1.0
        val a = codePoints(observed)
        val b = codePoints(target)
        val length = maxOf(a.size, b.size)
        val budget = minOf(2, maxOf(1, (length * 0.12).toInt()))
        if (minOf(a.size, b.size) < 8 || length > 100 || kotlin.math.abs(a.size - b.size) > budget) return 0.0
        var row = IntArray(b.size + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.size + 1)
            next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            if (next.min() > budget) return 0.0
            row = next
        }
        return if (row[b.size] <= budget) 1.0 - row[b.size].toDouble() / length else 0.0
    }

    fun containsOption(options: List<String>?, text: String): Boolean = options.orEmpty().any { similarity(text, it) > 0 }

    /** Whether [line] sits as another answer of the menu [match] is in: aligned with it, about as tall, and close above or below. */
    internal fun compactPeer(match: ChoiceRow, line: ChoiceRow): Boolean {
        if (line.text.isEmpty() || line.text == match.text || isSaveControl(line.text)) return false
        if ((match.numbered || line.numbered) &&
            (match.number == null || line.number == null || kotlin.math.abs(line.number - match.number) != 1 ||
                (line.y1 - match.y1) * (line.number - match.number) <= 0)
        ) {
            return false
        }
        val height = maxOf(line.height, match.height)
        val gap = maxOf(line.y1 - match.y3, match.y1 - line.y3)
        return minOf(kotlin.math.abs(line.center - match.center), kotlin.math.abs(line.x1 - match.x1)) < 0.035 &&
            minOf(line.height, match.height) / height > 0.65 && gap >= -height * 0.2 && gap <= height * 7
    }

    /**
     * The guide's choice [expected] in [lines], when one row is it and the
     * screen shows it as a menu's answer: with others aligned beside it, or
     * alone and long enough not to be chance. A row one or two slips from it
     * counts only where it sits as an answer would. Null otherwise.
     */
    fun find(lines: List<ChoiceRow>, expected: String, allowFuzzy: Boolean = true, requireMenu: Boolean = false): ChoiceMatch? {
        val target = normalize(expected)
        if (target.isEmpty()) return null
        fun hasMenuLayout(line: ChoiceRow) = lines.any { compactPeer(line, it) }
        val exact = lines.filter { it.text == target }
        val matches = exact.ifEmpty {
            if (allowFuzzy) lines.filter { similarity(it.text, target) > 0 && (it.isolated || hasMenuLayout(it)) } else emptyList()
        }
        val match = matches.singleOrNull() ?: return null
        // In the choice box every row is an answer, however short, and the others there are the rest of the menu.
        if (match.boxed) {
            val similarity = similarity(match.text, target)
            if (similarity < 0.85) return null
            val others = lines.filter { it.boxed && it !== match && it.text.isNotEmpty() && !isSaveControl(it.text) }.map { it.text }
            // When scanning across the whole route for mid-game recovery, a single short row (like a
            // character saying "はい。" inside an overlapping dialogue box) is not enough to jump on.
            if (requireMenu && others.isEmpty() && target.codePointCount(0, target.length) < 8) return null
            return ChoiceMatch(target, match.text, similarity == 1.0, true, (listOf(target, match.text) + others).distinct(), match)
        }
        val short = target.codePointCount(0, target.length) <= 4
        val peers = lines.filter { line ->
            if (line === match || line.text.isEmpty() || line.text == target || isSaveControl(line.text)) return@filter false
            if (compactPeer(match, line)) return@filter true
            if (exact.isEmpty() && !line.isolated) return@filter false
            val height = maxOf(line.height, match.height)
            val gap = maxOf(line.y1 - match.y3, match.y1 - line.y3)
            val aligned = if (short) kotlin.math.abs(line.center - match.center) < 0.025
            else minOf(kotlin.math.abs(line.center - match.center), kotlin.math.abs(line.x1 - match.x1)) < 0.035
            aligned && minOf(line.height, match.height) / height > 0.65 && gap >= height * (if (short) 1.2 else 0.8) && gap <= height * 7
        }
        val menu = peers.isNotEmpty()
        if (requireMenu && !menu) return null
        if (!menu && (!match.isolated || target.codePointCount(0, target.length) < 8)) return null
        val similarity = similarity(match.text, target)
        val confidence = similarity + if (menu) 0.03 else 0.0
        if (similarity < 1 && (!(match.isolated || hasMenuLayout(match)) || confidence < 0.88)) return null
        return ChoiceMatch(target, match.text, similarity == 1.0, menu, (listOf(target, match.text) + peers.map { it.text }).distinct(), match)
    }
}

/**
 * Where the player is in a route, moved on by what is read: a choice of
 * the route on the screen is "seen" ([detected]), and once a later reading
 * shows the menu gone, it is taken as made and the next step comes
 * ([tentative]: the screen cannot say which answer was picked, so Back
 * always undoes it). A menu of a later choice seen while an earlier one
 * was missed catches up to it ([recoveredFrom]).
 *
 * Every reading LFG makes is of a screen that has held still, so each is
 * what GSM calls a final scan.
 */
class GuideTracker(val steps: List<GuideStep>, start: Int = 0) {
    /** A choice seen on the screen: its menu's answers, and the save buttons that were already there. */
    private data class Armed(val options: List<String>, val since: Long, val saveControls: List<ChoiceRow>, val row: ChoiceRow?)

    var index: Int = choiceAfterSave(start.takeIf { it in 0..steps.size } ?: 0)
        private set

    /** Moved on by what was read, not by the player: Back undoes it. */
    var tentative = false
        private set

    /** The step it was at before it caught up to a later choice; null when it did not. */
    var recoveredFrom: Int? = null
        private set

    private var armed: Armed? = null

    /** A menu left behind by a step taken by hand: none of its answers is read as the next choice until it has gone. */
    private var blocked: List<String>? = null

    val current: GuideStep? get() = steps.getOrNull(index)
    val complete: Boolean get() = index == steps.size

    /** The current choice is on the screen now. */
    val detected: Boolean get() = armed != null

    /** Where the current choice is on the screen now, as last read; null when it is not there. */
    val seen: ChoiceRow? get() = armed?.row

    /** The first step shown with the current one: the saves that come just before a choice are done at it. */
    val startIndex: Int
        get() {
            var start = index
            if (current?.kind == StepKind.CHOICE) while (steps.getOrNull(start - 1)?.kind == StepKind.SAVE) start--
            return start
        }

    /** What to save before the current choice is made. */
    val saveInstructions: List<String> get() = steps.subList(startIndex, index).map { it.text }

    /** A save belongs to the choice after it, so the two are shown together; never across a load or the route's end. */
    private fun choiceAfterSave(at: Int): Int {
        var next = at
        while (steps.getOrNull(next)?.kind == StepKind.SAVE) next++
        return if (steps.getOrNull(next)?.kind == StepKind.CHOICE) next else at
    }

    fun jump(to: Int) {
        require(to in 0..steps.size) { "No step $to in this route." }
        val target = choiceAfterSave(to)
        val left = if (target > index) armed?.options else null
        index = target
        tentative = false
        recoveredFrom = null
        armed = null
        blocked = left
    }

    fun next() = jump(minOf(index + 1, steps.size))

    fun back() = jump(recoveredFrom ?: maxOf(0, startIndex - 1))

    /** Forget what was seen: another game came in front, or the guide was hidden a while. */
    fun forget() {
        armed = null
        blocked = null
    }

    /**
     * One of the next few choices on the screen as a menu, or — when dropped into the middle of a game
     * or after loading an earlier save — a matching choice anywhere in the route.
     */
    private fun recover(rows: List<ChoiceRow>): Pair<Int, ChoiceMatch>? {
        val now = current
        if (rows.any { Choices.isSaveControl(it.text) && it.y3 <= 0.74 }) return null
        if (now?.kind == StepKind.CHOICE && rows.any { it.text == Choices.normalize(now.text) }) return null
        fun excluded(match: ChoiceMatch) = Choices.containsOption(armed?.options, match.observed)

        // First: the next few choices immediately ahead (exact menu match), so repeated generic choices
        // like "はい" prefer the upcoming step over a later duplicate.
        val near = ArrayList<Pair<Int, ChoiceMatch>>()
        var at = index + 1
        var seen = 0
        while (seen < LOOK_AHEAD && at < steps.size) {
            if (steps[at].kind == StepKind.CHOICE) {
                Choices.find(rows, steps[at].text, allowFuzzy = false, requireMenu = true)
                    ?.takeUnless(::excluded)?.let { near += at to it }
                seen++
            }
            at++
        }
        near.singleOrNull()?.let { return it }

        // Next: scan forward across the whole remaining route (past any saves or loads) for mid-game drop-in.
        fun scan(range: IntProgression, allowFuzzy: Boolean): List<Pair<Int, ChoiceMatch>> = buildList {
            for (i in range) {
                if (steps[i].kind != StepKind.CHOICE) continue
                Choices.find(rows, steps[i].text, allowFuzzy = allowFuzzy, requireMenu = true)
                    ?.takeUnless(::excluded)?.let { add(i to it) }
            }
        }
        fun uniqueOrAgreed(matches: List<Pair<Int, ChoiceMatch>>): Pair<Int, ChoiceMatch>? {
            if (matches.isEmpty()) return null
            // If several steps match the exact same choice text (e.g. a repeated "はい"), the answer on
            // screen is unambiguous; pick the earliest one and let the next distinct choice refine it.
            // If different options on this screen match different steps, wait for a clearer menu.
            return if (matches.map { it.second.text }.distinct().size == 1) matches.first() else null
        }

        if (index + 1 < steps.size) {
            val forward = (index + 1)..steps.lastIndex
            uniqueOrAgreed(scan(forward, allowFuzzy = false))?.let { return it }
            uniqueOrAgreed(scan(forward, allowFuzzy = true))?.let { return it }
        }
        // Finally: an earlier step in the route (e.g. after reloading a save), strictly unique to avoid bouncing back.
        if (index > 0) {
            val earlier = 0 until index
            scan(earlier, allowFuzzy = false).singleOrNull()?.let { return it }
            scan(earlier, allowFuzzy = true).singleOrNull()?.let { return it }
        }
        return null
    }

    /**
     * A reading of the screen, its rows as [Choices.rows] gives them, at
     * [nowMs]. With [autoAdvance] off, a choice is only seen, never taken as made. [blank]: nothing
     * at all is on the screen, which says nothing of the menu.
     */
    fun observe(rows: List<ChoiceRow>, nowMs: Long, autoAdvance: Boolean = true, blank: Boolean = rows.isEmpty()) {
        // A blank screen, as a fade between scenes, says nothing about the menu. An empty choice box does: it has gone.
        if (blank) return
        val step = current
        if (step == null) {
            // Even after reaching the end, revisiting a unique choice menu earlier in the route re-syncs to it.
            if (autoAdvance) syncTo(recover(rows), rows, nowMs)
            return
        }
        if (step.kind != StepKind.CHOICE) {
            // A save or load needs no press: the next choice on the screen (or any choice in the route if
            // dropped in mid-game) says it was done.
            if (autoAdvance && !afterSaveOrLoad(rows, nowMs)) syncTo(recover(rows), rows, nowMs)
            return
        }
        blocked?.let { left ->
            if (rows.any { Choices.containsOption(left, it.text) }) return
            blocked = null
        }
        var match = Choices.find(rows, step.text)
        // A slip that reads as another choice of the route is that choice, not this one.
        if (match != null && !match.exact && steps.any { it.kind == StepKind.CHOICE && Choices.normalize(it.text) == match!!.observed }) match = null
        if (match == null && autoAdvance) {
            recover(rows)?.let { (at, found) ->
                val from = index
                jump(at)
                blocked = null
                tentative = true
                recoveredFrom = from
                match = found
            }
        }
        match?.let { found ->
            val before = armed
            armed = Armed(found.options, before?.since ?: nowMs, rows.filter { Choices.isSaveControl(it.text) }, found.row)
            return
        }
        val seen = armed ?: return
        // The menu is still up, as the cursor moves over it.
        if (rows.any { Choices.containsOption(seen.options, it.text) }) return
        // A save or load screen opened at the choice is not an answer: wait for the menu to come back.
        if (rows.any { row -> Choices.isSaveControl(row.text) && seen.saveControls.none { it.text == row.text && kotlin.math.abs(it.center - row.center) < 0.03 && kotlin.math.abs(it.y1 - row.y1) < 0.03 } }) {
            armed = null
            return
        }
        armed = null
        if (!autoAdvance) return
        next()
        tentative = true
        // This reading may already show the next menu.
        observe(rows, nowMs, autoAdvance = false)
    }

    private fun syncTo(hit: Pair<Int, ChoiceMatch>?, rows: List<ChoiceRow>, nowMs: Long): Boolean {
        val (at, found) = hit ?: return false
        val from = index
        jump(at)
        blocked = null
        tentative = true
        recoveredFrom = from
        armed = Armed(found.options, nowMs, rows.filter { Choices.isSaveControl(it.text) }, found.row)
        return true
    }

    /** At a save or load: the choice after it, shown as a menu, is where the player is now. */
    private fun afterSaveOrLoad(rows: List<ChoiceRow>, nowMs: Long): Boolean {
        var at = index
        while (steps.getOrNull(at)?.kind.let { it == StepKind.SAVE || it == StepKind.LOAD } && at - index < LOOK_AHEAD) at++
        if (steps.getOrNull(at)?.kind != StepKind.CHOICE) return false
        val found = Choices.find(rows, steps[at].text, allowFuzzy = false, requireMenu = true) ?: return false
        return syncTo(at to found, rows, nowMs)
    }

    companion object {
        /** How many choices past the current one a menu is looked for in, when one was missed. */
        const val LOOK_AHEAD = 3
    }
}
