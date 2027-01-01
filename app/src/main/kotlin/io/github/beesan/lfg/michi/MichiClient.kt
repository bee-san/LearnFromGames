// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.SSLException

/** What Michi said. */
sealed interface MichiAnswer {
    /** It took what was sent. [problems] has a sentence for each row it left out. */
    data class Taken(val problems: List<String> = emptyList()) : MichiAnswer

    /** It is there. [has] says in its own words what it has from LFG, empty for nothing yet, or with [wrong] what went wrong with what LFG sent last. */
    data class There(val has: String = "", val wrong: Boolean = false) : MichiAnswer

    /** It did not. [why] says what went wrong and what to do; [again] when the same may work later. */
    data class Trouble(val why: String, val again: Boolean) : MichiAnswer
}

/**
 * The two calls LFG makes to a Michi: what does it have, and here are rows. Neither has a key: who can reach a Michi may
 * use it. Certificates are checked as Android checks them, and a redirect is never followed, so what is sent only ever
 * goes to the address in Settings.
 */
class MichiClient(private val connectMs: Int = 10_000, private val readMs: Int = 60_000) {
    /** Asks what Michi has from LFG, which changes nothing. */
    fun check(address: String): MichiAnswer = call(address, "/ingest/status", null) { said ->
        (said["sources"] as? JsonArray)?.let { sources ->
            val ours = sources.firstNotNullOfOrNull { source -> (source as? JsonObject)?.takeIf { it.text("source") == "lfg" } }
            MichiAnswer.There(ours?.text("detail").orEmpty().trim().take(300), wrong = ours?.text("status") == "error")
        }
    }

    /** Sends [body], `{"rows": […]}`. */
    fun send(address: String, body: ByteArray): MichiAnswer = call(address, "/ingest/lfg", body) { said ->
        if ("added" !in said) null else MichiAnswer.Taken((said["problems"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content })
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun call(address: String, path: String, body: ByteArray?, read: (JsonObject) -> MichiAnswer?): MichiAnswer {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("$address/api/v1$path").openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = connectMs
            connection.readTimeout = readMs
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code in 200..299) {
                parse(connection.inputStream.use(::start))?.let(read) ?: NOT_MICHI
            } else {
                // What a refusal says is good to have, but its status alone is enough.
                val said = runCatching { connection.errorStream?.use(::start) }.getOrNull().orEmpty()
                refusal(code, parse(said)?.text("error").orEmpty())
            }
        } catch (_: SSLException) {
            MichiAnswer.Trouble("Couldn't connect to Michi safely. Check the address, and this device's date and time.", again = true)
        } catch (_: IOException) {
            NO_ANSWER
        } finally {
            connection?.disconnect()
        }
    }

    private fun parse(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    /** As much of an answer as one of Michi's can be. Another site's page could go on for ever. */
    private fun start(from: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < MOST_READ) {
            val n = from.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toString("UTF-8")
    }

    companion object {
        private const val MOST_READ = 512 * 1024
        internal val NO_ANSWER = MichiAnswer.Trouble("Michi didn't answer. Check the address, and that Tailscale is connected if Michi needs it.", again = true)
        internal val NOT_MICHI = MichiAnswer.Trouble("Something answered, but it isn't Michi. Check the address.", again = false)

        /** What a status other than 2xx means, and what to do. Only a fault of Michi's own (5xx) can pass by itself. */
        fun refusal(code: Int, said: String = ""): MichiAnswer.Trouble = when {
            code >= 500 -> MichiAnswer.Trouble("Michi has a problem of its own ($code). Its log says more.", again = true)
            code == 401 -> MichiAnswer.Trouble("This Michi is an older one that still asks for a key. Update Michi.", again = false)
            code in 300..399 -> MichiAnswer.Trouble("This address leads to another one. Enter the one Michi opens at.", again = false)
            code == 404 || code == 405 -> MichiAnswer.Trouble("Michi isn't at this address, or it needs an update. Check the address.", again = false)
            code == 421 -> MichiAnswer.Trouble("Michi goes by another name. Enter the address it opens at.", again = false)
            said.isNotBlank() -> MichiAnswer.Trouble("Michi refused this: ${said.trim().take(200)}", again = false)
            else -> MichiAnswer.Trouble("Michi refused this ($code). Update this app and Michi.", again = false)
        }
    }
}
