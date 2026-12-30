// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.guide.Choices
import io.github.beesan.lfg.guide.GuideException
import io.github.beesan.lfg.guide.GuideFormat
import io.github.beesan.lfg.guide.GuideGame
import io.github.beesan.lfg.guide.GuideLibrary
import io.github.beesan.lfg.guide.GuideStep
import io.github.beesan.lfg.guide.GuideTracker
import io.github.beesan.lfg.guide.StepKind
import kotlinx.serialization.json.JsonArray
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
                else -> {
                    val lines = event.getValue("read").jsonArray.map { it.jsonObject }.map { line ->
                        val (left, top, right, bottom) = line.getValue("box").jsonArray.map { it.jsonPrimitive.int }
                        TextLine(line.text("text"), Box(left, top, right, bottom), emptyList(), line.yes("vertical"))
                    }
                    tracker.observe(Choices.rows(lines, 1000, 1000), nowMs = 0)
                }
            }
            val ring = tracker.seen?.let { row -> listOf(row.x1, row.y1, row.x3, row.y3).map { (it * 1000).roundToInt() } }
            tracker.index to ring.orEmpty()
        }
        then.map { it.getValue("at").jsonPrimitive.int to it.getValue("ring").jsonArray.map { edge -> edge.jsonPrimitive.int } } to got
    }
}
