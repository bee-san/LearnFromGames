// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import java.net.URI
import java.util.Locale

/** The address Michi is at, as typed in Settings: checked, and always written the same way. */
sealed interface MichiAddress {
    /** [url] has no slash at its end: `https://michi.example.com`. */
    data class Good(val url: String) : MichiAddress

    /** [why] says what to change. */
    data class Bad(val why: String) : MichiAddress

    companion object {
        /** This device: nothing leaves it on the way there. Android is told the same in `network_security_config.xml`. */
        private val HERE = setOf("localhost", "127.0.0.1")
        private const val API = "/api/v1"
        private const val LIKE = "Enter an address like https://michi.example.com"

        fun read(typed: String): MichiAddress {
            val text = typed.trim()
            if (text.isEmpty()) return Bad(LIKE)
            val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return Bad(LIKE)
            val host = uri.host?.lowercase(Locale.ROOT)
            val scheme = uri.scheme.lowercase(Locale.ROOT)
            return when {
                host.isNullOrEmpty() || uri.port > 65_535 || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null -> Bad(LIKE)
                scheme == "https" || (scheme == "http" && host in HERE) -> {
                    val port = if (uri.port < 0 || (scheme == "https" && uri.port == 443)) "" else ":${uri.port}"
                    Good("$scheme://$host$port" + uri.rawPath.orEmpty().trimEnd('/').removeSuffix(API).trimEnd('/'))
                }
                scheme == "http" -> Bad("Start the address with https, so the key can't be read on the way")
                else -> Bad(LIKE)
            }
        }

        /** What is wrong with a key as typed, or null. One with a line break in it would end up, key and all, in an error message. */
        fun keyProblem(typed: String): String? =
            if (typed.trim().all { it in '!'..'~' }) null else "A key has no spaces or special letters. Copy it again."
    }
}
