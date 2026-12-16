// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume
import kotlin.system.exitProcess

/**
 * Shizuku, used once: it runs [Grants.commands] as the shell user, and then LFG never needs it again. The only file
 * that knows about Shizuku; Sui on a rooted device answers through the same calls.
 */
// It keeps the application's context, which lives as long as the process: no leak.
@SuppressLint("StaticFieldLeak")
object ShizukuGrants {
    private const val TAG = "LfgShizuku"
    const val PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST = 0x1f6

    enum class State {
        /** Neither Shizuku nor Sui is on the device. */
        ABSENT,

        /** Installed, not running: it is started in its own app after each restart. */
        STOPPED,

        /** Running: one tap gives both grants. */
        READY,

        /** Both grants are held, however they were given. */
        DONE,
    }

    private val _state = MutableStateFlow(State.ABSENT)
    val state: StateFlow<State> = _state

    private lateinit var app: Context

    /** As LFG starts. Shizuku's binder arrives later, by its provider, and may come and go. */
    fun init(context: Context) {
        app = context.applicationContext
        refresh()
        try {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { refresh() }
        } catch (e: Throwable) {
            Log.w(TAG, "Shizuku's listeners", e)
        }
    }

    /** Looks again: after the grants change, or LFG's pages come back from Shizuku's. */
    fun refresh() {
        if (!::app.isInitialized) return
        _state.value = when {
            Grants.both(app) -> State.DONE
            running() -> State.READY
            installed(app) -> State.STOPPED
            else -> State.ABSENT
        }
    }

    private fun running() = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11()
    } catch (_: Throwable) {
        false
    }

    private fun installed(context: Context) = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Shizuku's own app, to start it: null when it is not installed (Sui has none). */
    fun launchIntent(context: Context) = context.packageManager.getLaunchIntentForPackage(PACKAGE)

    /**
     * Asks Shizuku's permission if need be, then gives both grants. Null when both are held afterwards, else what
     * went wrong, in a few words.
     */
    suspend fun grant(): String? {
        if (!running()) return "Shizuku isn't running"
        // Its question is answered by a person: a minute, then "Allow" may be pressed again.
        if (withTimeoutOrNull(ASK_MS) { permitted() } != true) return "Shizuku said no"
        val said = withTimeoutOrNull(GRANT_MS) { withService { it.grant() } } ?: return "Shizuku didn't answer"
        if (said.isNotBlank()) Log.w(TAG, "the grant commands said: $said")
        refresh()
        return if (Grants.both(app)) null else said.lineSequence().firstOrNull { it.isNotBlank() } ?: "It didn't work"
    }

    private suspend fun permitted(): Boolean {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
        // A "never ask again" in Shizuku's own question: only its app can change that.
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        var listener: Shizuku.OnRequestPermissionResultListener? = null
        try {
            return suspendCancellableCoroutine { going ->
                val heard = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
                    if (requestCode == REQUEST && going.isActive) going.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                }
                listener = heard
                Shizuku.addRequestPermissionResultListener(heard)
                Shizuku.requestPermission(REQUEST)
            }
        } finally {
            listener?.let { Shizuku.removeRequestPermissionResultListener(it) }
        }
    }

    /** Starts [GrantService] in a process of Shizuku's, runs [use] on it, and ends that process. */
    private suspend fun <T> withService(use: (IGrantService) -> T): T {
        val args = Shizuku.UserServiceArgs(ComponentName(app.packageName, GrantService::class.java.name))
            .daemon(false)
            .processNameSuffix("grant")
            .version(1)
        val connection = Connection()
        try {
            Shizuku.bindUserService(args, connection)
            val service = IGrantService.Stub.asInterface(connection.binder.await())
            return withContext(Dispatchers.IO) { use(service) }
        } finally {
            // Shizuku ends the process (by destroy): nothing of it stays running for LFG.
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }

    private class Connection : ServiceConnection {
        val binder = CompletableDeferred<IBinder>()

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) binder.complete(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {}
    }

    private const val GRANT_MS = 20_000L
    private const val ASK_MS = 60_000L
}

/**
 * Runs inside the process Shizuku starts, as the shell user (or root, under Sui): Android's framework is there,
 * LFG's [android.app.Application] is not. Shizuku makes it by its no-argument constructor.
 */
class GrantService : IGrantService.Stub() {
    override fun destroy() = exitProcess(0)

    override fun grant(): String = Grants.commands(PACKAGE).mapNotNull { command ->
        try {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText().trim()
            val code = process.waitFor()
            if (code == 0) null else "${command.joinToString(" ")}: $code $out"
        } catch (e: Exception) {
            "${command.joinToString(" ")}: $e"
        }
    }.joinToString("\n")

    private companion object {
        /** LFG's own, and only LFG's: this process is started from LFG's APK. */
        const val PACKAGE = "io.github.beesan.lfg"
    }
}
