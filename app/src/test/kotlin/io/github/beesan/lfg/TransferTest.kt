// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.SharedSettings
import io.github.beesan.lfg.core.Transfer
import io.github.beesan.lfg.core.TransferRead
import io.github.beesan.lfg.core.Wheel
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.core.WheelSlice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferTest {
    private val wheels = WheelSet(
        mapOf(
            WheelSet.TOP to Wheel(
                "Wheel",
                listOf(
                    WheelSlice(WheelAction.WHEEL, wheel = "w1"),
                    WheelSlice(WheelAction.CARD, icon = "star"),
                    WheelSlice(WheelAction.BOX, box = 2),
                    WheelSlice(WheelAction.PROMPT, prompt = "Is this rude?"),
                    WheelSlice(WheelAction.COPY, glyph = "★"),
                ),
            ),
            "w1" to Wheel("Mine", listOf(WheelSlice(WheelAction.HEAR), WheelSlice(WheelAction.CARD, glyph = "★"))),
        ),
    )

    private val settings = SharedSettings(
        colours = "teal", theme = Palette.THEME_DARK, model = "example/model", language = "Deutsch",
        wheelSize = 120, buttonSounds = false, wheelSounds = false, soundVolume = 50,
    )

    private fun file(settings: String) =
        """{"v":1,"wheels":{"top":{"name":"Wheel","slices":[{"tile":"copy"}]}},"settings":$settings}"""

    @Test
    fun `a wheel with its sub-wheels, icons and prompts comes back as it went`() {
        val transfer = Transfer(wheels, settings)
        assertEquals(transfer, Transfer.decode(transfer.encode()))
        assertTrue(Transfer.read(transfer.encode()) is TransferRead.Ok)
    }

    @Test
    fun `the usual settings are LFG's own`() {
        assertEquals(SharedSettings(), Prefs().transferSettings())
        assertEquals(Prefs.WHEEL_SIZE_STEPS, SharedSettings.WHEEL_SIZES)
        assertEquals(Prefs.SOUND_VOLUME_STEPS, SharedSettings.SOUND_VOLUMES)
        assertEquals(Prefs.DEFAULT_MODEL, SharedSettings.DEFAULT_MODEL)
    }

    @Test
    fun `settings a transfer carries are the ones she reads and changes`() {
        val prefs = Prefs().withTransferSettings(settings)
        assertEquals(settings, prefs.transferSettings())
        assertEquals("teal", prefs.colours)
        assertEquals(Palette.THEME_DARK, prefs.theme)
        assertEquals("example/model", prefs.model)
        assertEquals("Deutsch", prefs.translateInto)
        assertEquals(120, prefs.wheelSize)
        assertFalse(prefs.buttonSounds)
        assertFalse(prefs.gameSounds)
        assertEquals(50, prefs.soundVolume)
    }

    @Test
    fun `settings the transfer does not carry stay as they were`() {
        val before = Prefs(popupSeeThrough = 30, wheelHoldMs = 700, wheelPerGame = true, openRouterKey = "sk-or-secret", otherKey = "sk-other")
        val after = before.withTransferSettings(settings)
        assertEquals(before.copy(
            colours = settings.colours, theme = settings.theme, model = settings.model, translateInto = settings.language,
            wheelSize = settings.wheelSize, buttonSounds = settings.buttonSounds, gameSounds = settings.wheelSounds, soundVolume = settings.soundVolume,
        ), after)
    }

    @Test
    fun `no key ever travels`() {
        val prefs = Prefs(openRouterKey = "sk-or-secret", otherKey = "sk-other", steamKey = "steam-secret", aiAddress = "http://127.0.0.1:11434/v1")
        val text = Transfer(WheelSet.DEFAULT, prefs.transferSettings()).encode()
        for (secret in listOf("sk-or-secret", "sk-other", "steam-secret", "11434")) assertFalse(secret in text)
    }

    @Test
    fun `a file from a newer version is refused, and an unknown one too`() {
        val body = """"wheels":{"top":{"name":"Wheel","slices":[{"tile":"copy"}]}}"""
        assertEquals(TransferRead.TooNew, Transfer.read("""{"v":2,$body}"""))
        assertEquals(TransferRead.NotAFile, Transfer.read("""{"v":0,$body}"""))
        assertEquals(TransferRead.NotAFile, Transfer.read("""{"v":"1",$body}"""))
        assertNull(Transfer.decode("""{"v":2,$body}"""))
        assertTrue(Transfer.read("""{$body}""") is TransferRead.Ok)
    }

    @Test
    fun `what is not a transfer file is refused`() {
        for (text in listOf("", "not json", "[]", "{}", """{"v":1}""", """{"v":1,"settings":{"colours":"teal"}}""", """{"v":1,"wheels":{"other":{"slices":[]}}}""")) {
            assertEquals(text, TransferRead.NotAFile, Transfer.read(text))
            assertNull(text, Transfer.decode(text))
        }
    }

    @Test
    fun `a missing setting takes its usual value`() {
        assertEquals(SharedSettings(), Transfer.decode("""{"wheels":{"top":{"name":"Wheel","slices":[]}}}""")?.settings)
        assertEquals(SharedSettings(colours = "teal", wheelSize = 80), Transfer.decode(file("""{"colours":"teal","wheelSize":80}"""))?.settings)
        assertEquals(SharedSettings(), Transfer.decode("""{"v":1,"wheels":{"top":{"name":"Wheel","slices":[]}}}""")?.settings)
    }

    @Test
    fun `settings this version does not know or cannot read take their usual values`() {
        val read = Transfer.decode(file("""{"colours":"no such","theme":"purple","model":" ","language":"","wheelSize":99,"buttonSounds":"yes","wheelSounds":1,"soundVolume":77,"popupSeeThrough":20,"openRouterKey":"sk-secret"}"""))
        assertEquals(SharedSettings(), read?.settings)
    }

    @Test
    fun `every scheme both apps draw is read, and the rest are not`() {
        for ((id, _) in Palette.SCHEMES) {
            assertEquals(id, id, Transfer.decode(file("""{"colours":"$id"}"""))?.settings?.colours)
        }
        assertEquals(Palette.PINK, Transfer.decode(file("""{"colours":"no such"}"""))?.settings?.colours)
    }

    @Test
    fun `the values that are kept are trimmed and checked`() {
        val read = Transfer.decode(file("""{"model":"  openai/gpt-4.1-mini  ","language":"  Français  ","theme":"light","wheelSize":80,"buttonSounds":false,"wheelSounds":false,"soundVolume":180}"""))?.settings
        assertEquals(SharedSettings(colours = Palette.PINK, theme = "light", model = "openai/gpt-4.1-mini", language = "Français", wheelSize = 80, buttonSounds = false, wheelSounds = false, soundVolume = 180), read)
    }
}
