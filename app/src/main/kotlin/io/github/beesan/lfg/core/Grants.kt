// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import io.github.beesan.lfg.capture.LfgAccessibilityService

/**
 * Two grants that only adb (or Shizuku, [ShizukuGrants]) can give, once, and that last until LFG is uninstalled:
 * - `WRITE_SECURE_SETTINGS`: LFG switches its own reading service on, with no trip to Android's accessibility page
 *   and no "Allow restricted settings" for an APK installed from a file, and back on after an install or force-stop.
 * - `PROJECT_MEDIA`: Android's screen recording question answers itself, so sound and video capture start as a game opens.
 * Nothing needs them: without them LFG asks as it always has.
 */
object Grants {
    private const val TAG = "LfgGrants"
    private const val OP_PROJECT_MEDIA = "android:project_media"
    private const val PREFS = "service"
    private const val KEY_WANTED = "wanted"

    /** The two commands that give both, as `adb shell` runs them. */
    fun commands(packageName: String) = listOf(
        listOf("pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS),
        listOf("appops", "set", packageName, "PROJECT_MEDIA", "allow"),
    )

    fun mayWriteSecure(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun mayProject(context: Context): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        ops.checkOpNoThrow(OP_PROJECT_MEDIA, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    fun both(context: Context) = mayWriteSecure(context) && mayProject(context)

    /**
     * Whether the reading service should be on: set as it connects, cleared when it is switched off. An install or a
     * force-stop ends the process without either, so it still says yes afterwards.
     */
    fun wanted(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WANTED, false)

    fun setWanted(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WANTED, on).apply()
    }

    /**
     * Android's list of switched-on services ([list], colon-separated `package/class`) with [service] taken out, or
     * added once at the end. A class may be written in full or with a leading dot: both are the same service.
     */
    fun withService(list: String?, service: String, on: Boolean): String {
        val wanted = full(service)
        val kept = (list ?: "").split(':').filter { it.isNotBlank() && full(it) != wanted }
        return (if (on) kept + service else kept).joinToString(":")
    }

    private fun full(entry: String): String {
        val slash = entry.indexOf('/')
        if (slash < 0) return entry
        val pkg = entry.substring(0, slash)
        val cls = entry.substring(slash + 1)
        return "$pkg/${if (cls.startsWith(".")) pkg + cls else cls}"
    }

    private fun service(context: Context) = ComponentName(context, LfgAccessibilityService::class.java).flattenToString()

    /** Switches the reading service on, keeping every other service in the list. False without the grant. */
    fun switchServiceOn(context: Context): Boolean = write(context, on = true)

    /**
     * Off, then on a second later, for a service Android left listed but unbound (after `adb install -r`): two writes
     * at once are one change to Android. Blocks; not on the main thread.
     */
    fun restartService(context: Context): Boolean {
        if (!write(context, on = false)) return false
        Thread.sleep(RESTART_GAP_MS)
        return write(context, on = true)
    }

    private fun write(context: Context, on: Boolean): Boolean {
        if (!mayWriteSecure(context)) return false
        return try {
            val resolver = context.contentResolver
            val list = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, withService(list, service(context), on))
            if (on) Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not switch the reading service ${if (on) "on" else "off"}", e)
            false
        }
    }

    /** As LFG's process starts: a service that was on and that a force-stop took off goes back on. */
    fun onAppStart(context: Context) {
        if (!wanted(context) || LfgAccessibilityService.enabled(context)) return
        if (switchServiceOn(context)) Log.i(TAG, "the reading service was off after a force-stop: switched it on")
    }

    /**
     * After LFG was installed over itself: a service that was on and that Android has not bound again within a few
     * seconds is switched off and on. One LFG updated itself comes back by itself and is left alone. Blocks.
     */
    fun afterInstall(context: Context) {
        if (!mayWriteSecure(context)) return
        if (!wanted(context) && !LfgAccessibilityService.enabled(context)) return
        Thread.sleep(BIND_WAIT_MS)
        if (LfgAccessibilityService.running.value) return
        if (restartService(context)) Log.i(TAG, "switched the reading service off and on after an install")
    }

    /** For diagnostics. */
    fun describe(context: Context) =
        "secure settings ${if (mayWriteSecure(context)) "yes" else "no"}, screen recording ${if (mayProject(context)) "yes" else "no"}"

    private const val RESTART_GAP_MS = 1_000L
    private const val BIND_WAIT_MS = 3_000L
}
