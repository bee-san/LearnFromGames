// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import io.github.beesan.lfg.update.InstallReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * LFG's own newer versions, from GitHub's releases. Three steps, each callable alone:
 * [check] asks GitHub (as the app opens, and daily from [io.github.beesan.lfg.update.UpdateWorker]),
 * [download] fetches the newest release's APK for this device into the cache, and [install] asks
 * once more and hands the newest to Android. Installing closes LFG and stops a game being read, so
 * it only ever follows a tap, never the worker. [state] is what the screens show. What is decided
 * on the way is [Updater]'s; this is what Android has a part in.
 */
object Updates {
    private const val TAG = "LfgUpdates"

    /**
     * The one place GitHub is asked: point it at a stand-in server to try the updater out. The list
     * and not "latest", which may be a release whose APKs are still to come.
     */
    private const val RELEASES = "https://api.github.com/repos/bee-san/LearnFromGames/releases?per_page=10"
    private const val PREFS = "updates"

    /** The least Android's question is up for: LFG's pages in front again any sooner are only what was behind it as it opened. */
    private const val QUESTION_MS = 2_000L

    /**
     * A release: its version without the "v", and the link to its APK for this device, or to
     * its page when it has none. With the APK come GitHub's [digest] of it ("sha256:…", null
     * when GitHub gave none) and its [size] in bytes (0 when not given).
     */
    data class Release(val version: String, val url: String, val digest: String? = null, val size: Long = 0) {
        /** Whether [url] is an APK LFG can fetch and install; otherwise it is a page for the browser. */
        val apk: Boolean get() = url.substringBefore('?').endsWith(".apk", ignoreCase = true)
    }

    sealed interface State {
        val release: Release?

        /** Nothing newer than what is installed. */
        data object None : State {
            override val release: Release? get() = null
        }

        /** A newer release that is not here yet: waiting to be fetched, or one with no APK for this device. */
        data class Available(override val release: Release) : State

        /** Being fetched; [progress] goes from 0 to 1. [instead] when Install was tapped for an older one. */
        data class Downloading(override val release: Release, val progress: Float, val instead: Boolean = false) : State

        /**
         * Fetched and checked: [file] waits for a tap on Install. [newest] is a later release that is
         * not here yet: a tap gets that one first, when it can.
         */
        data class Ready(override val release: Release, val file: File, val newest: Release? = null) : State

        /** Install was tapped, and GitHub is asked whether [release] is still the newest. */
        data class Asking(override val release: Release) : State

        /** Handed to Android, which ends LFG when it is done. */
        data class Installing(override val release: Release) : State

        /** Fetching or installing went wrong; [reason] is a few plain words. The browser can still get it. */
        data class Failed(override val release: Release, val reason: String) : State
    }

    /** What [check] found. */
    enum class Checked {
        /** There is a newer release; [state] has it. */
        NEWER,
        UP_TO_DATE,

        /** GitHub could not be reached. */
        OFFLINE,

        /** GitHub answered, but not with a release. */
        FAILED,

        /** A debug build never asks. */
        SKIPPED,
    }

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state

    /** Whether LFG's pages are on a screen: a version other than the one tapped only goes in while they are. */
    @Volatile
    var showing = false

    @Volatile
    private var made: Updater? = null

    /** How long after LFG put a version of itself in its pages are still opened again. */
    private const val REOPEN_MS = 120_000L

    /** Installs given up to begin another: what Android says of them is not about the one going in. */
    private val abandoned: MutableSet<Int> = java.util.Collections.synchronizedSet(HashSet())

    /** Its pages were opened again already, in this run of the app. */
    @Volatile
    private var reopened = false

