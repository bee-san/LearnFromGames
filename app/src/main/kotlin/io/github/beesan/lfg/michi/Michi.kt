// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import io.github.beesan.lfg.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Settings › Michi: where to send, whether to, with the text of lines or without, and how it went. The address is the
 * device's own and not a profile's. It is kept with the keys, so no backup holds it: a backup someone else made can
 * never have this device send them what is read on it. Nothing here is ever logged.
 */
class Michi(private val app: App) : MichiMemory {
    private val secrets = app.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)
    private val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private val client = MichiClient()

    // Before the status: it may clear what that says.
    private val _links = MutableStateFlow(linkIn(secrets, store))
    val links: StateFlow<MichiLink> = _links
    override val link: MichiLink get() = _links.value

    private val _statuses = MutableStateFlow(
        MichiStatus(store.getLong("sentAt", 0), store.getString("trouble", "").orEmpty(), store.getBoolean("again", false), store.getString("leftOut", "").orEmpty()),
    )
    val statuses: StateFlow<MichiStatus> = _statuses
    override var status: MichiStatus
        get() = _statuses.value
        set(value) {
            store.edit().putLong("sentAt", value.sentAt).putString("trouble", value.trouble).putBoolean("again", value.again).putString("leftOut", value.leftOut).apply()
            _statuses.value = value
        }

    override var sentTo: String
        get() = secrets.getString(SENT_TO, "").orEmpty()
        set(value) = secrets.edit().putString(SENT_TO, value).apply()

    /** How many sends are under way, or waiting for one that is. */
    private val _sending = MutableStateFlow(0)
    val sending: StateFlow<Int> = _sending

    /** What "Test connection" found; [ok] is null while it asks. */
    data class Test(val ok: Boolean?, val said: String) {
        companion object {
            fun of(answer: MichiAnswer): Test = when (answer) {
                is MichiAnswer.Trouble -> Test(false, answer.why)
                is MichiAnswer.Taken -> Test(true, "Michi is there.")
                is MichiAnswer.There -> when {
                    answer.wrong -> Test(false, "Michi is there, but something went wrong with what LFG sent last. ${answer.has}".trim())
                    answer.has.isEmpty() -> Test(true, "Michi is there. It has nothing from LFG yet.")
                    else -> Test(true, "Michi is there. From LFG so far: ${answer.has}")
                }
            }
        }
    }

    private val _tested = MutableStateFlow<Test?>(null)
    val tested: StateFlow<Test?> = _tested

    private val sync by lazy {
        MichiSync(
            this, app.database.michi(), app.packageName, { app.settings.prefs.value.appsInReadingTime },
            send = { link, body -> client.send(link.address, body) },
            check = { link -> client.check(link.address) },
        )
    }

    /** When something was last read, and when sending it was last put off, by the clock that runs on in sleep. */
    @Volatile
    private var lastNews = NEVER

    @Volatile
    private var lastPutOff = NEVER

    /** As the app starts: the work that waits is as the switch has it. */
    fun start() = MichiWorker.schedule(app, link.on)

    /**
     * A line was read or a card made. Sending it is Android's to do in ten minutes, and is put off again while more
     * comes, so it goes once reading has ended, also when the handheld is put to sleep right after. Called behind each
     * line, it asks Android only every few minutes.
     */
    fun onNews() {
        val now = SystemClock.elapsedRealtime()
        lastNews = now
        if (!link.on || now - lastPutOff < PUT_OFF_MS) return
        lastPutOff = now
        app.scope.launch { MichiWorker.later(app) }
    }

    private fun reading() = SystemClock.elapsedRealtime() - lastNews < READING_MS

    /** Sends what is new; [asked] is "Send now". */
    suspend fun send(asked: Boolean): MichiSync.Result {
        _sending.update { it + 1 }
        try {
            return sync.run(asked, ::reading)
        } finally {
            _sending.update { it - 1 }
        }
    }

    fun sendNow() {
        // What Michi had before this.
        _tested.value = null
        app.scope.launch { if (send(asked = true) == MichiSync.Result.LATER) MichiWorker.later(app) }
    }

    /** Everything counts as new again, for a Michi that lost what it had. */
    fun sendAll() {
        sentTo = ""
        sendNow()
    }

    fun test() {
        val asked = link
        if (!asked.ready) return
        _tested.value = Test(null, "Asking Michi…")
        app.scope.launch(Dispatchers.IO) {
            val answer = client.check(asked.address)
            // Not what the new address would say.
            if (link.address != asked.address) return@launch
            _tested.value = Test.of(answer)
        }
    }

    /** Keeps another [address], as [MichiAddress] wrote it. Everything is new to the Michi there. */
    fun save(address: String) {
        sentTo = ""
        status = MichiStatus()
        set(link.copy(address = address))
    }

    fun switch(on: Boolean) {
        // Whatever stood in the way may be gone.
        status = status.copy(trouble = "", again = false)
        set(link.copy(on = on && link.ready))
    }

    /** Whether the text of lines goes too. On, the lines Michi has without theirs go once more. */
    fun switchText(on: Boolean) {
        status = status.copy(trouble = "", again = false)
        set(link.copy(text = on && link.ready))
    }

    private fun set(next: MichiLink) {
        secrets.edit().putString(ADDRESS, next.address).putBoolean(ON, next.on).putBoolean(TEXT, next.text).apply()
        _links.value = next
        _tested.value = null
        MichiWorker.schedule(app, next.on)
        if (next.on) MichiWorker.soon(app)
    }

    companion object {
        private const val SECRETS = "secrets"
        private const val STORE = "michi"
        private const val ADDRESS = "michiAddress"

        /** The key v0.1.28 asked for. */
        private const val OLD_KEY = "michiKey"
        private const val ON = "michiOn"
        private const val TEXT = "michiText"
        private const val SENT_TO = "michiSentTo"

        /** Long before the device started. */
        private const val NEVER = Long.MIN_VALUE / 2

        /** How often reading puts sending off: well under the ten minutes it is put off by. */
        private const val PUT_OFF_MS = 4 * 60_000L

        /** With something read this lately, sending waits. */
        private const val READING_MS = 2 * 60_000L

        /**
         * The address and the switches as they were left. v0.1.28 kept a key with them: that is forgotten, and with it
         * what went wrong last, which may be about the key and would keep sending stopped.
         */
        internal fun linkIn(secrets: SharedPreferences, store: SharedPreferences): MichiLink {
            if (secrets.contains(OLD_KEY)) {
                store.edit().remove("trouble").remove("again").apply()
                secrets.edit().remove(OLD_KEY).apply()
            }
            return MichiLink(secrets.getString(ADDRESS, "").orEmpty(), secrets.getBoolean(ON, false), secrets.getBoolean(TEXT, false))
        }

        /** The database was replaced by a backup's, whose notes of what was sent say nothing of this device's Michi. Written before it returns: LFG ends straight after. */
        fun onRestored(context: Context) {
            context.getSharedPreferences(SECRETS, Context.MODE_PRIVATE).edit().remove(SENT_TO).commit()
        }
    }
}
