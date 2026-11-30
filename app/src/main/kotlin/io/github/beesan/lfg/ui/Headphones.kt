// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Whether headphones are connected: a click that is right from a handheld's
 * speakers is too loud right at the ear, so [ButtonSounds] and [GameSounds]
 * both play at [volume] of what they would.
 */
object Headphones {
    /** How loud the app's sounds are in headphones, beside what they are from the speakers. */
    internal const val QUIETER = 0.5f

    @Volatile
    private var connected = false

    /** What every sound of the app's own is multiplied by. */
    val volume: Float get() = if (connected) QUIETER else 1f

    /** Follows headphones as they come and go, from now on. Called once. */
    fun follow(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        fun look() {
            connected = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { worn(it.type) } }.getOrDefault(false)
        }
        // Android calls it at once with what is connected already.
        val changes = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = look()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
        }
        runCatching { audio.registerAudioDeviceCallback(changes, Handler(Looper.getMainLooper())) }
    }

    /**
     * Whether a sound output of [type] is worn. Android does not tell Bluetooth headphones from a Bluetooth
     * speaker (unless they use LE Audio), nor a USB-C adapter for headphones from other USB sound: both count.
     */
    internal fun worn(type: Int): Boolean = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> true
        else -> false
    }
}
