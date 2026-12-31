// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * OpenRouter (https://openrouter.ai) is the usual service; [AiAddress] says which one is asked:
 * OpenRouter, or another service at the address in Settings. The key comes from Settings, and the
 * model Settings names translates lines and writes recaps.
 *
 * OpenRouter is asked as Telly asks it (bee-san/Telly, src-tauri/src/openrouter.rs): one chat
 * completion, its reasoning kept low and left out of the answer.
 *
 *     POST https://openrouter.ai/api/v1/chat/completions   Authorization: Bearer <key>
 *     {"model": "~deepseek/deepseek-flash-latest", "messages": [{"role", "content"}], "reasoning": {"effort": "low", "exclude": true}}
 *     →  {"choices": [{"message": {"content": "…"}}]}
 *
 * Another service is sent the plain chat completion: model, messages and pictures, with no
 * reasoning and no tools, and with no Authorization at all when it needs no key. OpenRouter's own
 * parts of the request go to OpenRouter only. Messages name the service in use: "OpenRouter", or
 * another service's host.
 *
 * Asked with an `onText`, the answer is streamed (`"stream": true`, server-sent events of `choices[0].delta`) and shown
 * as it is written; the deltas are put back together into the response above, so the rest reads it as before.
 * A leading ` thinking…</think>` (or a `reasoning` field) a model sends before its answer is left out for either service.
 *
 * Ask also turns on OpenRouter's web search server tool for its request alone
 * (`"tools": [{"type": "openrouter:web_search"}]`, which replaces the
 * deprecated `:online` suffix and `web` plugin), and may send the screen as
 * an `image_url` part; the pages it read come back as `url_citation`
 * annotations on the message.
 */
object OpenRouter {
    const val API = AiAddress.OPENROUTER_API

    /**
     * [offline]: the service was never heard from, which is what having no internet looks like. A refused
     * key, an empty account or a model's error is an answer, and is not that.
     */
    class Failure(message: String, val offline: Boolean = false) : Exception(message)

    /** A page the web search read, from the answer's annotations. */
    data class Source(val url: String, val title: String)

    /** Pages one web search request may bring back. */
    const val SEARCH_RESULTS = 5

