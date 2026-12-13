// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

// Every guide here is made up; nothing is copied from VN-Guide.
class GuideLibraryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeFetch(val files: MutableMap<String, String>) : GuideFetch {
        val asked = mutableListOf<String>()
        var offline = false

        override fun get(url: String): String {
            asked += url
            if (offline) throw IOException("offline")
            return files[url] ?: throw GuideMissing(url)
        }
    }

    private val raw = GuideLibrary.RAW

    private fun files() = mutableMapOf(
        raw + "games.json" to """{"v10":{"slug":"old-one","has_guide":true,"title":"Old One"}}""",
        GuideLibrary.TREE to """{"truncated":false,"tree":[
            {"path":"old-one/catalog.json","type":"blob"},{"path":"old-one/guide.json","type":"blob"},
            {"path":"new-one/catalog.json","type":"blob"},{"path":"new-one/guide.json","type":"blob"}]}""",
        raw + "new-one/catalog.json" to """{"vndb_id":"v20","title":"New One","alttitle":"新しい"}""",
        raw + "new-one/guide.json" to """{"title":"New One","routes":[{"id":"a","title":"A","reviewed":true}]}""",
        raw + "new-one/route_a.json" to """[{"simpleJp":"はじめる"}]""",
    )

    @Test
    fun listsTheOlderAndNewerGamesAndKeepsThem() {
        val fetch = FakeFetch(files())
        var now = 1_000_000L
        val library = GuideLibrary(folder.root, fetch) { now }
        assertEquals(listOf("v20" to "new-one", "v10" to "old-one"), library.catalogue().map { it.vndbId to it.slug })
        // Kept: not fetched again within the day, and still there offline after it.
        fetch.asked.clear()
        library.catalogue()
        assertEquals(emptyList<String>(), fetch.asked)
        now += GuideLibrary.REFRESH_MS + 1
        fetch.offline = true
        assertEquals(2, library.catalogue().size)
    }

    @Test
    fun aGuideWorksOfflineOnceFetched() {
        val fetch = FakeFetch(files())
        val library = GuideLibrary(folder.root, fetch)
        assertEquals("New One", library.guide("new-one").title)
        assertEquals(listOf("はじめる"), library.steps("new-one", "a").map { it.text })
        fetch.offline = true
        assertEquals("New One", library.guide("new-one", refresh = true).title)
        assertThrows(IOException::class.java) { library.guide("old-one") }
    }

    @Test
    fun everyGuideIsKeptForOffline() {
        val fetch = FakeFetch(files())
        val library = GuideLibrary(folder.root, fetch)
        // new-one's guide and its route; old-one has no guide to fetch.
        assertEquals(2, library.keepAll())
        assertEquals(0, library.keepAll())
        fetch.asked.clear()
        fetch.offline = true
        assertEquals(listOf("はじめる"), library.steps("new-one", "a").map { it.text })
    }

    @Test
    fun guidesCopiedOverUsbAreTakenIn() {
        val from = folder.newFolder("import")
        java.io.File(from, "catalogue.json").writeText("""[{"slug":"new-one","vndb":"v20","title":"New One","alttitle":""}]""")
        java.io.File(from, "new-one").mkdirs()
        java.io.File(from, "new-one/guide.json").writeText("""{"title":"New One","routes":[{"id":"a","title":"A","reviewed":true}]}""")
        java.io.File(from, "new-one/route_a.json").writeText("""[{"simpleJp":"はじめる"}]""")
        java.io.File(from, "new-one/route_b.json").writeText("not a route")
        val fetch = FakeFetch(mutableMapOf()).apply { offline = true }
        val library = GuideLibrary(folder.newFolder("kept"), fetch)
        // Made before the copies kept below: passed over when it can't be emptied.
        from.walk().forEach { it.setLastModified(System.currentTimeMillis() - 60_000) }
        val again = folder.newFolder("again")
        from.copyRecursively(again, overwrite = true)
        again.walk().forEach { it.setLastModified(System.currentTimeMillis() - 60_000) }
        assertEquals(3, library.importFrom(from))
        assertEquals(0, library.importFrom(again))
        assertEquals(listOf("new-one"), library.catalogue().map { it.slug })
        assertEquals(listOf("はじめる"), library.steps("new-one", "a").map { it.text })
        assertEquals(false, from.exists())
    }

    @Test
    fun aFolderNamedInJapaneseIsEscaped() {
        assertEquals(GuideLibrary.RAW + "%E5%87%8D%E4%BA%AC/guide.json", GuideLibrary.raw("凍京", "guide.json"))
        assertEquals(GuideLibrary.RAW + "new-one/guide.json", GuideLibrary.raw("new-one", "guide.json"))
    }

    @Test
    fun keepingEveryGuideOfflineSaysSoToTryAgain() {
        val fetch = FakeFetch(files())
        val library = GuideLibrary(folder.root, fetch)
        library.catalogue()
        fetch.offline = true
        assertThrows(IOException::class.java) { library.keepAll() }
    }

    @Test
    fun aRouteChangedUpstreamHasAnotherFingerprint() {
        val one = listOf(GuideStep("はじめる", StepKind.CHOICE))
        assertEquals(GuideLibrary.fingerprint(one), GuideLibrary.fingerprint(one.toList()))
        assert(GuideLibrary.fingerprint(one) != GuideLibrary.fingerprint(one + GuideStep("セーブ", StepKind.SAVE)))
    }
}