    /** The version name of the LFG installed. */
    fun installed(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** A debug build never asks GitHub: it is signed with another key, so no release could go over it. */
    private fun asks(context: Context) = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun folder(context: Context) = File(context.cacheDir, "update")

    private fun updater(context: Context): Updater = made ?: synchronized(this) {
        made ?: make(context.applicationContext).also { made = it }
    }

    private fun make(app: Context) = Updater(
        folder(app), notes(app), github, Build.SUPPORTED_ABIS.toList(), installed = { installed(app) }, _state, log = { Log.w(TAG, it) },
    )

    private fun notes(context: Context) = object : Updater.Notes {
        private val prefs = prefs(context)

        override fun text(key: String): String? = prefs.getString(key, null)

        override fun number(key: String): Long = prefs.getLong(key, 0)

        override fun write(values: Map<String, Any?>) = prefs.edit {
            for ((key, value) in values) if (value is Long) putLong(key, value) else putString(key, value as String?)
        }
    }

    private val github = object : Updater.GitHub {
        override fun releases(): String? {
            val connection = URL(RELEASES).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            try {
                if (connection.responseCode != 200) return null
                return connection.inputStream.use { it.readBytes().decodeToString() }
            } finally {
                connection.disconnect()
            }
        }

        override fun fetch(url: String, to: File, progress: (got: Long, length: Long) -> Unit) = fetchTo(url, to, progress)
    }

    /**
     * Looks for a newer release and brings [state] up to date. GitHub is asked at most once a day,
     * or once an hour while an update waits, unless [force] says to ask now ("Check now" in
     * Settings, a tap on Update, and the daily worker).
     */
    suspend fun check(context: Context, force: Boolean = false): Checked = withContext(Dispatchers.IO) {
        if (asks(context)) updater(context).check(force) else Checked.SKIPPED
    }

    /** Fetches the newest release's APK into the cache, unless it is there. False only when it was tried and failed. */
    suspend fun download(context: Context): Boolean = withContext(Dispatchers.IO) { updater(context).download() }

    private fun fetchTo(url: String, to: File, progress: (got: Long, length: Long) -> Unit) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val length = connection.contentLengthLong
            connection.inputStream.use { input ->
                to.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var got = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        got += read
                        progress(got, length)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Hands the newest APK to Android, fetching it first when GitHub has a newer one than was
     * offered ([Updater.toInstall]). Only ever called for a tap: the install ends LFG, and with it
     * the reading of a game. Android asks the person the first time; once LFG has installed itself,
     * later versions go in without a question. What comes of it reaches [InstallReceiver], and from
     * there [installEnded].
     */
    suspend fun install(context: Context): Unit = withContext(Dispatchers.IO) {
        val updater = updater(context)
        val ready = updater.toInstall { showing } ?: return@withContext
        try {
            val installer = context.packageManager.packageInstaller
            // One left behind by a question nobody answered. Android reports each as a failure, which is not this install's.
            for (old in installer.mySessions) {
                abandoned += old.sessionId
                runCatching { installer.abandonSession(old.sessionId) }
            }
            val length = ready.file.length()
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(length)
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            val session = installer.openSession(id)
            try {
                session.openWrite("lfg.apk", 0, length).use { output ->
                    ready.file.inputStream().use { it.copyTo(output, 64 * 1024) }
                    session.fsync(output)
                }
                // Android fills in what happened, so the intent is mutable, and names its receiver, as Android 14 asks of a mutable one.
                val said = PendingIntent.getBroadcast(
                    context, id, Intent(context, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                // Written before Android is told to go ahead: LFG is ended soon after, and this must outlast it.
                prefs(context).edit(commit = true) { putString("installing", ready.release.version) }
                session.commit(said.intentSender)
            } catch (e: Exception) {
                runCatching { session.abandon() }
                throw e
            } finally {
                runCatching { session.close() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "LFG ${ready.release.version} was not installed: $e")
            prefs(context).edit { remove("installing") }
            updater.installStarted = 0
            _state.value = State.Failed(ready.release, "Couldn't install LFG ${ready.release.version}")
            return@withContext
        }
        // Android says nothing of a question left unanswered: the button comes back by itself.
        delay(Updater.INSTALL_MS)
        updater.settle()
    }

    /**
     * LFG's pages are in front again. An install that was going in would have ended LFG by now:
     * Android's question was backed out of, and Android does not say so. The button comes back.
     */
    fun inFront(context: Context) {
        if (_state.value !is State.Installing) return
        val updater = updater(context)
        if (System.currentTimeMillis() - updater.installStarted < QUESTION_MS) return
        updater.installStarted = 0
        updater.settle()
    }

    /**
     * What Android said of an install that did not go through ([PackageInstaller]'s [status] and
     * its own [message], which is kept in the log: it is not words for a person). [session] is the
     * install it speaks of: one [install] gave up itself, to begin again, is not heard.
     */
    fun installEnded(context: Context, status: Int, message: String?, session: Int = -1) {
        if (status == PackageInstaller.STATUS_SUCCESS || abandoned.remove(session)) return
        Log.w(TAG, "Not installed ($status): $message")
        prefs(context).edit { remove("installing") }
        val updater = updater(context)
        updater.installStarted = 0
        val release = _state.value.release ?: updater.rest().release ?: return
        // Backed out of Android's question: the file is still there, and so is the button.
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            updater.settle()
            return
        }
        // A file Android cannot read is fetched again another time.
        if (status == PackageInstaller.STATUS_FAILURE_INVALID) File(folder(context), fileName(release.version)).delete()
        _state.value = State.Failed(release, installProblem(status))
    }

    /** A failed install in a few plain words. */
    fun installProblem(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough space"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Not compatible with this device"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Blocked by Android — allow installing apps from LFG"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Can't install over this build"
        else -> "Couldn't install"
    }

    /**
     * LFG was replaced by another build: what was downloaded is deleted. True when the build
     * now installed is the one [install] asked for, and not one put on from a desk.
     */
    fun updated(context: Context): Boolean {
        val prefs = prefs(context)
        val asked = prefs.getString("installing", null)
        val own = asked != null && !newer(asked, installed(context))
        prefs.edit {
            remove("installing")
            // For the reading service, should it start after this: it is what may open LFG's pages again.
            if (own) putLong("updated", System.currentTimeMillis())
        }
        updater(context).clear()
        return own
    }

    /**
     * Whether LFG has just put a newer version of itself in, and its pages are to be opened again
     * where the person left them: true once. Asked by the reading service as it starts, since only
     * an app with such a service may open a page by itself; with the service off, the notification is all.
     */
    fun reopens(context: Context): Boolean {
        val prefs = prefs(context)
        val asked = prefs.getString("installing", null)
        val at = prefs.getLong("updated", 0)
        if (at != 0L) prefs.edit { remove("updated") }
        val just = (asked != null && !newer(asked, installed(context))) || System.currentTimeMillis() - at in 0..REOPEN_MS
        if (!just || reopened) return false
        reopened = true
        return true
    }

    /** What GitHub's list comes down to: the [release] to go to, and a later one's version when its APKs are still to [come][coming]. */
    data class Answer(val release: Release, val coming: String?)

    /** A finished version's tag: numbers and nothing else, unlike "v0.2.0-beta". */
    private val FINISHED = Regex("v?\\d+(\\.\\d+)*")

    /**
     * The newest release in GitHub's list with an APK for this device, by its number and not by its
     * place in the list; drafts and pre-releases are passed over. When none has one, the newest with
     * the link to its page. Null when there is no release in it.
     */
    fun newest(json: String, abis: List<String>): Answer? {
        val list = Json.parseToJsonElement(json) as? JsonArray ?: return null
        val releases = list.map { it.jsonObject }
            .filterNot { it.says("draft") || it.says("prerelease") }
            .mapNotNull { parse(it, abis) }
            .sortedWith { a, b -> if (newer(a.version, b.version)) -1 else if (newer(b.version, a.version)) 1 else 0 }
        val release = releases.firstOrNull { it.apk } ?: releases.firstOrNull() ?: return null
        return Answer(release, releases.first().version.takeIf { it != release.version })
    }

    private fun JsonObject.says(key: String) = this[key]?.jsonPrimitive?.booleanOrNull == true

    /** One release: with the APK for the first ABI this phone runs, or its page. Null when it is no finished version. */
    private fun parse(release: JsonObject, abis: List<String>): Release? {
        val tag = release["tag_name"]?.jsonPrimitive?.content?.takeIf(FINISHED::matches) ?: return null
        val page = release["html_url"]?.jsonPrimitive?.content ?: return null
        val apks = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { it.name().endsWith(".apk") }
        val apk = abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.name().endsWith("-$abi.apk") } }
        val version = tag.removePrefix("v")
        if (apk == null) return Release(version, page)
        val url = apk["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return Release(version, page)
        return Release(
            version, url,
            digest = apk["digest"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            size = apk["size"]?.jsonPrimitive?.longOrNull ?: 0,
        )
    }

    private fun JsonObject.name() = this["name"]?.jsonPrimitive?.content ?: ""

    /** Whether [latest] is a later version than [installed], number by number: 0.1.10 is after 0.1.9. */
    fun newer(latest: String, installed: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The name a version's APK is kept under. Only what is safe in a file's name is taken from the version. */
    fun fileName(version: String) = "LearnFromGames-" + version.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".apk"

    /** Whether a file of [length] bytes can be all of [release]'s APK: GitHub's size, when it gave one. */
    fun whole(length: Long, release: Release) = length > 0 && (release.size <= 0 || length == release.size)

    /** Of the [names] in the download folder, those to delete: all but the APK to [keep] and its unfinished copy. */
    fun stale(names: List<String>, keep: String?): List<String> = names.filter { keep == null || (it != keep && it != "$keep.part") }

    /**
     * The state with nothing under way: nothing when the [newest] release is no newer than what is
     * [installed], ready when its APK is [here], and otherwise there to be fetched. An older APK that
     * is [here] is still offered until the newest one is; one that GitHub has taken back or changed
     * since is not.
     */
    fun resting(newest: Release?, installed: String, here: State.Ready?): State = when {
        newest == null || !newer(newest.version, installed) -> State.None
        here != null && here.release == newest -> here
        here != null && newest.apk && newer(here.release.version, installed) && newer(newest.version, here.release.version) -> here.copy(newest = newest)
        else -> State.Available(newest)
    }

    /** The release there is to fetch, when [state] has one that is not here. */
    fun toFetch(state: State): Release? = when (state) {
        is State.Available -> state.release.takeIf { it.apk }
        is State.Ready -> state.newest
        else -> null
    }

    /** [file]'s SHA-256, in lower-case hex. */
    fun sha256(file: File): String {
        val sum = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sum.update(buffer, 0, read)
            }
        }
        return sum.digest().joinToString("") { ((it.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    /**
     * Whether [file] is the one GitHub's [digest] ("sha256:…") describes. With no digest, or
     * one of another kind, there is nothing to hold it to: Android still refuses an APK signed
     * with another key.
     */
    fun matches(file: File, digest: String?): Boolean {
        val wanted = digest?.trim()?.takeIf { it.startsWith("sha256:", ignoreCase = true) }?.substringAfter(':')?.trim() ?: return true
        return sha256(file).equals(wanted, ignoreCase = true)
    }
}
