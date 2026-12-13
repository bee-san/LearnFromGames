// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Gets a file's text from the web; throws IOException when it cannot, with HTTP 404 as [GuideMissing]. */
fun interface GuideFetch {
    fun get(url: String): String

    /** A picture's bytes. */
    fun bytes(url: String): ByteArray = get(url).toByteArray()
}

/** The file is not there. */
class GuideMissing(url: String) : IOException("Not found: $url")

/**
 * VN-Guide's files, fetched from GitHub and kept in [dir] so a guide keeps
 * working offline: the list of games, and each game's guide and routes as
 * VN-Guide wrote them. Everything here blocks: call it off the main thread.
 */
class GuideLibrary(
    private val dir: File,
    private val fetch: GuideFetch = HttpGuideFetch(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val catalogueFile get() = File(dir, "catalogue.json")

    private fun gameDir(slug: String): File {
        require(GuideFormat.safeId(slug)) { "Not a guide's folder: $slug" }
        return File(dir, slug)
    }

    private fun fresh(file: File) = file.isFile && now() - file.lastModified() < REFRESH_MS

    /**
     * The games VN-Guide has guides for. The copy kept is used for a day;
     * [refresh] asks GitHub at once. Offline, the copy kept is used however
     * old, and with none the error is thrown. Without [online], only the copy
     * kept is read: an empty list when there is none.
     */
    fun catalogue(refresh: Boolean = false, online: Boolean = true): List<GuideGame> {
        val kept = catalogueFile.takeIf { it.isFile }?.let { runCatching { readCatalogue(it.readText()) }.getOrNull() }
        if (!online) return kept.orEmpty()
        if (kept != null && !refresh && fresh(catalogueFile)) return kept
        return try {
            fetchCatalogue().also { games ->
                write(catalogueFile, buildJsonArray {
                    for (g in games) add(buildJsonObject { put("slug", g.slug); put("vndb", g.vndbId); put("title", g.title); put("alttitle", g.alttitle) })
                }.toString())
            }
        } catch (e: Exception) {
            kept ?: throw e
        }
    }

    private fun readCatalogue(text: String): List<GuideGame> = (kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonArray).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        fun s(key: String) = (o[key] as? JsonPrimitive)?.content.orEmpty()
        GuideGame(s("slug"), s("vndb"), s("title"), s("alttitle")).takeIf { GuideFormat.safeId(it.slug) && GuideFormat.vndbId(it.vndbId) }
    }

    /** games.json, VN-Guide's older list, and the folders listed by catalog.json beside it: the newer way a game is added. */
    private fun fetchCatalogue(): List<GuideGame> {
        val legacy = try {
            GuideFormat.legacyCatalogue(fetch.get(RAW + "games.json"))
        } catch (_: GuideMissing) {
            emptyList()
        }
        val known = legacy.mapTo(HashSet()) { it.slug }
        val folders = try {
            GuideFormat.foldersInTree(fetch.get(TREE))
        } catch (e: Exception) {
            // The older list alone still finds most games.
            if (legacy.isEmpty()) throw e
            emptyList()
        }
        val added = folders.filter { it !in known }
        val pool = Executors.newFixedThreadPool(minOf(6, maxOf(1, added.size)))
        val found = try {
            val jobs: List<Future<GuideGame?>> = added.map { slug ->
                pool.submit<GuideGame?> { GuideFormat.catalogEntry(slug, fetch.get(raw(slug, "catalog.json"))) }
            }
            jobs.mapNotNull { runCatching { it.get() }.getOrNull() }
        } finally {
            pool.shutdown()
        }
        val all = LinkedHashMap<String, GuideGame>()
        (legacy + found).forEach { all.putIfAbsent(it.vndbId, it) }
        if (all.isEmpty()) throw GuideException("VN-Guide lists no games.")
        return all.values.sortedBy { it.title.lowercase() }
    }

    /** The guide in VN-Guide's folder [slug]: the copy kept, else fetched. [refresh] fetches it anew. */
    fun guide(slug: String, refresh: Boolean = false): Guide = GuideFormat.guide(file(slug, "guide.json", refresh))

    /** A route's steps. */
    fun steps(slug: String, routeId: String, refresh: Boolean = false): List<GuideStep> {
        require(GuideFormat.safeId(routeId)) { "Not a route: $routeId" }
        return GuideFormat.route(file(slug, "route_$routeId.json", refresh))
    }

    /** A route's [portrait] (a picture on VNDB), kept beside its guide; null when it cannot be had, or [online] is false and none is kept. */
    fun portrait(slug: String, portrait: String, online: Boolean = true): ByteArray? {
        if (!GuideFormat.portraitUrl.matches(portrait)) return null
        val file = File(gameDir(slug), GuideFormat.portraitFile(portrait))
        if (file.isFile) return file.readBytes()
        if (!online) return null
        val bytes = fetch.bytes(portrait)
        if (!isPicture(bytes)) throw IOException("Not a picture: $portrait")
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
        return bytes
    }

    private fun isPicture(bytes: ByteArray): Boolean = bytes.size in 64..HttpGuideFetch.MAX_BYTES && (
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() ||
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() ||
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF"
        )

    /** Whether the copies kept of a guide are more than a day old, and worth fetching again. */
    fun stale(slug: String, routeId: String): Boolean =
        !fresh(File(gameDir(slug), "guide.json")) || !fresh(File(gameDir(slug), "route_$routeId.json"))

    /**
     * Fetches every game's guide and all its routes, so any of them works
     * offline later. A copy kept less than a day ago is left as it is. Returns
     * how many files were fetched; throws, after fetching all it could, when
     * any could not be, so it is tried again (one that is not there does not count).
     */
    fun keepAll(): Int {
        val games = catalogue()
        val failed = java.util.concurrent.atomic.AtomicInteger()
        val pool = Executors.newFixedThreadPool(4)
        val fetched = try {
            val jobs = games.map { game ->
                pool.submit<Int> {
                    var n = 0
                    fun keep(file: File, get: (Boolean) -> Unit) {
                        if (fresh(file)) return
                        val got = runCatching { get(true) }
                        when {
                            got.isSuccess && fresh(file) -> n++
                            // Listed with no such file: nothing to try again.
                            got.exceptionOrNull() is GuideMissing -> {}
                            else -> failed.incrementAndGet()
                        }
                    }
                    keep(File(gameDir(game.slug), "guide.json")) { guide(game.slug, refresh = it) }
                    val guide = runCatching { guide(game.slug) }.getOrNull() ?: return@submit n
                    for (route in guide.routes) {
                        if (!GuideFormat.safeId(route.id)) continue
                        keep(File(gameDir(game.slug), "route_${route.id}.json")) { steps(game.slug, route.id, refresh = it) }
                        // A portrait never changes: fetched once.
                        if (route.portrait.isNotEmpty() && !File(gameDir(game.slug), GuideFormat.portraitFile(route.portrait)).isFile) {
                            keep(File(gameDir(game.slug), GuideFormat.portraitFile(route.portrait))) { portrait(game.slug, route.portrait) }
                        }
                    }
                    n
                }
            }
            jobs.sumOf { runCatching { it.get() }.getOrDefault(0) }
        } finally {
            pool.shutdown()
        }
        if (failed.get() > 0) throw IOException("${failed.get()} of VN-Guide's files couldn't be fetched.")
        return fetched
    }

    /**
     * Takes in guides copied to [from] over USB, for a device with no internet:
     * a catalogue.json in the form kept here (its games added to the list) and
     * folders of guide.json and route_*.json. Only what reads as VN-Guide's is
     * taken; [from] is emptied after, and a file older than the copy kept is passed over. Returns how many files were taken.
     */
    fun importFrom(from: File): Int {
        if (!from.isDirectory) return 0
        var taken = 0
        File(from, "catalogue.json").takeIf { it.isFile && !(catalogueFile.isFile && catalogueFile.lastModified() >= it.lastModified()) }?.let { file ->
            val added = runCatching { readCatalogue(file.readText()) }.getOrNull().orEmpty()
            if (added.isNotEmpty()) {
                val all = LinkedHashMap<String, GuideGame>()
                (catalogue(online = false) + added).forEach { all[it.vndbId] = it }
                write(catalogueFile, buildJsonArray {
                    for (g in all.values.sortedBy { it.title.lowercase() }) add(buildJsonObject { put("slug", g.slug); put("vndb", g.vndbId); put("title", g.title); put("alttitle", g.alttitle) })
                }.toString())
                taken++
            }
        }
        for (folder in from.listFiles().orEmpty()) {
            if (!folder.isDirectory || !GuideFormat.safeId(folder.name)) continue
            for (file in folder.listFiles().orEmpty()) {
                val name = file.name
                if (name.startsWith("portrait_") && Regex("^portrait_\\d{1,4}_\\d{1,9}\\.(?:jpg|webp|png)$").matches(name)) {
                    val kept = File(gameDir(folder.name), name)
                    if (kept.isFile || file.length() > HttpGuideFetch.MAX_BYTES) continue
                    val bytes = file.readBytes()
                    if (!isPicture(bytes)) continue
                    kept.parentFile?.mkdirs()
                    kept.writeBytes(bytes)
                    taken++
                    continue
                }
                val isGuide = name == "guide.json"
                val isRoute = name.startsWith("route_") && name.endsWith(".json") && GuideFormat.safeId(name.removeSurrounding("route_", ".json"))
                if (!file.isFile || !(isGuide || isRoute) || file.length() > HttpGuideFetch.MAX_BYTES) continue
                // A copy kept since is newer: a folder pushed by adb can't be emptied by the app, and is seen again.
                val kept = File(gameDir(folder.name), name)
                if (kept.isFile && kept.lastModified() >= file.lastModified()) continue
                val text = file.readText()
                if (runCatching { if (isGuide) GuideFormat.guide(text) else GuideFormat.route(text) }.isFailure) continue
                write(kept, text)
                taken++
            }
        }
        from.deleteRecursively()
        return taken
    }

    private fun file(slug: String, name: String, refresh: Boolean): String {
        val file = File(gameDir(slug), name)
        if (!refresh && file.isFile) return file.readText()
        return try {
            val text = fetch.get(raw(slug, name))
            // Only what reads as VN-Guide's is kept.
            if (name == "guide.json") GuideFormat.guide(text) else GuideFormat.route(text)
            write(file, text)
            text
        } catch (e: Exception) {
            if (file.isFile) file.readText() else throw e
        }
    }

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(text)
        if (!part.renameTo(file)) {
            file.delete()
            part.renameTo(file)
        }
    }

    companion object {
        const val SITE = "https://kanjieater.github.io/VN-Guide/"

        /** The owner's fork of kanjieater's VN-Guide: upstream's guides and the owner's own (Clannad). */
        const val RAW = "https://raw.githubusercontent.com/bee-san/VN-Guide/main/"
        const val TREE = "https://api.github.com/repos/bee-san/VN-Guide/git/trees/main?recursive=1"

        /** A file's address: a folder named in Japanese (マブラヴ-altered-fable) is escaped, or GitHub answers 400. */
        fun raw(slug: String, name: String): String =
            RAW + java.net.URLEncoder.encode(slug, "UTF-8").replace("+", "%20") + "/" + name

        /** How long a copy kept is used before it is fetched again. */
        const val REFRESH_MS = 24 * 60 * 60 * 1000L

        /** A route changed upstream starts again from its first step: the place in the old one may not mean the same. */
        fun fingerprint(steps: List<GuideStep>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (s in steps) digest.update((s.kind.name + "\u0000" + s.text + "\u0001").toByteArray())
            return digest.digest().take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Fetches over HTTPS from GitHub, at most [MAX_BYTES], with no redirects. */
class HttpGuideFetch : GuideFetch {
    override fun get(url: String): String = bytes(url, "application/json").toString(Charsets.UTF_8)

    override fun bytes(url: String): ByteArray = bytes(url, "*/*")

    private fun bytes(url: String, accept: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 12_000
                useCaches = false
                setRequestProperty("User-Agent", "LearnFromGames")
                setRequestProperty("Accept", accept)
            }
            val status = connection.responseCode
            if (status == 404) throw GuideMissing(url)
            if (status !in 200..299) throw IOException("VN-Guide couldn't be fetched (HTTP $status).")
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException("A guide's file is too large.")
                }
                out.toByteArray()
            }
            return bytes
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}
