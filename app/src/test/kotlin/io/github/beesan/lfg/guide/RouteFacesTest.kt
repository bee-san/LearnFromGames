// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import io.github.beesan.lfg.names.CastMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// A made-up cast.
class RouteFacesTest {
    private val hana = CastMember("春野 花", romanised = "Hana Haruno", id = "c1")
    private val yuki = CastMember("春野 雪", romanised = "Yuki Haruno", id = "c2")
    private val mio = CastMember("秋山 澪", romanised = "Mio Akiyama", id = "c3")
    private val cast = listOf(hana, yuki, mio)

    @Test
    fun aRouteNamedForOneCharacterIsTheirs() {
        assertEquals(mio, RouteFaces.whose("澪ルート", cast))
        assertEquals(mio, RouteFaces.whose("秋山 澪", cast))
        assertEquals(yuki, RouteFaces.whose("Yuki route", cast))
    }

    @Test
    fun aRouteSaysWhichEndingBesideTheName() {
        assertEquals(mio, RouteFaces.whose("秋山 澪（トゥルーエンド）", cast))
        assertEquals(hana, RouteFaces.whose("【任意】春野花バッドエンド", cast))
        assertEquals(yuki, RouteFaces.whose("AFTER STORY（春野 雪）", cast))
        assertNull(RouteFaces.whose("春野姉妹（花・雪）", cast))
    }

    @Test
    fun aRouteOfNoOneOrOfTwoHasNoFace() {
        assertNull(RouteFaces.whose("共通ルート", cast))
        assertNull(RouteFaces.whose("TRUE END", cast))
        // Two named, or a family name two share.
        assertNull(RouteFaces.whose("花・澪スキ", cast))
        assertNull(RouteFaces.whose("春野ルート", cast))
    }
}
