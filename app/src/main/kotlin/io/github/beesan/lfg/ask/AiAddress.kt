// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

/**
 * Where a question goes: OpenRouter, the usual one, or another service at the address typed in
 * Settings. `shared/test/cases/ai_address.json` holds the addresses both apps read this way.
 *
 * Another service is asked with the plain chat completion: no reasoning fields, no tools. Plain
 * http is accepted only to this device or a home network: Android's own rule is
 * `res/xml/network_security_config.xml`, and this is the one checked before connecting.
 */
sealed interface AiAddress {
    /** OpenRouter, at its usual address. */
    data object OpenRouter : AiAddress

    /** Another service: [base] is its address without `/chat/completions`; [host] (with its port) is what messages call it. */
    data class Another(val base: String, override val host: String) : AiAddress

    /** No address to ask: [why] says what to change, and is "" until something is typed. */
    data class Bad(val why: String) : AiAddress

    /** What messages call the service in use: "" for OpenRouter and for no address. */
    val host: String get() = ""

    /** Whether OpenRouter's own parts go with a request: the reasoning fields, the web search tool and the usual model. */
    val openRouter: Boolean get() = this is OpenRouter

    /** Where a question is posted; "" for no address. */
    val chat: String get() = when (this) {
        OpenRouter -> "$OPENROUTER_API/chat/completions"
        is Another -> "$base/chat/completions"
        is Bad -> ""
    }

    /** Where the service lists its models, `GET`; "" for no address. */
    val models: String get() = when (this) {
        OpenRouter -> "$OPENROUTER_API/models"
        is Another -> "$base/models"
        is Bad -> ""
    }

    companion object {
        /** OpenRouter's own address: its questions and its model list are under it. */
        const val OPENROUTER_API = "https://openrouter.ai/api/v1"
        const val LIKE = "Enter an address like https://api.openai.com/v1"
        const val NOT_SAFE = "Start it with https. Plain http works only on this PC or your home network."

        /**
         * [typed] as a service's guide gives it: https or http, with or without a slash or `/chat/completions` at its end.
         * Plain http only to this device or a home network ([privateHost]).
         */
        fun read(typed: String): AiAddress {
            val text = typed.trim()
            if (text.isEmpty()) return Bad("")
            if (text.any { it <= ' ' || it.code >= 0x7F }) return Bad(LIKE)
            if (text.any { it == '?' || it == '#' || it == '@' || it == '\\' }) return Bad(LIKE)
            val schemeEnd = text.indexOf("://")
            if (schemeEnd < 0) return Bad(LIKE)
            val scheme = asciiLower(text.substring(0, schemeEnd))
            if (scheme != "https" && scheme != "http") return Bad(LIKE)
            val rest = text.substring(schemeEnd + 3)
            val slash = rest.indexOf('/')
            if (slash == 0) return Bad(LIKE)
            val authority = asciiLower(if (slash < 0) rest else rest.substring(0, slash))
            val cut = cutAuthority(authority) ?: return Bad(LIKE)
            val raw = cut.first
            val typedPort = cut.second
            if (!hostOk(raw)) return Bad(LIKE)
            val secure = scheme == "https"
            var port = ""
            if (typedPort.isNotEmpty()) {
                val n = portNumber(typedPort) ?: return Bad(LIKE)
                val usual = (secure && n == 443) || (!secure && n == 80)
                port = if (usual) "" else ":$n"
            }
            val host = raw + port
            if (!secure && !privateHost(raw)) return Bad(NOT_SAFE)
            val rawPath = if (slash < 0) "" else rest.substring(slash)
            val path = withoutSlashes(stripChat(withoutSlashes(rawPath)))
            return Another("$scheme://$host$path", host)
        }

        /** Whether [host] (without its port) is this device or a home network: localhost, 127/8, [::1], 10/8, 172.16/12, 192.168/16, 100.64/10 (Tailscale) and *.local. */
        internal fun privateHost(host: String): Boolean {
            val h = asciiLower(host)
            if (h == "localhost" || h == "[::1]") return true
            if (h.endsWith(".local") && h.length > 6) return true
            val ip = octets(h) ?: return false
            val (a, b) = ip
            return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
        }

        /** [host] without its port. */
        internal fun hostOnly(host: String): String {
            if (host.startsWith("[")) {
                val end = host.indexOf(']')
                if (end < 0) return host
                return host.substring(0, end + 1)
            }
            val at = host.indexOf(':')
            return if (at < 0) host else host.substring(0, at)
        }

        /** Only A to Z folded: the address is ASCII, and a Unicode lowercase could change where the marks are. */
        internal fun asciiLower(text: String): String {
            val out = StringBuilder(text.length)
            for (c in text) out.append(if (c in 'A'..'Z') c + ('a' - 'A') else c)
            return out.toString()
        }

        private fun octet(text: String): Int? {
            if (text.isEmpty() || text.length > 3 || !text.all { it in '0'..'9' }) return null
            val n = text.toIntOrNull() ?: return null
            return if (n in 0..255) n else null
        }

        private fun portNumber(text: String): Int? {
            if (text.isEmpty() || text.length > 5 || !text.all { it in '0'..'9' }) return null
            val n = text.toIntOrNull() ?: return null
            return if (n in 1..65_535) n else null
        }

        /** An IPv4 address as its first two numbers; null for anything else. */
        private fun octets(text: String): Pair<Int, Int>? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            val ns = parts.map { octet(it) ?: return null }
            return ns[0] to ns[1]
        }

        private fun hostOk(host: String): Boolean {
            if (host.isEmpty()) return false
            if (host.startsWith("[")) {
                if (!host.endsWith("]")) return false
                val inner = host.substring(1, host.length - 1)
                if (inner.isEmpty()) return false
                return inner.all { (it in '0'..'9') || (it in 'a'..'f') || it == ':' || it == '.' }
            }
            if (host.startsWith(".") || host.startsWith("-") || host.endsWith(".") || host.endsWith("-")) return false
            return host.all { (it in 'a'..'z') || (it in '0'..'9') || it == '.' || it == '-' || it == '_' }
        }

        /** [authority] (lowercase) cut into its host and its port, "" when it has none. */
        private fun cutAuthority(authority: String): Pair<String, String>? {
            if (authority.startsWith("[")) {
                val end = authority.indexOf(']')
                if (end < 0) return null
                val host = authority.substring(0, end + 1)
                val rest = authority.substring(end + 1)
                if (rest.isEmpty()) return host to ""
                if (!rest.startsWith(":")) return null
                return host to rest.substring(1)
            }
            val at = authority.indexOf(':')
            if (at < 0) return authority to ""
            return authority.substring(0, at) to authority.substring(at + 1)
        }

        private fun withoutSlashes(text: String): String = text.trimEnd('/')

        /** `/chat/completions` at an address's end is taken off: the docs give it either way. */
        private fun stripChat(text: String): String = if (text.endsWith("/chat/completions")) text.removeSuffix("/chat/completions") else text
    }
}
