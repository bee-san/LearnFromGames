// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.anki.OwnNoteType
import io.github.beesan.lfg.ask.AiAddress
import io.github.beesan.lfg.ask.Asker
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.ask.PromptContext
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.capture.VoiceFinder
import io.github.beesan.lfg.core.Blocks
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.CharBox
import io.github.beesan.lfg.core.Furigana
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.Transfer
import io.github.beesan.lfg.core.Updates
import io.github.beesan.lfg.core.Wheel
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelAim
import io.github.beesan.lfg.core.WheelIcons
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.core.WheelSize
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.QuestionRow
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.LineWords
import io.github.beesan.lfg.dict.Pitch
import io.github.beesan.lfg.dict.PitchValue
import io.github.beesan.lfg.dict.Pronunciation
import io.github.beesan.lfg.games.GameTitle
import io.github.beesan.lfg.names.Cast
import io.github.beesan.lfg.names.Character
import io.github.beesan.lfg.names.CharacterDictionary
import io.github.beesan.lfg.names.DictSettings
import io.github.beesan.lfg.names.HONORIFIC_SUFFIXES
import io.github.beesan.lfg.names.Kana
import io.github.beesan.lfg.names.NameReadingsParser
import io.github.beesan.lfg.names.VnInfo
import io.github.beesan.lfg.names.Vndb
import io.github.beesan.lfg.ocr.ScreenAi
import io.github.beesan.lfg.ui.ButtonSounds
import io.github.beesan.lfg.ui.GameSounds
import io.github.beesan.lfg.ui.Headphones
import io.github.beesan.lfg.ui.loudness
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

private fun resource(name: String) = SharedCasesTest::class.java.getResourceAsStream(name)!!.readBytes()

internal val JsonElement.text get() = jsonPrimitive.content
internal val JsonElement.texts get() = jsonArray.map { it.text }
internal fun JsonObject.text(key: String) = getValue(key).text
internal fun JsonObject.yes(key: String) = getValue(key).jsonPrimitive.boolean

/** Runs every case of a file and says all that went wrong at once. [answer] gives what the case wants, then what the app makes of it. */
internal fun <T : JsonElement> each(file: String, answer: (T) -> Pair<Any?, Any?>) {
    val cases = Json.parseToJsonElement(resource("/cases/$file").decodeToString()).jsonObject.getValue("cases").jsonArray
    assertTrue("$file has no cases", cases.isNotEmpty())
    val wrong = cases.mapNotNull { case ->
        @Suppress("UNCHECKED_CAST")
        val (wanted, got) = answer(case as T)
        if (wanted == got) null else "$case\n    wanted $wanted\n    got    $got"
    }
    assertTrue("$file, ${wrong.size} of ${cases.size} wrong:\n${wrong.joinToString("\n")}", wrong.isEmpty())
}

/** The case's characters and words, told as the app tells them. */
internal fun told(case: JsonObject) = object : PromptContext {
    override suspend fun cast(gameId: String, lines: List<String>) =
        Cast.block(Cast.named(Cast.read((case["cast"] ?: JsonArray(emptyList())).toString()), lines.joinToString("\n")))

    override suspend fun words(line: GameLine): String {
        var at = 0
        val words = case["words"]?.jsonArray.orEmpty().map { it.jsonObject }.map { word ->
            val start = line.lineText.indexOf(word.text("text"), at)
            at = start + word.text("text").length
            LineWords.Word(start, at, word.text("form"), word.text("reading"))
        }
        return LineWords.block(line.lineText, words, Language.JAPANESE)
    }
}

/** The cases of `shared/test/cases`, which a second app runs too: see shared/README.md. */
class SharedCasesTest {

    private val own = OwnNoteType.read { File("../shared/assets/anki/$it").inputStream() }