    /**
     * The request's body. [webSearch] lets the model search the web for this request alone and
     * [openRouter] adds OpenRouter's own fields (`reasoning`, the web search tool): both go to OpenRouter only.
     * [image] is a `data:` URL of a picture sent after the prompt. [talk] is what was said after
     * the prompt, the model's answer and the user's next question in turn, ending on a question.
     */
    fun body(
        model: String, system: String, prompt: String, webSearch: Boolean = false, image: String? = null, talk: List<String> = emptyList(),
        openRouter: Boolean = true,
    ): String = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", system)
            }
            addJsonObject {
                put("role", "user")
                if (image == null) {
                    put("content", prompt)
                } else {
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", image) }
                        }
                    }
                }
            }
            talk.forEachIndexed { i, said ->
                addJsonObject {
                    put("role", if (i % 2 == 0) "assistant" else "user")
                    put("content", said)
                }
            }
        }
        if (openRouter && webSearch) {
            putJsonArray("tools") {
                addJsonObject {
                    put("type", "openrouter:web_search")
                    putJsonObject("parameters") { put("max_results", SEARCH_RESULTS) }
                }
            }
        }
        if (openRouter) {
            putJsonObject("reasoning") {
                put("effort", "low")
                put("exclude", true)
            }
        }
    }.toString()

    /** An address a page can be opened at: http or https, nothing else a web page could slip in. */
    fun webAddress(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    /** The pages the answer cites, each once, in the order cited. */
    fun sources(response: String): List<Source> = try {
        val message = Json.parseToJsonElement(response).jsonObject["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject
        (message?.get("annotations") as? JsonArray).orEmpty().mapNotNull { a ->
            val cite = (a as? JsonObject)?.get("url_citation") as? JsonObject ?: return@mapNotNull null
            val url = cite.text("url").takeIf(::webAddress) ?: return@mapNotNull null
            // A page's title is kept on one line, as the sources are.
            Source(url, cite.text("title").replace(Regex("[\\t\\r\\n]+"), " ").trim())
        }.distinctBy { it.url }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * The answer's text, from the response's body, without any thinking a model wrote before it.
     * [host] is the other service's host, which the message names when nothing came; "" for OpenRouter.
     */
    fun answer(response: String, host: String = ""): String {
        val content = try {
            Json.parseToJsonElement(response).jsonObject["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject?.get("content")
        } catch (_: Exception) {
            null
        }
        val text = (content as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::withoutThinking)?.trim()
        if (text.isNullOrEmpty()) throw Failure(noAnswer(host))
        return text
    }

    private const val THINK_OPEN = "\u003cthink"
    private const val THINK_CLOSE = "\u003c/think\u003e"

    /**
     * [text] without the thinking a model may write before its answer: a leading ` thinking` with its closing `</think>`,
     * again and again. While one is still open there is nothing to show yet. Other fields, such as `reasoning`, are never read.
     */
    fun withoutThinking(text: String): String {
        var out = text
        while (true) {
            val s = out.trimStart(' ', '\t', '\n', '\r')
            if (s.isEmpty()) return ""
            val low = AiAddress.asciiLower(s)
            if (low.startsWith(THINK_OPEN)) {
                val rest = s.substring(THINK_OPEN.length)
                val at = AiAddress.asciiLower(rest).indexOf(THINK_CLOSE)
                if (at < 0) return ""
                out = rest.substring(at + THINK_CLOSE.length)
            } else if (s.length < THINK_OPEN.length && THINK_OPEN.startsWith(low)) {
                // It may still become the opening of one.
                return ""
            } else {
                return s
            }
        }
    }

    /**
     * Asks [model] with [system] as its instructions, of [service]. With [onText], the answer so far is handed to it as
     * it is written, from the thread that reads it. Throws [Failure] with a message to show.
     */
    suspend fun ask(
        key: String, model: String, system: String, prompt: String, onText: ((String) -> Unit)? = null, service: AiAddress = AiAddress.OpenRouter,
    ): String = answer(request(key, body(model, system, prompt, openRouter = service.openRouter), onText, service), service.host)

    /**
     * Sends [body] to [service] and gives back the response's body. With [onText] the answer is streamed: the text so far goes to it as
     * it comes, and what is given back is the response as an unstreamed one would have been. Throws [Failure] with a message to show.
     *
     * A key is never sent to a redirect: OpenRouter's key goes to OpenRouter alone and another service's to its own address,
     * and neither follows a redirect.
     */
    suspend fun request(
        key: String, body: String, onText: ((String) -> Unit)? = null, service: AiAddress = AiAddress.OpenRouter,
    ): String = withContext(Dispatchers.IO) {
        val sent = if (onText == null) body else JsonObject(Json.parseToJsonElement(body).jsonObject + ("stream" to JsonPrimitive(true))).toString()
        if (service.openRouter && key.isBlank()) throw Failure("Add an OpenRouter key in Settings › Translation.")
        val connection = try {
            (URL(service.chat).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 120_000
                // A redirect could carry the key to another address.
                instanceFollowRedirects = false
                // Another service may need no key: then no Authorization goes at all.
                if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer ${key.trim()}")
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(sent.toByteArray()) }
            }
        } catch (_: IOException) {
            throw Failure(unreached(service.host), offline = true)
        }
        try {
            val code = connection.responseCode
            if (code != 200) {
                // The service says what was wrong in the body: a model without pictures or tools is a 404 as a missing one is.
                val said = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                throw Failure(failure(code, said?.let(::errorMessage).orEmpty(), service.host))
            }
            connection.inputStream.bufferedReader().use { reader ->
                if (onText == null) reader.readText() else streamed(reader.lineSequence(), onText, service.host)
            }
        } catch (e: Failure) {
            throw e
        } catch (_: IOException) {
            throw Failure(unreached(service.host), offline = true)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Asks [service] which models it has: `GET <address>/models`, the names each once, in the order listed.
     * Throws [Failure] with a message to show. No redirect is followed, for the same reason [request] follows none.
     */
    suspend fun models(service: AiAddress, key: String): List<String> = withContext(Dispatchers.IO) {
        val connection = try {
            (URL(service.models).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer ${key.trim()}")
            }
        } catch (_: IOException) {
            throw Failure(unreached(service.host))
        }
        try {
            val code = connection.responseCode
            if (code != 200) {
                val said = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                throw Failure(failure(code, said?.let(::errorMessage).orEmpty(), service.host))
            }
            modelsOf(connection.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Failure) {
            throw e
        } catch (_: IOException) {
            throw Failure(unreached(service.host))
        } finally {
            connection.disconnect()
        }
    }

    /** The names in a models reply, `{"data": [{"id": "…"}]}`, each once, in its order. */
    fun modelsOf(body: String): List<String> = runCatching {
        (Json.parseToJsonElement(body).jsonObject["data"] as? JsonArray).orEmpty().mapNotNull { m ->
            ((m as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
    }.getOrDefault(emptyList())

    /** Least time between two showings of a streamed answer: a token at a time would redraw the card for nothing. */
    private const val SHOW_EVERY_MS = 80L

    /**
     * A streamed answer's events ([lines], `data: {…}` each, ending with `data: [DONE]`) put back together as one
     * response, `{"choices": [{"message": {"content", "annotations"}}]}`; the text so far goes to [onText] as it grows.
     * An error sent mid-answer throws [Failure]. [host] is the other service's host, which its messages name; "" for OpenRouter.
     */
    internal fun streamed(
        lines: Sequence<String>, onText: (String) -> Unit, host: String = "", now: () -> Long = System::currentTimeMillis,
    ): String {
        val text = StringBuilder()
        val annotations = ArrayList<kotlinx.serialization.json.JsonElement>()
        var shown = 0L
        var shownLength = 0
        for (line in lines) {
            // Blank lines end events; ": OPENROUTER PROCESSING" and the like keep the connection open.
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data == "[DONE]") break
            val event = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
            (event["error"] as? JsonObject)?.let { throw Failure(midway(it.text("message"), host)) }
            val delta = (event["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("delta") as? JsonObject ?: continue
            // Only `content` is read: a service's `reasoning` or `reasoning_content` is never part of the answer.
            (delta["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(text::append)
            (delta["annotations"] as? JsonArray)?.let(annotations::addAll)
            val soFar = withoutThinking(text.toString()).trim()
            if (soFar.length > shownLength && now() - shown >= SHOW_EVERY_MS) {
                shown = now()
                shownLength = soFar.length
                onText(soFar)
            }
        }
        val last = withoutThinking(text.toString()).trim()
        if (last.length > shownLength) onText(last)
        return buildJsonObject {
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("message") {
                        put("content", text.toString())
                        put("annotations", JsonArray(annotations))
                    }
                }
            }
        }.toString()
    }

    /** What a message calls the service in use: "OpenRouter", or another service's host. */
    fun named(host: String): String = if (host.isEmpty()) "OpenRouter" else host

    /** Said when the service answered with no text at all. [host] is "" for OpenRouter. */
    fun noAnswer(host: String = ""): String = "${named(host)} sent no answer. Try again."

    /**
     * Said when the service was not reached at all. [host] is "" for OpenRouter; one on this device or a home
     * network is asked to be running.
     */
    fun unreached(host: String = ""): String = when {
        host.isEmpty() -> "Can't reach OpenRouter. Check your connection and try again."
        AiAddress.privateHost(AiAddress.hostOnly(host)) -> "$host isn't answering. Check that it is running."
        else -> "Can't reach $host. Check your connection and try again."
    }

    /** What an error sent partway through an answer says. [host] is "" for OpenRouter. */
    fun midway(said: String, host: String = ""): String = when {
        said.contains("image", ignoreCase = true) || said.contains("tool", ignoreCase = true) -> failure(400, said, host)
        said.isBlank() -> "${named(host)} stopped partway through the answer. Try again."
        else -> "${named(host)} stopped partway: ${said.take(160)}"
    }

    /** What went wrong, by the response's status, and what to do. [host] is "" for OpenRouter, else another service's host. */
    fun failure(code: Int, said: String = "", host: String = ""): String = when {
        said.contains("image", ignoreCase = true) -> "This model doesn't support images. Ask without a screenshot, or pick another model in Settings › Translation."
        said.contains("tool", ignoreCase = true) -> "This model can't search the web. Pick another model in Settings › Translation."
        host.isEmpty() -> when (code) {
            401 -> "OpenRouter rejected the key. Check it in Settings › Translation."
            402 -> "Your OpenRouter account is out of credit. Add some at openrouter.ai."
            404 -> "Model not found on OpenRouter. Check the model name in Settings › Translation."
            429 -> "OpenRouter is busy. Try again in a minute."
            else -> "OpenRouter returned an error ($code)" + (if (said.isNotBlank()) ": ${said.take(160)}" else ". Try again.")
        }
        else -> when (code) {
            401 -> "$host rejected the key. Check it in Settings › Translation."
            404 -> "$host didn't find that. Check the address and the model name in Settings › Translation."
            429 -> "$host is busy. Try again in a minute."
            else -> "$host returned an error ($code)" + (if (said.isNotBlank()) ": ${said.take(160)}" else ". Try again.")
        }
    }

    /** The message in an error's body, `{"error": {"message": …}}`, or blank. */
    fun errorMessage(body: String): String = runCatching {
        (Json.parseToJsonElement(body).jsonObject["error"] as? JsonObject)?.text("message")
    }.getOrNull().orEmpty()

    /** The first JSON object in [text]: a model may wrap one in a code fence. */
    fun jsonIn(text: String): JsonObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw Failure("Couldn't read the model's response. Try again.")
        return try {
            Json.parseToJsonElement(text.substring(start, end + 1)).jsonObject
        } catch (_: Exception) {
            throw Failure("Couldn't read the model's response. Try again.")
        }
    }

    internal fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content.orEmpty()
}
