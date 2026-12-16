package io.github.beesan.lfg

import io.github.beesan.lfg.core.Grants
import org.junit.Assert.assertEquals
import org.junit.Test

class GrantsTest {
    private val lfg = "io.github.beesan.lfg/io.github.beesan.lfg.capture.LfgAccessibilityService"
    private val ga = "com.odin.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service"

    @Test
    fun switchingOnKeepsEveryOtherServiceAndAddsOursOnce() {
        assertEquals(lfg, Grants.withService(null, lfg, on = true))
        assertEquals(lfg, Grants.withService("", lfg, on = true))
        assertEquals("$ga:$lfg", Grants.withService(ga, lfg, on = true))
        // Already there, in full or with a leading dot: still once, at the end.
        assertEquals("$ga:$lfg", Grants.withService("$lfg:$ga", lfg, on = true))
        assertEquals("$ga:$lfg", Grants.withService("io.github.beesan.lfg/.capture.LfgAccessibilityService:$ga", lfg, on = true))
    }

    @Test
    fun switchingOffTakesOnlyOursOut() {
        assertEquals(ga, Grants.withService("$ga:$lfg", lfg, on = false))
        assertEquals(ga, Grants.withService("io.github.beesan.lfg/.capture.LfgAccessibilityService:$ga", lfg, on = false))
        assertEquals("", Grants.withService(lfg, lfg, on = false))
        // Another app's service of the same class name stays.
        val other = "com.example/io.github.beesan.lfg.capture.LfgAccessibilityService"
        assertEquals(other, Grants.withService("$other:$lfg", lfg, on = false))
    }
}