    @Test
    fun ankiCard() = each<JsonObject>("anki_card.json") { case ->
        val card = case.getValue("card").jsonObject
        val (before, word, after) = card.getValue("line").texts
        val content = CardContent(
            expression = card.text("word"), reading = card.text("reading"),
            sentence = before + word + after, spanStart = before.length, spanEnd = before.length + word.length,
            senses = listOf(card.text("definition")).filter { it.isNotEmpty() }, gameName = card.text("game"),
        )
        fun sound(key: String) = card[key]?.let { "[sound:${it.text}]" }.orEmpty()
        val names = case["note_type"]?.texts ?: own.fields
        val filled = NoteTypes.fill(Family.OWN, names, content, card["picture"]?.let { "<img src=\"${it.text}\">" }.orEmpty(), sound("word_sound"), translation = card["translation"]?.text.orEmpty())
        // The sentence's sound comes after the card, into the field MediaAttacher asks for.
        NoteTypes.audioField(Family.OWN, names)?.let { filled[it] = sound("sentence_sound") }
        val fields = names.zip(filled).filter { it.second.isNotEmpty() }.toMap()
        (case.getValue("fields").jsonObject.mapValues { it.value.text } to case.getValue("tags").texts) to
            (fields to listOf(NoteTypes.OWN_TAG, NoteTypes.gameTag(content.gameName)))
    }

    @Test
    fun ankiTranslationField() = each<JsonObject>("anki_translation.json") { case ->
        val name = case.text("note_type")
        val fields = case.getValue("fields").texts
        val family = NoteTypes.family(name) ?: if (name == own.name) Family.OWN else Family.CUSTOM
        val mapping = if (family == Family.CUSTOM) NoteTypes.defaultMapping(family, fields) else emptyMap()
        case.text("field") to NoteTypes.translationField(family, fields, mapping)?.let { fields[it] }.orEmpty()
    }

    @Test
    fun ankiNoteTypeShowsEachOfItsFields() {
        val shown = Regex("""\{\{[#/^]?(\w+)\}\}""").findAll(own.front + own.back).map { it.groupValues[1] }.toSet()
        assertEquals(own.fields.toSet(), shown)
        assertTrue(own.fields.containsAll(own.addedLater))
    }

    @Test
    fun kana() = each<JsonObject>("kana.json") { case ->
        val text = case.text("text")
        fun yes(answer: Boolean) = if (answer) "yes" else "no"
        case.text("answer") to when (val rule = case.text("rule")) {
            "romaji" -> Kana.alphabetToKana(text)
            "hiragana" -> Kana.kataToHira(text)
            "katakana" -> Kana.hiraToKata(text)
            "has kanji" -> yes(Kana.containsKanji(text))
            "has Japanese" -> yes(Kana.containsJapanese(text))
            else -> error("no rule $rule")
        }
    }

    @Test
    fun vndbCharacters() = each<JsonObject>("vndb_characters.json") { case ->
        val wanted = case.getValue("character").jsonObject
        val got = Vndb.processCharacter(case.getValue("answer").jsonObject, case.text("novel"))
        listOf("id", "name", "original", "role").map { wanted.text(it) } + wanted.getValue("aliases").texts to
            got?.let { listOf(it.id, it.name, it.nameOriginal, it.role) + it.aliases }
    }

    @Test
    fun nameReadings() = each<JsonObject>("name_readings.json") { case ->
        val read = NameReadingsParser.generateNameReadings(case.text("original"), case.text("romanised"))
        listOf("full", "family", "given").map { case.text(it) } to listOf(read.full, read.family, read.given)
    }

    @Test
    fun nameForms() = each<JsonObject>("name_forms.json") { case ->
        val character = Character(
            id = "c1", name = case.text("romanised"), nameOriginal = case.text("original"), role = "main",
            aliases = case.getValue("aliases").texts,
        )
        val entries = CharacterDictionary.entries(VnInfo("", ""), listOf(character), DictSettings(honorifics = false))
        case.getValue("forms").jsonArray.map { it.texts } to entries.map { listOf(it[0].text, it[1].text) }
    }

