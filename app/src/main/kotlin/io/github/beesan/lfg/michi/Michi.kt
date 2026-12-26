// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import android.content.Context
import android.os.SystemClock
import io.github.beesan.lfg.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Settings › Michi: where to send, whether to, and how it went. The address and the key are the device's own and not a
 * profile's. They are kept with the other keys, so no backup holds them: one put back on another device, or a backup
 * someone else made, can never send this device's key anywhere. Nothing here is ever logged.
 */
class Michi(private val app: App) : MichiMemory {
    private val secrets = app.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)
    private val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private val client = MichiClient()

    private val _links = MutableStateFlow(
        MichiLink(secrets.getString(ADDRESS, "").orEmpty(), secrets.getString(KEY, "").orEmpty(), secrets.getBoolean(ON, false)),
    )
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
    data class Test(val ok: Boolean?, val said: String)

    private val _tested = MutableStateFlow<Test?>(null)
    val tested: StateFlow<Test?> = _tested

    private val sync by lazy {
        MichiSync(
            this, app.database.michi(), app.packageName, { app.settings.prefs.value.appsInReadingTime },
            send = { link, body -> client.send(link.address, link.key, body) },
            check = { link -> client.check(link.address, link.key) },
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
        app.scope.launch { if (send(asked = true) == MichiSync.Result.LATER) MichiWorker.later(app) }
    }

    fun test() {
        val asked = link
        if (!asked.ready) return
        _tested.value = Test(null, "Asking Michi…")
        app.scope.launch(Dispatchers.IO) {
            val answer = client.check(asked.address, asked.key)
            // Not what the new address or key would say.
            if (link.address != asked.address || link.key != asked.key) return@launch
            _tested.value = if (answer is MichiAnswer.Trouble) Test(false, answer.why) else Test(true, "Michi is there, and accepts the key")
        }
    }

    /**
     * Keeps [address], as [MichiAddress] wrote it, and [typedKey]; blank keeps the key there is, but only for the same
     * address. Everything counts as new again after it, which also fills a Michi that lost what it had.
     */
    fun save(address: String, typedKey: String) {
        val key = typedKey.trim().ifEmpty { if (address == link.address) link.key else "" }
        val sameMichi = address == link.address
        sentTo = ""
        status = if (sameMichi) status.copy(trouble = "", again = false, leftOut = "") else MichiStatus()
        set(MichiLink(address, key, link.on && key.isNotEmpty()))
    }

    fun removeKey() = set(MichiLink(link.address))

    fun switch(on: Boolean) {
        // Whatever stood in the way may be gone.
        status = status.copy(trouble = "", again = false)
        set(MichiLink(link.address, link.key, on && link.ready))
    }

    private fun set(next: MichiLink) {
        secrets.edit().putString(ADDRESS, next.address).putString(KEY, next.key).putBoolean(ON, next.on).apply()
        _links.value = next
        _tested.value = null
        MichiWorker.schedule(app, next.on)
        if (next.on) MichiWorker.soon(app)
    }

    companion object {
        private const val SECRETS = "secrets"
        private const val STORE = "michi"
        private const val ADDRESS = "michiAddress"
        private const val KEY = "michiKey"
        private const val ON = "michiOn"
        private const val SENT_TO = "michiSentTo"

        /** Long before the device started. */
        private const val NEVER = Long.MIN_VALUE / 2

        /** How often reading puts sending off: well under the ten minutes it is put off by. */
        private const val PUT_OFF_MS = 4 * 60_000L

        /** With something read this lately, sending waits. */
        private const val READING_MS = 2 * 60_000L

        /** The database was replaced by a backup's, whose notes of what was sent say nothing of this device's Michi. Written before it returns: LFG ends straight after. */
        fun onRestored(context: Context) {
            context.getSharedPreferences(SECRETS, Context.MODE_PRIVATE).edit().remove(SENT_TO).commit()
        }
    }
}
