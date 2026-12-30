// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.capture.splitChoiceRows
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.guide.Choices
import io.github.beesan.lfg.guide.GuideException
import io.github.beesan.lfg.guide.GuideFormat
import io.github.beesan.lfg.guide.GuideGame
import io.github.beesan.lfg.guide.GuideLibrary
import io.github.beesan.lfg.guide.GuideStep
import io.github.beesan.lfg.guide.GuideTracker
import io.github.beesan.lfg.guide.RouteFaces
import io.github.beesan.lfg.guide.StepKind
import io.github.beesan.lfg.names.CastMember
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.math.roundToInt

/** The route guides' cases of `shared/test/cases`, which a second app runs too: see shared/README.md. */
class SharedGuideTest {
    private val StepKind.word get() = name.lowercase()

    private fun GuideGame.row() = listOf(slug, vndbId, title, alttitle)

    @Test
    fun steps() = each<JsonObject>("guide_steps.json") { case ->
        case.text("kind") to GuideFormat.kindOf(case.text("text"), case.yes("isLoad")).word
    }

    @Test
    fun files() = each<JsonObject>("guide_files.json") { case ->
        val text = case.text("text")
        val got = try {
            when (case.text("file")) {
                "guide" -> GuideFormat.guide(text).let { guide ->
                    listOf(listOf(guide.title)) + guide.routes.map { listOf(it.id, it.title, if (it.reviewed) "reviewed" else "") }
                }
                "route" -> GuideFormat.route(text).map { listOf(it.kind.word, it.text) }
                "games" -> GuideFormat.legacyCatalogue(text).map { it.row() }
                "catalog" -> GuideFormat.catalogEntry("folder", text)?.let { listOf(it.row()) }
                else -> GuideFormat.foldersInTree(text).map { listOf(it) }
            }
        } catch (_: GuideException) {
            null
        }
        (case.getValue("reads") as? JsonArray)?.map { it.texts } to got
    }

    @Test
    fun follow() = each<JsonObject>("guide_follow.json") { case ->
        val steps = case.getValue("steps").texts.map { GuideStep(it, GuideFormat.kindOf(it)) }
        val tracker = GuideTracker(steps, case.getValue("start").jsonPrimitive.int)
        for (press in case.getValue("press").texts) {
            when (press) {
                "next" -> tracker.next()
                "back" -> tracker.back()
                else -> tracker.jump(press.toInt())
            }
        }
        Triple(case.getValue("at").jsonPrimitive.int, case.getValue("saves").texts, case.text("fingerprint")) to
            Triple(tracker.index, tracker.saveInstructions, GuideLibrary.fingerprint(steps))
    }

    @Test
    fun screens() = each<JsonObject>("guide_screens.json") { case ->
        val steps = case.getValue("steps").texts.map { GuideStep(it, GuideFormat.kindOf(it)) }
        val tracker = GuideTracker(steps, case.getValue("start").jsonPrimitive.int)
        val then = case.getValue("then").jsonArray.map { it.jsonObject }
        val got = then.map { event ->
            when (event["press"]?.jsonPrimitive?.content) {
                "next" -> tracker.next()
                "back" -> tracker.back()
                else -> tracker.observe(Choices.rows(event.read, 1000, 1000), nowMs = 0)
            }
            tracker.index to tracker.ring
        }
        then.map { it.getValue("at").jsonPrimitive.int to it.getValue("ring").numbers } to got
    }

    @Test
    fun choicesBox() = each<JsonObject>("guide_choices_box.json") { case ->
        val steps = case.getValue("steps").texts.map { GuideStep(it, GuideFormat.kindOf(it)) }
        val tracker = GuideTracker(steps, case.getValue("start").jsonPrimitive.int)
        val then = case.getValue("then").jsonArray.map { it.jsonObject }
        val got = then.map { event ->
            val (story, choices) = splitChoiceRows(event.read, listOfNotNull(event["text_box"]?.box), listOf(event.getValue("box").box))
            val rows = Choices.rows(choices, 1000, 1000, boxed = true)
            // As RouteGuides.applyReading does.
            if (rows.isNotEmpty() || story.isNotEmpty()) tracker.observe(rows, nowMs = 0, blank = false)
            Triple(tracker.index, tracker.ring, event["said"]?.let { story.map { row -> row.text } })
        }
        then.map { Triple(it.getValue("at").jsonPrimitive.int, it.getValue("ring").numbers, it["said"]?.texts) } to got
    }

    @Test
    fun faces() = each<JsonObject>("guide_faces.json") { case ->
        val cast = case.getValue("cast").jsonArray.map { it.jsonObject }.map { person ->
            CastMember(person.text("written"), romanised = person.text("romanised"), aliases = person.getValue("aliases").texts)
        }
        case.text("whose") to RouteFaces.whose(case.text("title"), cast)?.written.orEmpty()
    }

    private val JsonElement.numbers get() = jsonArray.map { it.jsonPrimitive.int }
    private val JsonElement.box get() = numbers.let { (left, top, right, bottom) -> Box(left, top, right, bottom) }
    private val JsonObject.read
        get() = getValue("read").jsonArray.map { it.jsonObject }.map { TextLine(it.text("text"), it.getValue("box").box, emptyList(), it.yes("vertical")) }
    private val GuideTracker.ring get() = seen?.let { row -> listOf(row.x1, row.y1, row.x3, row.y3).map { (it * 1000).roundToInt() } }.orEmpty()
}