    @Test
    fun nameSuffixes() {
        val ours = HONORIFIC_SUFFIXES.map { listOf(it.suffix, it.reading) }
        var at = 0
        each<JsonArray>("name_suffixes.json") { case -> case.texts to ours.getOrNull(at++) }
        assertEquals(at, ours.size)
    }

    @Test
    fun furigana() = each<JsonObject>("furigana.json") { case ->
        val word = case.text("word")
        val parts = ArrayList<List<String>>()
        var from = 0
        for (ruby in Furigana.divide(word, case.text("reading"))) {
            if (ruby.start > from) parts += listOf(word.substring(from, ruby.start), "")
            parts += listOf(word.substring(ruby.start, ruby.end), ruby.reading)
            from = ruby.end
        }
        if (from < word.length) parts += listOf(word.substring(from), "")
        case.getValue("parts").jsonArray.map { it.texts } to parts
    }

    @Test
    fun morae() = each<JsonObject>("morae.json") { case -> case.getValue("morae").texts to Pronunciation.morae(case.text("reading")) }

    @Test
    fun pitch() = each<JsonObject>("pitch.json") { case ->
        val value = PitchValue(case["drop"]?.jsonPrimitive?.int ?: 0, case["pattern"]?.text.orEmpty())
        val entry = Entry(expression = case.text("word"), reading = case.text("reading"), rules = case.text("rules"), pitches = listOf(Pitch("", listOf(value))))
        case.text("kind") to Pronunciation.categories(entry).joinToString()
    }

    @Test
    fun links() = each<JsonObject>("links.json") { case -> case.text("word") to EntryHtml.linkQuery(case.text("link")).orEmpty() }

    @Test
    fun titles() = each<JsonObject>("titles.json") { case ->
        case.yes("same") to (GameTitle.key(case.text("a")) == GameTitle.key(case.text("b")))
    }

    @Test
    fun versions() = each<JsonObject>("versions.json") { case ->
        case.yes("newer") to Updates.newer(case.text("offered"), case.text("installed"))
    }

    @Test
    fun screens() = each<JsonObject>("screens.json") { case ->
        fun numbers(b: Box) = JsonArray(listOf(b.left, b.top, b.right, b.bottom).map(::JsonPrimitive))
        val lines = ScreenAi.decode(resource("/screenai/${case.text("screen")}.pb")).map { line ->
            JsonObject(
                mapOf(
                    "text" to JsonPrimitive(line.text), "vertical" to JsonPrimitive(line.vertical),
                    "box" to numbers(line.box), "chars" to JsonPrimitive(line.chars.size),
                ),
            )
        }
        case.getValue("lines") to JsonArray(lines)
    }

    /** Pieces of text as a screen reader gives them, each character with an equal share of its row. */
    private fun rows(case: JsonObject) = case.getValue("rows").jsonArray.map { row ->
        val text = row.jsonObject.text("text")
        val (left, top, right, bottom) = row.jsonObject.getValue("box").jsonArray.map { it.jsonPrimitive.int }
        val vertical = row.jsonObject.yes("vertical")
        fun x(i: Int) = left + (right - left) * i / text.length
        fun y(i: Int) = top + (bottom - top) * i / text.length
        val chars = text.indices.map { CharBox(it, it + 1, if (vertical) Box(left, y(it), right, y(it + 1)) else Box(x(it), top, x(it + 1), bottom)) }
        TextLine(text, Box(left, top, right, bottom), chars, vertical)
    }

    @Test
    fun readingOrder() = each<JsonObject>("reading_order.json") { case ->
        case.text("text") to ScreenAi.ordered(rows(case)).joinToString("") { it.text }
    }

    @Test
    fun furiganaRows() = each<JsonObject>("furigana_rows.json") { case ->
        case.text("text") to Blocks.group(rows(case)).joinToString("") { it.text }
    }

