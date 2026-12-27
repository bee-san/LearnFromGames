// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import io.github.beesan.lfg.core.Updates.Checked
import io.github.beesan.lfg.core.Updates.Release
import io.github.beesan.lfg.core.Updates.State
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the updater decides and keeps, with nothing of Android in it: [Updates] hands it GitHub, the
 * folder downloads go to and the clock, so `UpdaterTest` can play days of releases against it.
 *
 * LFG goes straight to the newest release, whatever came out in between. What GitHub said is kept,
 * and may be hours old when Install is tapped, so [toInstall] asks again first. An APK already here
 * stays until a newer one is here whole: with no internet it is still there to install.
 */
internal class Updater(
    private val folder: File,
    private val notes: Notes,
    private val github: GitHub,
    private val abis: List<String>,
    private val installed: () -> String,
    private val state: MutableStateFlow<State>,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    interface GitHub {
        /** The list of releases as GitHub sends it, or null when it answered with something else. Throws when it cannot be reached. */
        fun releases(): String?

        /** Writes what is at [url] to [to], saying how much came of how much (-1 when not known). Throws when it did not come. */
        fun fetch(url: String, to: File, progress: (got: Long, length: Long) -> Unit)
    }

    /** What is remembered from one run of the app to the next. */
    interface Notes {
        fun text(key: String): String?
        fun number(key: String): Long

        /** Writes all of [values] at once; a null takes its key out. */
        fun write(values: Map<String, Any?>)
    }

    /** Held while a download runs, so the worker and the app never fetch the same file twice at once. */
    private val lock = Mutex()

    /** A tap on Install is being answered: nothing else changes [state] meanwhile, and a second tap does nothing. */
    private val answering = AtomicBoolean(false)

    /** When Android was last handed an APK. */
    @Volatile
    var installStarted = 0L

    /** Questions to GitHub. Of its own, so one that hangs (a network with no way out) can be left behind. */
    private val asking = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Whether Android has an APK of ours and may still be putting it in. */
    private val handedOver: Boolean get() = state.value is State.Installing && now() - installStarted in 0 until INSTALL_MS

    /**
     * Looks for a newer release and brings [state] up to date. GitHub is asked at most once a day, or
     * once an hour while an update waits, since a newer one may have come out; [force] asks now.
     */
    suspend fun check(force: Boolean): Checked {
        val problem = if (force || due()) ask(LOOK_MS) else null
        settle()
        return if (state.value !is State.None) Checked.NEWER else problem ?: Checked.UP_TO_DATE
    }

    private fun due(): Boolean {
        // A time still to come was noted by a clock that was wrong (a handheld after a flat battery): it counts as long ago.
        fun past(key: String, wait: Long) = now() - notes.number(key) !in 0 until wait
        val own = installed()
        val waits = listOf(notes.text("version"), notes.text("coming")).any { it != null && Updates.newer(it, own) }
        return past("checked", if (waits) HOUR_MS else DAY_MS) && past("refused", HOUR_MS)
    }

    /** Asks GitHub for its releases and notes the newest. What went wrong, or null when it answered. */
    private suspend fun ask(patience: Long): Checked? {
        try {
            val question = asking.async { runCatching { github.releases() } }
            val said = withTimeoutOrNull(patience) { question.await() }
            if (said == null) {
                question.cancel()
                throw IOException("no answer in $patience ms")
            }
            val answer = said.getOrThrow()?.let { Updates.newest(it, abis) }
            if (answer == null) {
                // Its limit for this address is used up, say. Asking at every start would only keep it so.
                notes.write(mapOf("refused" to now()))
                return Checked.FAILED
            }
            val (release, coming) = answer
            notes.write(
                mapOf(
                    "checked" to now(), "refused" to null, "coming" to coming,
                    "version" to release.version, "url" to release.url, "digest" to release.digest, "size" to release.size,
                ),
            )
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("No word of a newer release: $e")
            return if (e is IOException) Checked.OFFLINE else Checked.FAILED
        }
    }

    /** The release GitHub last told of, newer than what is installed or not. */
    private fun known(): Release? {
        val version = notes.text("version") ?: return null
        val url = notes.text("url") ?: return null
        return Release(version, url, notes.text("digest"), notes.number("size"))
    }

    /** The APK in the folder, held to what GitHub said of it when it was fetched. */
    private fun here(): State.Ready? {
        val version = notes.text("hereVersion") ?: return null
        val release = Release(version, notes.text("hereUrl") ?: return null, notes.text("hereDigest"), notes.number("hereSize"))
        val file = File(folder, Updates.fileName(version))
        return State.Ready(release, file).takeIf { file.isFile && Updates.whole(file.length(), release) }
    }

    /** [state] with nothing under way. A download is left alone, and so are a tap being answered and an install just begun. */
    fun settle() {
        if (!lock.isLocked && !answering.get() && !handedOver) state.value = rest()
    }

    /** The state from what GitHub last said and what the folder holds; downloads no longer wanted are deleted on the way. */
    fun rest(): State {
        val resting = Updates.resting(known(), installed(), here())
        tidy((resting as? State.Ready)?.file)
        return resting
    }

    private fun tidy(keep: File?) {
        for (name in Updates.stale(folder.list()?.toList().orEmpty(), keep?.name)) File(folder, name).delete()
    }

    /** Fetches the newest release's APK, unless it is here. False only when it was tried and failed, so trying again is worth it. */
    suspend fun download(): Boolean = lock.withLock {
        if (answering.get() || handedOver) return@withLock true
        val resting = rest()
        state.value = resting
        val wanted = Updates.toFetch(resting) ?: return@withLock true
        fetch(wanted, instead = false)
    }

    /**
     * Fetches [release]'s APK. It is written beside its final name, and takes that name and the older
     * APK's place once it is complete and matches GitHub's digest. When that fails an older APK is
     * still here, and [state] offers it. [instead] says that the tap was on another version.
     */
    private suspend fun fetch(release: Release, instead: Boolean): Boolean {
        val file = File(folder, Updates.fileName(release.version))
        val part = File(folder, file.name + ".part")
        state.value = State.Downloading(release, 0f, instead)
        val job = currentCoroutineContext()
        try {
            folder.mkdirs()
            var shown = 0
            github.fetch(release.url, part) { got, length ->
                // Stopped by WorkManager, as when the network goes: no more is read.
                job.ensureActive()
                val total = if (length > 0) length else release.size
                val percent = if (total > 0) (got * 100 / total).toInt().coerceIn(0, 100) else 0
                if (percent != shown) {
                    shown = percent
                    state.value = State.Downloading(release, percent / 100f, instead)
                }
            }
            if (!Updates.whole(part.length(), release) || !Updates.matches(part, release.digest)) throw IOException("The file is not the one GitHub describes")
            if (!part.renameTo(file)) throw IOException("The file could not be renamed")
            notes.write(mapOf("hereVersion" to release.version, "hereUrl" to release.url, "hereDigest" to release.digest, "hereSize" to release.size))
            tidy(file)
            state.value = State.Ready(release, file)
            return true
        } catch (e: CancellationException) {
            part.delete()
            state.value = rest()
            throw e
        } catch (e: Exception) {
            log("LFG ${release.version} was not fetched: $e")
            part.delete()
            state.value = rest() as? State.Ready ?: State.Failed(release, "Couldn't download LFG ${release.version}")
            return false
        }
    }

    /**
     * The APK a tap on Install puts in, with [state] already saying so. GitHub is asked once more
     * first: a release newer than the one offered is fetched and goes in instead. Without an answer
     * in a few seconds, or when the newer one can't be fetched, it is the APK that is here.
     *
     * Fetching takes a while. When another version than the one here has come and [goOn] says no (the
     * person has left LFG's pages, for a game perhaps), it is left ready for a tap of its own. Null
     * when there is nothing to hand to Android; [state] says why.
     */
    suspend fun toInstall(goOn: () -> Boolean = { true }): State.Ready? {
        val offered = state.value as? State.Ready ?: return null
        if (!answering.compareAndSet(false, true)) return null
        try {
            val tapped = offered.newest ?: offered.release
            state.value = State.Asking(tapped)
            val answered = ask(TAP_MS) == null
            return lock.withLock {
                var resting = rest()
                // Fetched days ago, perhaps: what was damaged since is not handed over.
                if (resting is State.Ready && !Updates.matches(resting.file, resting.release.digest)) {
                    log("LFG ${resting.release.version}'s APK is damaged")
                    resting.file.delete()
                    resting = rest()
                }
                state.value = resting
                val wanted = Updates.toFetch(resting)
                // With no answer there is no internet to fetch it over either: the one here goes in at once.
                if (wanted != null && (answered || resting !is State.Ready)) fetch(wanted, instead = wanted.version != tapped.version)
                val ready = state.value as? State.Ready ?: return@withLock null
                if (ready.release.version != offered.release.version && !goOn()) return@withLock null
                installStarted = now()
                state.value = State.Installing(ready.release)
                ready
            }
        } catch (e: CancellationException) {
            state.value = rest()
            throw e
        } finally {
            answering.set(false)
        }
    }

    /** Android has put a build in: what was downloaded has done its work. */
    fun clear() {
        tidy(null)
        notes.write(listOf("hereVersion", "hereUrl", "hereDigest", "hereSize").associateWith { null })
    }

    companion object {
        const val HOUR_MS = 60 * 60 * 1000L
        const val DAY_MS = 24 * HOUR_MS

        /** How long GitHub may take to answer the daily look, and a tap on Install, which someone is waiting for. */
        private const val LOOK_MS = 20_000L
        const val TAP_MS = 5_000L

        /** How long "installing" is believed with no word from Android: its question left unanswered would otherwise hold the button for good. */
        const val INSTALL_MS = 60_000L
    }
}
