// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * What is written on the controller's buttons the popup marks its own
 * buttons with while the controller drives: [confirm] on the card button,
 * [listen] on the audio button. A PlayStation pad has shapes where the
 * others have letters, and Settings can swap which button confirms.
 */
data class PadKeys(val confirm: String, val listen: String) {
    companion object {
        /** Sony's USB vendor id: a DualShock or DualSense. */
        const val SONY = 0x054C

        /** [vendor] is the pad's `InputDevice.vendorId`, 0 when it is not known. */
        fun of(vendor: Int, swapConfirm: Boolean): PadKeys {
            val sony = vendor == SONY
            // Android reads cross as A, circle as B and triangle as Y.
            val a = if (sony) "✕" else "A"
            val b = if (sony) "○" else "B"
            return PadKeys(confirm = if (swapConfirm) b else a, listen = if (sony) "△" else "Y")
        }
    }
}