    @Test
    fun voice() {
        val finder = File("../shared/assets/${VoiceFinder.ASSET}").inputStream().use(VoiceFinder::load)
        each<JsonObject>("voice.json") { case ->
            val chances = case["frames"]?.text?.map { if (it == '#') 0.9f else 0.1f }?.toFloatArray() ?: finder.probabilities(sound(case.text("sound")))
            val span = VoiceFinder.speechSpan(chances)
            case.getValue("speech").jsonArray.map { it.jsonPrimitive.int } to if (span == null) emptyList() else listOf(span.first, span.last + 1)
        }
    }

    private fun sound(name: String): FloatArray {
        val samples = ByteBuffer.wrap(resource("/$name")).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(samples.remaining()) { samples[it].toFloat() }
    }

    /**
     * The dictionary engine is native code, so this needs it built for the build machine.
     * tools/check.sh and CI do that and give its place as LFG_DICT_HOST; without it the test is skipped.
     */
    @Test
    fun lookup() {
        val engine = System.getenv("LFG_DICT_HOST")
        assumeTrue("LFG_DICT_HOST is not set", engine != null)
        val dir = kotlin.io.path.createTempDirectory("shared-lookup").toFile()
        fun run(vararg arguments: String): JsonObject {
            val process = ProcessBuilder(engine, *arguments).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val answer = process.inputStream.readBytes().decodeToString()
            assertEquals("$engine ${arguments.first()}", 0, process.waitFor())
            return Json.parseToJsonElement(answer).jsonObject
        }
        try {
            run("import", File("../shared/test/dictionary/mini.zip").path, dir.path)
            val dictionary = dir.listFiles()!!.single().path
            each<JsonObject>("lookup.json") { case ->
                val words = run("lookup", dictionary, case.text("text")).getValue("results").jsonArray.map { it.jsonObject }.map { word ->
                    val steps = word.getValue("trace").jsonArray.map { it.jsonObject.getValue("name") }
                    JsonObject(word.filterKeys { it in listOf("matched", "expression", "reading") } + ("steps" to JsonArray(steps)))
                }
                case.getValue("words") to JsonArray(words)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sounds() = each<JsonObject>("sounds.json") { case ->
        val name = case.text("sound")
        val own = if (name == "button") ButtonSounds.VOLUME else GameSounds.Sound.valueOf(name.uppercase()).volume
        val headphones = if (case.yes("headphones")) Headphones.QUIETER else 1f
        val got = loudness(own, case.getValue("percent").jsonPrimitive.int / 100f, headphones, case.yes("quieter"))
        fun Float.fine() = (this * 100_000).roundToInt()
        case.getValue("volume").jsonPrimitive.float.fine() to got.fine()
    }

    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.float

    @Test
    fun `where the wheel is aimed`() = each<JsonObject>("wheel_aim.json") { case ->
        val count = case.getValue("count").jsonPrimitive.int
        case.getValue("slice").jsonPrimitive.int to (WheelAim.slice(case.number("x"), case.number("y"), count, case.number("dead")) ?: -1)
    }

    @Test
    fun `how big a wheel is`() = each<JsonObject>("wheel_size.json") { case ->
        val count = case.getValue("count").jsonPrimitive.int
        (case.number("outer") to case.number("inner")) to (WheelSize.outer(count) to WheelSize.inner(count))
    }

    @Test
    fun `saved wheels`() = each<JsonObject>("wheel_saved.json") { case ->
        val wanted = (case.getValue("tiles") as? JsonArray)?.texts
        wanted to WheelSet.decode(case.text("saved"))?.top?.slices?.map { it.action.id }
    }

    @Test
    fun `a wheel's slices changed`() = each<JsonObject>("wheel_edit.json") { case ->
        fun tiles(key: String) = case.getValue(key).jsonArray.texts
        val before = WheelSet(mapOf(WheelSet.TOP to Wheel("Wheel", tiles("tiles").map { WheelSlice(WheelAction.of(it)!!) })))
        val (after, at) = when (val change = case.text("do")) {
            "add" -> before.add(WheelSet.TOP, WheelAction.of(case.text("tile"))!!)
            "remove" -> before.remove(WheelSet.TOP, case.getValue("slice").jsonPrimitive.int) to -1
            "move" -> before.move(WheelSet.TOP, case.getValue("slice").jsonPrimitive.int, case.getValue("by").jsonPrimitive.int)
            else -> error("no change called $change")
        }
        val saved = after.encode()
        listOf(tiles("then"), tiles("then"), case.getValue("at").jsonPrimitive.int, case.text("saved")) to
            listOf(after.top.slices.map { it.action.id }, WheelSet.decode(saved)?.top?.slices?.map { it.action.id }, at, saved)
    }

    @Test
    fun `wheels inside the wheel`() = each<JsonObject>("wheel_inside.json") { case ->
        val change = case["do"]?.text
        val id = case["in"]?.text.orEmpty()
        val slice = case["slice"]?.jsonPrimitive?.int ?: 0
        val typed = case["text"]?.text.orEmpty()
        val read = WheelSet.decode(case.text("saved"))
        val after = when (change) {
            null -> read
            "new" -> read!!.add(id, WheelAction.WHEEL).first
            "rename" -> read!!.rename(id, typed)
            "remove" -> read!!.remove(id, slice)
            "icon" -> read!!.edit(id, slice) { it.copy(icon = typed, glyph = "") }
            "glyph" -> read!!.edit(id, slice) { was ->
                WheelIcons.lastGlyph(typed).let { if (it.isEmpty()) was.copy(glyph = "") else was.copy(glyph = it, icon = "") }
            }
            else -> error("no change called $change")
        }
        val says = after?.level(WheelSet.TOP)?.filter { it.action == WheelAction.WHEEL }?.map { "${it.label}: ${it.about}" }
        (case.getValue("then").jsonPrimitive.contentOrNull to (case.getValue("says") as? JsonArray)?.texts) to (after?.encode() to says)
    }

    @Test
    fun `a transfer file between the apps`() = each<JsonObject>("transfer.json") { case ->
        val wanted = case.getValue("then").jsonPrimitive.contentOrNull to case["settings"] as? JsonObject
        val read = Transfer.decode(case.text("file"))
        wanted to (read?.encode() to read?.settings?.json())
    }

    @Test
    fun `the wheel's icons`() {
        val found = Json.parseToJsonElement(resource("/cases/wheel_icons.json").decodeToString()).jsonObject.getValue("cases").jsonArray
            .associate { it.jsonObject.text("icon") to it.jsonObject.text("path") }
        assertEquals("Run tools/wheel_web_data.py", WheelIcons.LFG + WheelIcons.MORE, found)
    }

    @Test
    fun `the wheel's tiles`() {
        val found = Json.parseToJsonElement(resource("/cases/wheel_tiles.json").decodeToString()).jsonObject.getValue("cases").jsonArray
            .map { it.jsonObject }.map { Triple(it.text("tile"), it.text("label"), it.text("icon")) }
        val own = WheelAction.entries.mapNotNull { tile -> WheelIcons.LFG[tile.id]?.let { Triple(tile.id, tile.label, it) } }
        assertEquals("Run tools/wheel_web_data.py", own, found)
    }

    @Test
    fun colours() {
        val list = Json.parseToJsonElement(resource("/cases/colours.json").decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        fun hex(colour: Int) = "#%06x".format(colour and 0xFFFFFF)
        assertEquals(list.map { it.text("id") to it.text("name") }.distinct(), Palette.SCHEMES)
        for ((scheme, _) in Palette.SCHEMES) {
            val lines = list.filter { it.text("id") == scheme }
            assertEquals(scheme, lines.singleOrNull()?.yes("dark"), Palette.fixed(scheme))
            for (line in lines) {
                val p = Palette.of(scheme, if (line.yes("dark")) Palette.THEME_DARK else Palette.THEME_LIGHT, systemDark = false)
                val own = mapOf(
                    "bg" to p.bg, "surface" to p.surface, "sunken" to p.sunken, "border" to p.border, "borderStrong" to p.borderStrong,
                    "text" to p.text, "dim" to p.dim, "accent" to p.accent, "fill" to p.fill, "onFill" to p.onFill, "soft" to p.soft,
                    "ok" to p.ok, "okSoft" to p.okSoft, "warn" to p.warn, "error" to p.error,
                    "ringTime" to p.ringTime, "ringChars" to p.ringChars, "ringCards" to p.ringCards,
                    "chip" to p.chip, "freqName" to p.freqName, "freqNameText" to p.freqNameText,
                )
                assertEquals("$scheme, dark ${p.dark}", line.filterKeys { it !in setOf("id", "name", "dark") }.mapValues { it.value.text }, own.mapValues { hex(it.value) })
            }
        }
    }

    /** Where this app has the key and the model, and what it calls the service in use (its host, or OpenRouter). */
    private fun JsonObject.said(key: String) = text(key)
        .replace("{settings}", "Settings › Translation")
        .replace("{host}", this["host"]?.text.orEmpty())

    @Test
    fun aiRequest() = each<JsonObject>("ai_request.json") { case ->
        val body = Json.parseToJsonElement(
            OpenRouter.body(case.text("model"), case.text("system"), case.text("prompt"), webSearch = "search" in case, image = case["image"]?.text),
        ).jsonObject
        // What OpenRouter.request adds when the answer is shown as it comes.
        case.getValue("sent") to JsonObject(body + ("stream" to JsonPrimitive(true)))
    }

    @Test
    fun aiStream() = each<JsonObject>("ai_stream.json") { case ->
        // A byte at a time, as a slow connection may give them.
        val bytes = object : ByteArrayInputStream(case.text("stream").encodeToByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 1))
        }
        val got = try {
            OpenRouter.answer(OpenRouter.streamed(bytes.bufferedReader().lineSequence(), {})) to ""
        } catch (e: OpenRouter.Failure) {
            "" to e.message
        }
        (case.text("answer") to case.said("error")) to got
    }

    @Test
    fun aiSources() = each<JsonObject>("ai_sources.json") { case ->
        case.getValue("sources").jsonArray.map { it.jsonObject.text("url") to it.jsonObject.text("title") } to
            OpenRouter.sources(OpenRouter.streamed(case.text("stream").lineSequence(), {})).map { it.url to it.title }
    }

    @Test
    fun aiErrors() = each<JsonObject>("ai_errors.json") { case ->
        case.said("why") to OpenRouter.failure(case.getValue("status").jsonPrimitive.int, OpenRouter.errorMessage(case.text("body")))
    }

    @Test
    fun aiAddress() = each<JsonObject>("ai_address.json") { case ->
        val address = AiAddress.read(case.text("typed"))
        if ("chat" in case) {
            listOf(case.text("host"), case.text("chat"), case.text("models")) to listOf(address.host, address.chat, address.models)
        } else {
            listOf(case.text("why")) to listOf((address as? AiAddress.Bad)?.why ?: "accepted")
        }
    }

    @Test
    fun aiServiceRequest() = each<JsonObject>("ai_service_request.json") { case ->
        val body = Json.parseToJsonElement(
            OpenRouter.body(
                case.text("model"), case.text("system"), case.text("prompt"),
                talk = case["talk"]?.texts.orEmpty(), openRouter = case.text("service") == "openrouter",
            ),
        ).jsonObject
        // What OpenRouter.request adds when the answer is shown as it comes.
        case.getValue("sent") to JsonObject(body + ("stream" to JsonPrimitive(true)))
    }

    @Test
    fun aiServiceStream() = each<JsonObject>("ai_service_stream.json") { case ->
        val host = case["host"]?.text.orEmpty()
        // A byte at a time, as a slow connection may give them.
        val bytes = object : ByteArrayInputStream(case.text("stream").encodeToByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 1))
        }
        val got = try {
            OpenRouter.answer(OpenRouter.streamed(bytes.bufferedReader().lineSequence(), {}, host), host) to ""
        } catch (e: OpenRouter.Failure) {
            "" to e.message
        }
        (case.text("answer") to case.said("error")) to got
    }

