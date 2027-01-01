// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelGroup
import io.github.beesan.lfg.core.WheelIcons
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The web wheel editor (docs/wheel) offers the tiles and icons the app has: tools/wheel_web_data.py writes them again. */
class WheelWebTest {
    @Test
    fun `the web editor's tiles and icons are the app's`() {
        val file = listOf(File("../docs/wheel/tiles.js"), File("docs/wheel/tiles.js")).first { it.exists() }
        val text = file.readText()
        val found = Json.parseToJsonElement(text.substringAfter("LFG_WHEEL =").trim().removeSuffix(";")) as JsonObject
        val expected = buildJsonObject {
            putJsonArray("groups") { WheelGroup.entries.forEach { g -> addJsonObject { put("id", g.name); put("label", g.label) } } }
            putJsonArray("tiles") {
                WheelAction.entries.forEach { a ->
                    addJsonObject {
                        put("id", a.id); put("label", a.label); put("about", a.about); put("group", a.group.name); put("more", a.more)
                    }
                }
            }
            put("box", WheelIcons.BOX)
            putJsonObject("lfgIcons") { WheelIcons.LFG.forEach { (k, v) -> put(k, v) } }
            putJsonObject("moreIcons") { WheelIcons.MORE.forEach { (k, v) -> put(k, v) } }
            putJsonObject("actionIcons") { WheelIcons.ACTIONS.forEach { (k, v) -> put(k, v) } }
        }
        assertEquals("Run tools/wheel_web_data.py", expected, found)
        // JSON objects compare without order; the icon picker shows them in the app's order.
        assertEquals(WheelIcons.LFG.keys.toList(), (found["lfgIcons"] as JsonObject).keys.toList())
        assertEquals(WheelIcons.MORE.keys.toList(), (found["moreIcons"] as JsonObject).keys.toList())
        assertEquals(WheelIcons.ACTIONS.keys.toList(), (found["actionIcons"] as JsonObject).keys.toList())
    }
}
