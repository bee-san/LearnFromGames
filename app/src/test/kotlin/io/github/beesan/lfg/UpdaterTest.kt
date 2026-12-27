// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.Updater
import io.github.beesan.lfg.core.Updates
import io.github.beesan.lfg.core.Updates.Checked
import io.github.beesan.lfg.core.Updates.State
import io.github.beesan.lfg.ui.updateBanner
import io.github.beesan.lfg.ui.updateNote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The updater against a stand-in for GitHub, hour by hour. */
class UpdaterTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** A release on the stand-in: [files] false while its APKs are still to come, [bytes] what its APK holds. */
    private data class Out(val version: String, val files: Boolean = true, val flag: String = "", val bytes: String = "APK of $version", val digestOf: String = bytes)

    private inner class GitHub : Updater.GitHub {
        val out = mutableListOf<Out>()
        var reached = true
        var refuses = false
        var fetches = true

        /** Runs as the list is asked for: a question that takes its time. */
        var onAsk = {}
        var asked = 0
        val fetched = mutableListOf<String>()

        fun release(vararg versions: String) = versions.forEach { out.add(0, Out(it)) }

        override fun releases(): String? {
            onAsk()
            if (!reached) throw IOException("Unable to resolve host")
            asked++
            if (refuses) return null
            return out.joinToString(",", "[", "]") { r ->
                val assets = if (!r.files) "" else listOf("arm64-v8a", "x86_64").joinToString(",") { abi ->
                    """{"name": "LearnFromGames-v${r.version}-$abi.apk", "size": ${r.bytes.length}, "digest": "sha256:${digest(r.digestOf)}",
                        "browser_download_url": "https://github.com/${r.version}/$abi.apk"}"""
                }
                """{"tag_name": "v${r.version}", "html_url": "https://github.com/page/${r.version}", ${r.flag} "assets": [$assets]}"""
            }
        }

        override fun fetch(url: String, to: File, progress: (Long, Long) -> Unit) {
            fetched += url.removePrefix("https://github.com/")
            if (!reached || !fetches) throw IOException("Unable to resolve host")
            val bytes = out.first { it.version == url.split("/")[3] }.bytes.toByteArray()
            to.writeBytes(bytes)
            progress(bytes.size / 2L, bytes.size.toLong())
            progress(bytes.size.toLong(), bytes.size.toLong())
        }
    }

    private fun digest(text: String) = Updates.sha256(File.createTempFile("lfg", null).apply { deleteOnExit(); writeText(text) })

    private val github = GitHub()
    private val kept = HashMap<String, Any?>()
    private val notes = object : Updater.Notes {
        override fun text(key: String) = kept[key] as String?
        override fun number(key: String) = kept[key] as Long? ?: 0
        override fun write(values: Map<String, Any?>) = kept.putAll(values)
    }
    private var now = 1_800_000_000_000L
    private var installed = "0.1.27"
    private val state = MutableStateFlow<State>(State.None)
    private val folder by lazy { File(temp.root, "update") }
    private val updater by lazy { updater(github) }

    private fun updater(github: Updater.GitHub) = Updater(folder, notes, github, listOf("arm64-v8a"), { installed }, state, { now })

    private fun hours(n: Int) {
        now += n * 60 * 60 * 1000L
    }

    private val files get() = folder.list().orEmpty().toList().sorted()

    /** The app is opened, and what it finds is fetched behind it. */
    private fun open() = runBlocking { updater.check(false).also { if (Updates.toFetch(state.value) != null) updater.download() } }

    /** The version a tap on Install puts in, or null for none, held to the bytes GitHub has for it. */
    private fun tap(goOn: Boolean = true): String? = runBlocking {
        updater.toInstall { goOn }?.also { assertEquals("APK of ${it.release.version}", it.file.readText()) }?.release?.version
    }

    /** What happened on 27 December 2026: 0.1.28 was here, 0.1.29 and 0.1.30 came out, and Install put 0.1.28 in. */
    @Test
    fun `a tap puts in the newest and not the one that waited`() {
        github.release("0.1.27", "0.1.28")
        open()
        assertEquals("0.1.28", (state.value as State.Ready).release.version)
        hours(5)
        github.release("0.1.29", "0.1.30")
        assertEquals("0.1.30", tap())
        assertTrue(state.value is State.Installing)
        // The one in between is never fetched, and the old one is gone.
        assertEquals(listOf("0.1.28/arm64-v8a.apk", "0.1.30/arm64-v8a.apk"), github.fetched)
        assertEquals(listOf("LearnFromGames-0.1.30.apk"), files)
    }

    @Test
    fun `many versions behind goes to the newest at once`() {
        installed = "0.1.9"
        github.release("0.1.9", "0.1.10", "0.1.11", "0.1.27", "0.1.30")
        open()
        assertEquals("0.1.30", tap())
        assertEquals(listOf("0.1.30/arm64-v8a.apk"), github.fetched)
    }

    @Test
    fun `the screen says that a newer one is fetched instead`() {
        github.release("0.1.28")
        open()
        github.release("0.1.30")
        val seen = mutableListOf<String?>()
        github.onAsk = { seen += updateBanner(state.value)?.first }
        val fetching = object : Updater.GitHub by github {
            override fun fetch(url: String, to: File, progress: (Long, Long) -> Unit) = github.fetch(url, to) { got, length ->
                progress(got, length)
                seen += updateBanner(state.value)?.first
                seen += updateNote(state.value, null, false)
            }
        }
        assertEquals("0.1.30", runBlocking { updater(fetching).toInstall() }?.release?.version)
        assertEquals(
            listOf(
                "Checking for a newer LFG…",
                "LFG 0.1.30 is out. Downloading it instead…", "LFG 0.1.30 is out. Downloading it instead… 46%",
                "LFG 0.1.30 is out. Downloading it instead…", "LFG 0.1.30 is out. Downloading it instead… 100%",
            ),
            seen,
        )
        assertEquals("Installing LFG 0.1.30…" to "", updateBanner(state.value))
    }

    @Test
    fun `with no internet the one that is here goes in`() {
        github.release("0.1.28")
        open()
        hours(30)
        github.release("0.1.30")
        github.reached = false
        assertEquals("0.1.28", tap())
        assertEquals(listOf("0.1.28/arm64-v8a.apk"), github.fetched)
    }

    @Test
    fun `a GitHub that never answers doesn't hold the tap up`() {
        github.release("0.1.28")
        open()
        github.onAsk = { Thread.sleep(60_000) }
        val began = System.nanoTime()
        assertEquals("0.1.28", tap())
        assertTrue((System.nanoTime() - began) / 1_000_000 in Updater.TAP_MS..Updater.TAP_MS + 5_000)
    }

    @Test
    fun `a GitHub that refuses to answer leaves the one that is here`() {
        github.release("0.1.28")
        open()
        github.release("0.1.30")
        github.refuses = true
        assertEquals("0.1.28", tap())
    }

    @Test
    fun `when the newer one can't be fetched the one that is here goes in`() {
        github.release("0.1.28")
        open()
        github.release("0.1.30")
        github.fetches = false
        assertEquals("0.1.28", tap())
        assertEquals(listOf("LearnFromGames-0.1.28.apk"), files)
    }

    @Test
    fun `a newer one that isn't what GitHub describes never goes in`() {
        github.release("0.1.28")
        open()
        github.out.add(0, Out("0.1.30", bytes = "APK of 0.1.3X", digestOf = "APK of 0.1.30"))
        assertEquals("0.1.28", tap())
        assertEquals(listOf("LearnFromGames-0.1.28.apk"), files)
        // With nothing older here it is said, and nothing is left behind.
        updater.clear()
        updater.installStarted = 0
        state.value = State.None
        open()
        assertEquals(State.Failed::class, state.value::class)
        assertEquals(emptyList<String>(), files)
    }

    @Test
    fun `an APK damaged since it was fetched is fetched again`() {
        github.release("0.1.28")
        open()
        File(folder, "LearnFromGames-0.1.28.apk").writeText("APK of 0.1.2X")
        assertEquals("0.1.28", tap())
        assertEquals(2, github.fetched.size)
        // With no internet there is nothing to put in.
        updater.installStarted = 0
        state.value = updater.rest()
        File(folder, "LearnFromGames-0.1.28.apk").writeText("APK of 0.1.2X")
        github.reached = false
        assertNull(tap())
        assertEquals(State.Failed::class, state.value::class)
    }

    @Test
    fun `an APK Android cleared from the cache is fetched again`() {
        github.release("0.1.28")
        open()
        folder.deleteRecursively()
        assertEquals("0.1.28", tap())
    }

    @Test
    fun `a release whose files are still to come is passed over`() {
        github.release("0.1.28")
        open()
        github.out.add(0, Out("0.1.31", files = false))
        assertEquals("0.1.28", tap())
        updater.installStarted = 0
        updater.settle()
        // The newest that has its files, when more came out.
        github.out.add(1, Out("0.1.30"))
        assertEquals("0.1.30", tap())
        // Installed, 0.1.31 is asked after within the hour, and there once its files are.
        updater.clear()
        installed = "0.1.30"
        state.value = State.None
        hours(1)
        assertEquals(Checked.UP_TO_DATE, open())
        github.out[0] = Out("0.1.31")
        hours(1)
        assertEquals(Checked.NEWER, open())
        assertEquals("0.1.31", tap())
    }

    @Test
    fun `drafts and pre-releases are never offered`() {
        github.release("0.1.27")
        github.out.add(0, Out("0.1.31", flag = "\"draft\": true,"))
        github.out.add(0, Out("0.1.32", flag = "\"draft\": false, \"prerelease\": true,"))
        github.out.add(0, Out("0.1.33-beta"))
        assertEquals(Checked.UP_TO_DATE, open())
        assertEquals(State.None, state.value)
        github.release("0.1.28")
        hours(24)
        open()
        assertEquals("0.1.28", tap())
    }

    @Test
    fun `an older release published late doesn't go before the newest`() {
        github.release("0.1.30", "0.1.9")
        open()
        assertEquals("0.1.30", tap())
    }

    @Test
    fun `a release taken back isn't put in`() {
        github.release("0.1.27", "0.1.28", "0.1.29")
        open()
        github.out.removeAt(0)
        assertEquals("0.1.28", tap())
        updater.installStarted = 0
        github.out.removeAt(0)
        state.value = updater.rest()
        assertNull(tap())
        assertEquals(State.None, state.value)
        assertEquals(emptyList<String>(), files)
    }

    @Test
    fun `GitHub is asked once a day, and once an hour while an update waits`() {
        github.release("0.1.27")
        repeat(20) { open() }
        hours(23)
        open()
        assertEquals(1, github.asked)
        hours(1)
        github.release("0.1.28")
        repeat(20) { open() }
        assertEquals(2, github.asked)
        assertEquals("LFG 0.1.28 is ready" to "Install", updateBanner(state.value))
        // An hour on, the app opened again finds the next one and fetches it in the old one's place.
        github.release("0.1.29", "0.1.30")
        hours(1)
        repeat(20) { open() }
        assertEquals(3, github.asked)
        assertEquals("LFG 0.1.30 is ready" to "Install", updateBanner(state.value))
        assertEquals(listOf("LearnFromGames-0.1.30.apk"), files)
    }

    @Test
    fun `a refusal isn't answered with more questions`() {
        github.refuses = true
        repeat(20) { open() }
        assertEquals(1, github.asked)
        hours(1)
        github.refuses = false
        github.release("0.1.28")
        assertEquals(Checked.NEWER, open())
    }

    @Test
    fun `a clock that was ahead doesn't keep GitHub from being asked`() {
        github.release("0.1.27")
        open()
        hours(-24 * 300)
        github.release("0.1.28")
        assertEquals(Checked.NEWER, open())
    }

    @Test
    fun `the older one is still offered until the newer one is here`() {
        github.release("0.1.28")
        open()
        hours(1)
        github.release("0.1.30")
        github.fetches = false
        open()
        val ready = state.value as State.Ready
        assertEquals("0.1.28" to "0.1.30", ready.release.version to ready.newest?.version)
        assertEquals("LFG 0.1.30 is out" to "Install", updateBanner(ready))
        github.reached = false
        assertEquals("0.1.28", tap())
        updater.installStarted = 0
        updater.settle()
        github.reached = true
        github.fetches = true
        assertEquals("0.1.30", tap())
    }

    @Test
    fun `a version other than the one tapped waits when LFG's pages were left`() {
        github.release("0.1.28")
        open()
        github.release("0.1.30")
        assertNull(tap(goOn = false))
        assertEquals("LFG 0.1.30 is ready" to "Install", updateBanner(state.value))
        // The one that was tapped goes in all the same.
        assertEquals("0.1.30", tap(goOn = false))
    }

    @Test
    fun `nothing goes in without a tap, nor twice for two`() {
        github.release("0.1.28")
        repeat(5) { hours(24); open() }
        assertTrue(state.value is State.Ready)
        assertEquals("0.1.28", tap())
        assertNull(tap())
        // Neither the worker nor a look takes the install back while Android is at it.
        open()
        runBlocking { updater.download() }
        assertTrue(state.value is State.Installing)
    }

    @Test
    fun `what the updater before this one noted is still understood`() {
        kept.putAll(mapOf("checked" to now, "version" to "0.1.28", "url" to "https://github.com/0.1.28/arm64-v8a.apk", "digest" to null, "size" to 0L))
        github.release("0.1.28")
        assertEquals(Checked.NEWER, open())
        assertEquals(0, github.asked)
        assertEquals("0.1.28", tap())
        updater.clear()
        assertFalse(kept.filterValues { it != null }.keys.any { it.startsWith("here") })
        assertEquals(emptyList<String>(), files)
    }
}