    @Test
    fun aiServiceErrors() = each<JsonObject>("ai_service_errors.json") { case ->
        val host = case["host"]?.text.orEmpty()
        val status = case.getValue("status").jsonPrimitive.int
        val got = if (status == 0) OpenRouter.unreached(host)
        else OpenRouter.failure(status, OpenRouter.errorMessage(case["body"]?.text.orEmpty()), host)
        case.said("why") to got
    }

    private fun line(case: JsonObject) = GameLine(
        id = "a", gameId = "g", gameName = case.text("game"), lineText = case.text("line"),
        timestamp = 0.0, createdAt = 0, lastModified = 0, source = "ocr", charCount = 0,
    )

    @Test
    fun aiTranslate() = each<JsonObject>("ai_translate.json") { case ->
        val prompt = runBlocking { Translator.fullPrompt(told(case), line(case), case.getValue("before").texts, Language.JAPANESE) }
        listOf(case.text("system"), case.text("prompt")) to listOf(Translator.system(case.text("into")), prompt)
    }

    @Test
    fun aiAsk() = each<JsonObject>("ai_ask.json") { case ->
        // Put together as Asker.ask does, which needs the database.
        val read = case.getValue("read").texts.takeLast(Asker.LINES)
        val earlier = case.getValue("earlier").jsonArray.map { it.jsonObject }.takeLast(Asker.EARLIER).map {
            QuestionRow(gameId = "g", question = it.text("question"), answer = it.text("answer"), sources = "", withScreen = false, model = "m", createdAt = 0)
        }
        val prompt = Asker.prompt(case.text("game"), read, earlier, case.text("question"), case.yes("picture")) +
            runBlocking { told(case).askCast("g", read, case.text("question")) }
        listOf(case.text("system"), case.text("prompt")) to listOf(Asker.system(case.text("into")), prompt)
    }

