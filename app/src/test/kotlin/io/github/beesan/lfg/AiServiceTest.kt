// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.ask.AiAddress
import io.github.beesan.lfg.ask.OpenRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Another AI service beside OpenRouter, against stand-in servers on this machine: the plain request it gets,
 * the key never leaving its host, no redirect followed, thinking left out and failures naming the host.
 */
class AiServiceTest {

    /** A request a stand-in server read: its first line, its headers and its body. */
    data class Seen(val line: String, val headers: List<String>, val body: String) {
        val method get() = line.substringBefore(' ')
        val path get() = line.substringAfter(' ').substringBefore(' ')
        fun header(name: String) = headers.firstOrNull { it.lowercase().startsWith("${name.lowercase()}:") }?.substringAfter(":")?.trim()
    }

    data class Reply(val status: Int = 200, val body: String = "", val headers: List<String> = listOf("Content-Type: application/json"))

    /** A plain HTTP server on 127.0.0.1, one request at a time, that answers with [answer]. */
    private class StandIn(private val answer: (Seen) -> Reply) : Closeable {
        private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val base: String get() = "http://127.0.0.1:$port/v1"
        val host: String get() = "127.0.0.1:$port"
        val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())
        private val thread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                socket.use { s ->
                    val input = s.getInputStream()
                    val head = ByteArrayOutputStream()
                    while (true) {
                        val b = input.read()
                        if (b < 0) break
                        head.write(b)
                        val bytes = head.toByteArray()
                        if (bytes.size >= 4 && String(bytes, bytes.size - 4, 4, Charsets.ISO_8859_1) == "\r\n\r\n") break
                    }
                    val lines = String(head.toByteArray(), Charsets.ISO_8859_1).split("\r\n").filter { it.isNotEmpty() }
                    if (lines.isEmpty()) return@use
                    val length = lines.drop(1).firstOrNull { it.lowercase().startsWith("content-length:") }?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                    val body = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(body, read, length - read)
                        if (n <= 0) break
                        read += n
                    }
                    val request = Seen(lines.first(), lines.drop(1), String(body, 0, read, Charsets.UTF_8))
                    seen += request
                    val reply = answer(request)
                    val bytes = reply.body.toByteArray()
                    val reason = when (reply.status) { 200 -> "OK"; 302 -> "Found"; 400 -> "Bad Request"; 401 -> "Unauthorized"; else -> "Error" }
                    val out = s.getOutputStream()
                    out.write(("HTTP/1.1 ${reply.status} $reason\r\n" + reply.headers.joinToString("") { "$it\r\n" } + "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    out.write(bytes)
                    out.flush()
                }
            }
        }
        override fun close() {
            server.close()
        }
    }

    private fun answerBody(text: String) = """{"choices":[{"message":{"content":${quote(text)}}}]}"""

    private fun quote(text: String) = "\"" + buildString {
        for (c in text) append(when (c) { '\\' -> "\\\\"; '"' -> "\\\""; '\n' -> "\\n"; '\r' -> "\\r"; '\t' -> "\\t"; else -> c })
    } + "\""

    private fun anotherAt(base: String, model: String = "llama3.2", key: String = ""): Prefs {
        val address = AiAddress.read(base)
        return Prefs(
            aiService = Prefs.AI_ANOTHER, aiAddress = base, aiOtherModel = model,
            otherKey = key, otherKeyHost = if (key.isEmpty()) "" else address.host,
        )
    }

    private suspend fun ask(prefs: Prefs, prompt: String = "Translate this.", onText: ((String) -> Unit)? = null): String =
        OpenRouter.ask(prefs.aiKey, prefs.aiModel, "Answer briefly.", prompt, onText, prefs.service)

    @Test
    fun `openrouter is on with a key, and another service with an address and a model`() {
        assertFalse(Prefs(openRouterKey = "").aiReady)
        assertTrue(Prefs(openRouterKey = "key").aiReady)
        assertFalse(Prefs(aiService = Prefs.AI_ANOTHER).aiReady)
        assertFalse(Prefs(aiService = Prefs.AI_ANOTHER, aiAddress = "https://api.openai.com/v1").aiReady)
        assertFalse(Prefs(aiService = Prefs.AI_ANOTHER, aiOtherModel = "gpt-4o").aiReady)
        // A key is not needed for another service: Ollama has none.
        assertTrue(Prefs(aiService = Prefs.AI_ANOTHER, aiAddress = "http://localhost:11434/v1", aiOtherModel = "llama3.2").aiReady)
        // Not with a refused address.
        assertFalse(Prefs(aiService = Prefs.AI_ANOTHER, aiAddress = "http://example.com/v1", aiOtherModel = "llama3.2").aiReady)
        // OpenRouter's own model is no other service's model, and no other service's is OpenRouter's.
        assertEquals("~deepseek/deepseek-flash-latest", Prefs(openRouterKey = "key").aiModel)
        assertEquals("", Prefs(aiService = Prefs.AI_ANOTHER).aiModel)
        assertEquals("llama3.2", Prefs(aiService = Prefs.AI_ANOTHER, aiOtherModel = " llama3.2 ").aiModel)
    }

    @Test
    fun `each service has its own key, and the other is sent only to the host it was saved for`() {
        val atA = anotherAt("https://api.openai.com/v1", key = "sk-other").copy(openRouterKey = "sk-or")
        assertEquals("sk-or", Prefs(openRouterKey = "sk-or", aiService = Prefs.AI_OPENROUTER).aiKey)
        // Another service gets its own key, never OpenRouter's.
        assertEquals("sk-other", atA.aiKey)
        assertEquals("", Prefs(openRouterKey = "sk-or", aiService = Prefs.AI_ANOTHER, aiAddress = "https://api.openai.com/v1", aiOtherModel = "m").aiKey)
        // Another host never gets the key saved for this one: it is asked for again.
        val moved = atA.copy(aiAddress = "https://api.groq.com/openai/v1")
        assertEquals("", moved.aiKey)
        // The address changing to another host forgets the key; the same host keeps it.
        assertEquals("", atA.withAddress("https://api.groq.com/openai/v1").otherKey)
        assertEquals("", atA.withAddress("https://api.groq.com/openai/v1").otherKeyHost)
        assertEquals("sk-other", atA.withAddress("https://api.openai.com/v1/").otherKey)
        assertEquals("sk-other", atA.withAddress("https://api.openai.com/v2").otherKey)
        // A port is part of the host: another port is another service.
        val local = anotherAt("http://localhost:11434/v1", key = "local-key")
        assertEquals("local-key", local.aiKey)
        assertEquals("", local.withAddress("http://localhost:1234/v1").aiKey)
    }

    @Test
    fun `messages name the service in use`() {
        assertEquals("Ask uses the model in Settings › Translation, with your OpenRouter key.", Prefs().aiNotReady("Ask uses the model"))
        assertEquals(
            "Ask uses the model in Settings › Translation, going to localhost:11434.",
            Prefs(aiService = Prefs.AI_ANOTHER, aiAddress = "http://localhost:11434/v1").aiNotReady("Ask uses the model"),
        )
        assertEquals(
            "Recaps use the model in Settings › Translation.",
            Prefs(aiService = Prefs.AI_ANOTHER).aiNotReady("Recaps use the model"),
        )
        assertEquals("Add an OpenRouter key in Settings › Translation.", Prefs().aiSetup)
        assertEquals(
            "Add the service's address and a model in Settings › Translation.",
            Prefs(aiService = Prefs.AI_ANOTHER).aiSetup,
        )
        assertEquals("OpenRouter", Prefs().aiName)
        assertEquals("localhost:11434", Prefs(aiService = Prefs.AI_ANOTHER, aiAddress = "http://localhost:11434/v1").aiName)
    }

    @Test
    fun `a strict server is sent the plain request, and no key when none is needed`() = runBlocking {
        // Refuses anything OpenRouter alone takes, as a real OpenAI-compatible server does.
        StandIn { seen ->
            if (seen.body.contains("\"reasoning\"") || seen.body.contains("\"tools\"")) {
                Reply(400, """{"error":{"message":"Unrecognized request argument supplied: reasoning"}}""")
            } else if (seen.header("Authorization") != null) {
                Reply(400, """{"error":{"message":"Unexpected Authorization"}}""")
            } else {
                Reply(200, answerBody("It's raining."))
            }
        }.use { server ->
            val prefs = anotherAt(server.base)
            val answer = ask(prefs)
            assertEquals("It's raining.", answer)
            val seen = server.seen.single()
            assertEquals("POST", seen.method)
            assertEquals("/v1/chat/completions", seen.path)
            assertFalse("no thinking fields", seen.body.contains("reasoning"))
            assertFalse("no tools", seen.body.contains("tools"))
            assertFalse("no OpenRouter model", seen.body.contains("~deepseek"))
            assertTrue(seen.body.contains("\"model\":\"llama3.2\""))
            assertEquals(null, seen.header("Authorization"))
            // Sanity: OpenRouter's own body would have been refused here.
            assertTrue(OpenRouter.body("m", "s", "p", webSearch = true).contains("\"reasoning\""))
        }
    }

    @Test
    fun `another service's saved key is sent to its host, and a 401 says so in its name`() = runBlocking {
        StandIn { seen ->
            val auth = seen.header("Authorization")
            when {
                auth == "Bearer sk-other" -> Reply(200, answerBody("Ok."))
                else -> Reply(401, """{"error":{"message":"Incorrect API key provided"}}""")
            }
        }.use { server ->
            val prefs = anotherAt(server.base, key = "sk-other")
            assertEquals("Ok.", ask(prefs))
            assertEquals("Bearer sk-other", server.seen.single().header("Authorization"))

            // No key at all: the test message names the host, not OpenRouter.
            val refused = assertThrows(OpenRouter.Failure::class.java) { runBlocking { ask(anotherAt(server.base)) } }
            assertEquals("${server.host} rejected the key. Check it in Settings › Translation.", refused.message)
        }
    }

    @Test
    fun `thinking and reasoning fields are never shown while streaming or in the answer`() = runBlocking {
        // Built apart so the marks are data to this file too.
        val open = "<" + "think>"
        val close = "<" + "/think>"
        fun delta(content: String) = """{"choices":[{"delta":{"content":${quote(content)}}}]}"""
        val events = listOf(
            """{"choices":[{"delta":{"reasoning":"Let me think.","reasoning_content":"Still thinking."}}]}""",
            delta("  \n" + open + "secret plan"),
            delta(close + "It is "),
            delta("sunny."),
        ).joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n"
        StandIn { Reply(200, events, listOf("Content-Type: text/event-stream")) }.use { server ->
            val shown = mutableListOf<String>()
            val answer = ask(anotherAt(server.base)) { shown += it }
            assertEquals("It is sunny.", answer)
            for (text in shown) {
                assertFalse("thinking shown: $text", text.contains("secret", ignoreCase = true))
                assertFalse("thinking mark shown: $text", text.contains("think", ignoreCase = true))
                assertFalse("reasoning field shown: $text", text.contains("Still thinking", ignoreCase = true))
            }
            assertEquals("It is sunny.", shown.last())
        }
    }

    @Test
    fun `a redirect is never followed with the key`() = runBlocking {
        StandIn { Reply(200, answerBody("should not be reached")) }.use { second ->
            StandIn { Reply(302, "", listOf("Location: ${second.base}/chat/completions")) }.use { first ->
                val failure = assertThrows(OpenRouter.Failure::class.java) { runBlocking { ask(anotherAt(first.base, key = "sk-other")) } }
                assertEquals("${first.host} returned an error (302). Try again.", failure.message)
                // The first server saw the key; the one it pointed at never did.
                assertEquals("Bearer sk-other", first.seen.single().header("Authorization"))
                assertTrue(second.seen.isEmpty())
                // The models list follows none either.
                assertThrows(OpenRouter.Failure::class.java) { runBlocking { OpenRouter.models(AiAddress.read(first.base), "sk-other") } }
                assertTrue(second.seen.isEmpty())
            }
        }
    }

    @Test
    fun `a local service that is not answering says to check that it is running`() = runBlocking {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val prefs = anotherAt("http://127.0.0.1:$port/v1")
        val failure = assertThrows(OpenRouter.Failure::class.java) { runBlocking { ask(prefs) } }
        assertEquals("127.0.0.1:$port isn't answering. Check that it is running.", failure.message)
        assertTrue(failure.offline)
        // And the models list says the same.
        val models = assertThrows(OpenRouter.Failure::class.java) { runBlocking { OpenRouter.models(prefs.service, prefs.aiKey) } }
        assertEquals("127.0.0.1:$port isn't answering. Check that it is running.", models.message)
    }

    @Test
    fun `another service gets pictures as today, and no tools even when Ask is on`() {
        val plain = OpenRouter.body("llama3.2", "s", "p", webSearch = true, image = "data:image/jpeg;base64,AA", openRouter = false)
        assertTrue(plain.contains("\"image_url\""))
        assertTrue(plain.contains("\"data:image/jpeg;base64,AA\""))
        assertFalse(plain.contains("\"tools\""))
        assertFalse(plain.contains("\"reasoning\""))
        assertFalse(plain.contains("~deepseek"))
        // OpenRouter keeps both its web search tool and its reasoning fields.
        val openRouter = OpenRouter.body("~deepseek/deepseek-flash-latest", "s", "p", webSearch = true, openRouter = true)
        assertTrue(openRouter.contains("\"tools\""))
        assertTrue(openRouter.contains("\"reasoning\""))
    }

    @Test
    fun `models are listed once each in order, with the key only when its host has one`() = runBlocking {
        StandIn { Reply(200, """{"data":[{"id":"llama3.2"},{"id":" qwen2.5 "},{"id":"llama3.2"},{"id":""}]}""") }.use { server ->
            val service = AiAddress.read(server.base)
            assertEquals(listOf("llama3.2", "qwen2.5"), OpenRouter.models(service, ""))
            val seen = server.seen.single()
            assertEquals("GET", seen.method)
            assertEquals("/v1/models", seen.path)
            assertEquals(null, seen.header("Authorization"))
            OpenRouter.models(service, "sk-other")
            assertEquals("Bearer sk-other", server.seen.last().header("Authorization"))
        }
    }

    @Test
    fun `a models list that is wrong names the host`() = runBlocking {
        StandIn { Reply(404, """{"error":{"message":"not found"}}""") }.use { server ->
            val failure = assertThrows(OpenRouter.Failure::class.java) { runBlocking { OpenRouter.models(AiAddress.read(server.base), "") } }
            assertEquals("${server.host} didn't find that. Check the address and the model name in Settings › Translation.", failure.message)
        }
        assertEquals(emptyList<String>(), OpenRouter.modelsOf("not json"))
        assertEquals(emptyList<String>(), OpenRouter.modelsOf("""{"data":[]}"""))
    }
}