    @Test
    fun aiExplain() = each<JsonObject>("ai_explain.json") { case ->
        val line = line(case)
        val before = case.getValue("before").texts
        // Put together as Explainer.fullPrompt does, which needs the database.
        val prompt = runBlocking { Explainer.prompt(line.gameName, before, line.lineText) + told(case).cast("g", before + line.lineText) + told(case).words(line) }
        listOf(case.text("system"), case.text("prompt")) to listOf(Explainer.system(case.text("into")), prompt)
    }

    @Test
    fun aiExplainNext() = each<JsonObject>("ai_explain_next.json") { case ->
        val so = Explainer.Conversation(case.text("explanation"), case.getValue("turns").jsonArray.map { it.jsonObject }.map { Explainer.Turn(it.text("question"), it.text("answer")) })
        val body = OpenRouter.body("m", Explainer.followUp(case.text("into")), case.text("prompt"), talk = Explainer.talk(so, case.text("question")))
        (case.yes("full") to case.getValue("messages")) to (so.full to Json.parseToJsonElement(body).jsonObject["messages"])
    }

    @Test
    fun aiExplainAnswer() = each<JsonObject>("ai_explain_answer.json") { case ->
        val answer = case.text("answer")
        // Without repeats: what is on the screen changes only when there is more to show.
        val shown = answer.indices.map { Explainer.shown(answer.take(it + 1)) }.let { all -> all.filterIndexed { i, text -> i == 0 || text != all[i - 1] } }
        Triple(case.text("text"), case.getValue("questions").texts, case["shown"]?.texts) to
            Explainer.split(answer).let { (text, questions) -> Triple(text, questions, shown.takeIf { "shown" in case }) }
    }
}
