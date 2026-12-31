// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.lifecycle.viewModelScope
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.ask.Recap
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.data.RecapRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/* AI features on [MainViewModel]: line translation, line explanations, game Q&A and recaps. */

fun MainViewModel.translateLine() {
    val line = opened ?: return
    if (_translation.value.busy) return
    // As the button says: "Translate again" once there is one, which the line as it was opened may not have yet.
    val again = _translation.value.text != null
    _translation.update { it.copy(busy = true, error = null, writing = null) }
    viewModelScope.launch {
        val answer = try {
            MainViewModel.TranslationState(
                app.translator.translate(line, again) { text -> _translation.update { if (it.busy && opened?.id == line.id) it.copy(writing = text) else it } },
            )
        } catch (e: OpenRouter.Failure) {
            MainViewModel.TranslationState(_translation.value.text, error = e.message)
        }
        // Another line may have been opened while this one was translated.
        if (opened?.id == line.id) _translation.value = answer
    }
}

/** Explains the open line, in place of any explanation and questions it has. */
fun MainViewModel.explainLine() {
    val line = opened ?: return
    if (_explanation.value.busy) return
    _explanation.update { it.copy(busy = true, error = null, asking = null, askError = null, writing = null) }
    viewModelScope.launch {
        val answer = try {
            MainViewModel.ExplainState(
                app.explainer.explain(line) { text -> _explanation.update { if (it.busy && opened?.id == line.id) it.copy(writing = text) else it } },
            )
        } catch (e: OpenRouter.Failure) {
            MainViewModel.ExplainState(_explanation.value.talk, error = e.message)
        }
        // Another line may have been opened while this one was asked about.
        if (opened?.id == line.id) _explanation.value = answer
    }
}

/** Asks [question] about the open line, after its explanation. */
fun MainViewModel.askLine(question: String) {
    val line = opened ?: return
    val asked = question.trim()
    val now = _explanation.value
    if (asked.isEmpty() || now.busy || now.talk == null || (now.asking != null && now.askError == null)) return
    _explanation.update { it.copy(asking = asked, askError = null, answering = null) }
    viewModelScope.launch {
        val answer = try {
            MainViewModel.ExplainState(
                app.explainer.ask(line, asked) { text ->
                    _explanation.update { if (it.asking == asked && it.askError == null && opened?.id == line.id) it.copy(answering = text) else it }
                },
            )
        } catch (e: OpenRouter.Failure) {
            _explanation.value.copy(askError = e.message, answering = null)
        }
        if (opened?.id == line.id) _explanation.value = answer
    }
}

/**
 * A line opened from over a game to have a question written about it: [lineId]'s page, or nothing
 * when the line is gone.
 */
fun MainViewModel.askFromGame(lineId: String?, then: (Boolean) -> Unit) {
    viewModelScope.launch {
        val line = lineId?.let { id -> withContext(Dispatchers.IO) { app.database.lines().byId(id) } }
        if (line != null) openLine(line)
        then(line != null)
    }
}

/** The key was changed: what was said of the old one is not true of it. */
fun MainViewModel.forgetKeyTest() {
    _keyTest.value = null
}

/** Settings › Translation's change: a new key, model or service forgets the test of the old one. */
fun MainViewModel.updateTranslation(change: (Prefs) -> Prefs) {
    val before = app.settings.prefs.value
    updatePrefs(change)
    val after = change(before)
    if (after.aiKey != before.aiKey || after.aiModel != before.aiModel || after.service != before.service) forgetKeyTest()
}

fun MainViewModel.testKey() {
    val start = app.settings.prefs.value
    _keyTest.value = true to "Testing ${start.aiName}…"
    viewModelScope.launch {
        val p = app.settings.prefs.value
        val said = try {
            val answer = OpenRouter.ask(
                p.aiKey, p.aiModel, Translator.system(p.translateInto), Translator.prompt("", emptyList(), TEST_LINE), service = p.service,
            )
            true to "Works: 「$TEST_LINE」 → “$answer”"
        } catch (e: OpenRouter.Failure) {
            false to (e.message ?: "")
        }
        // The key, model or service changed while it was asked: this is not what the new one would say.
        val now = app.settings.prefs.value
        _keyTest.value = if (now.aiKey == p.aiKey && now.aiModel == p.aiModel && now.service == p.service) said else null
    }
}

/** Asks another service which models it lists: `GET <address>/models`. Typing a model always works. */
fun MainViewModel.listAiModels() {
    val p = app.settings.prefs.value
    val service = p.service
    if (service.chat.isEmpty()) return
    _aiModels.value = MainViewModel.AiModelList(asking = true, at = p.aiAddress.trim())
    viewModelScope.launch {
        val found = try {
            val names = OpenRouter.models(service, p.aiKey)
            MainViewModel.AiModelList(
                names = names,
                why = if (names.isEmpty()) "Nothing is listed there. Type the model in." else null,
                at = p.aiAddress.trim(),
            )
        } catch (e: OpenRouter.Failure) {
            MainViewModel.AiModelList(why = e.message ?: "Couldn't list models.", at = p.aiAddress.trim())
        }
        // Another address was typed while they were asked: they are not its models.
        if (app.settings.prefs.value.aiAddress.trim() == found.at) _aiModels.value = found
    }
}

/** Ask opens on the game read last. */
fun MainViewModel.openAsk() = askGame(lines.value.firstOrNull()?.gameId ?: games.value.firstOrNull()?.id)

fun MainViewModel.askGame(gameId: String?) {
    _asking.value = MainViewModel.AskState(gameId)
    if (gameId == null) return
    viewModelScope.launch {
        val history = app.database.questions().recent(gameId)
        _asking.update { if (it.gameId == gameId) it.copy(history = history) else it }
    }
}

fun MainViewModel.ask(question: String, withScreen: Boolean) {
    val gameId = _asking.value.gameId ?: return
    if (_asking.value.busy || question.isBlank()) return
    val name = games.value.firstOrNull { it.id == gameId }?.title.orEmpty()
    _asking.update { it.copy(busy = true, error = null, question = question.trim(), writing = null) }
    viewModelScope.launch {
        val error = try {
            app.asker.ask(gameId, name, question, withScreen) { text -> _asking.update { if (it.busy && it.gameId == gameId) it.copy(writing = text) else it } }
            null
        } catch (e: OpenRouter.Failure) {
            e.message
        }
        val history = app.database.questions().recent(gameId)
        _asking.update { if (it.gameId == gameId) it.copy(history = history, busy = false, error = error, question = null, writing = null) else it }
    }
}

/** Recap opens on the game read last, and writes the story on when something has been read since the kept recap. */
fun MainViewModel.openRecap() = recapGame(lines.value.firstOrNull()?.gameId ?: games.value.firstOrNull()?.id)

private fun MainViewModel.writingRecap(gameId: String) = recapsWriting[gameId]?.isActive == true

fun MainViewModel.recapGame(gameId: String?, currentRecap: String? = null) {
    // One still being written for the game shows as being written.
    _recap.value = MainViewModel.RecapState(
        gameId,
        busy = gameId != null && writingRecap(gameId),
        talk = gameId?.let { app.recapper.talk(it) } ?: io.github.beesan.lfg.ask.Recapper.Talk(),
        currentRecap = currentRecap?.takeIf { it.isNotBlank() },
    )
    if (gameId == null) return
    viewModelScope.launch {
        val row = app.database.recaps().latest(gameId)
        showRecap(gameId, row)
        val newest = lines.value.firstOrNull { it.gameId == gameId }
        if (currentRecap.isNullOrBlank() && (row == null || newest?.id != row.lastLineId) && app.settings.prefs.value.aiReady) writeRecap()
    }
}

/** Opens Recap from over a game to write a follow-up question about it. */
fun MainViewModel.askRecapFromGame(gameId: String?, currentRecap: String?) {
    val target = gameId?.takeIf { it.isNotBlank() } ?: lines.value.firstOrNull()?.gameId ?: games.value.firstOrNull()?.id
    recapGame(target, currentRecap = currentRecap)
}

/** Asks a follow-up [question] about the current game's recap, spoiler-free from only what has been read. */
fun MainViewModel.askRecap(question: String) {
    val now = _recap.value
    val gameId = now.gameId ?: return
    val asked = question.trim()
    val talk = app.recapper.talk(gameId)
    if (asked.isEmpty() || talk.full || (now.asking != null && now.askError == null)) return
    val name = games.value.firstOrNull { it.id == gameId }?.title.orEmpty()
    _recap.update { it.copy(asking = asked, askError = null, answering = null) }
    viewModelScope.launch {
        val error = try {
            app.recapper.ask(gameId, name, asked, now.currentRecap) { text ->
                _recap.update { if (it.gameId == gameId && it.asking == asked && it.askError == null) it.copy(answering = text) else it }
            }
            null
        } catch (e: OpenRouter.Failure) {
            e.message
        }
        _recap.update {
            if (it.gameId != gameId) it
            else if (error != null) it.copy(askError = error, answering = null)
            else it.copy(asking = null, askError = null, answering = null)
        }
    }
}

/** Clears the follow-up chat on the current game's recap. */
fun MainViewModel.clearRecapTalk() {
    val gameId = _recap.value.gameId ?: return
    app.recapper.clearTalk(gameId)
    _recap.update { if (it.gameId == gameId) it.copy(asking = null, askError = null, answering = null) else it }
}

fun MainViewModel.writeRecap() {
    val gameId = _recap.value.gameId ?: return
    if (_recap.value.busy || writingRecap(gameId)) return
    val name = games.value.firstOrNull { it.id == gameId }?.title.orEmpty()
    _recap.update { it.copy(busy = true, error = null) }
    recapsWriting[gameId] = viewModelScope.launch {
        val row = try {
            app.recapper.write(gameId, name)
        } catch (e: OpenRouter.Failure) {
            recapsWriting.remove(gameId)
            _recap.update { if (it.gameId == gameId) it.copy(busy = false, error = e.message) else it }
            return@launch
        }
        // Done before it is shown, so the page no longer waits on it.
        recapsWriting.remove(gameId)
        showRecap(gameId, row)
    }
}

private fun MainViewModel.showRecap(gameId: String, row: RecapRow?) = _recap.update {
    if (it.gameId != gameId) return@update it
    // While one is being written for the game, the page still says so.
    val busy = writingRecap(gameId)
    if (row == null) return@update it.copy(busy = busy)
    it.copy(
        recap = Json.decodeFromString<Recap>(row.json), model = row.model,
        writtenAt = row.createdAt, busy = busy,
    )
}

private const val TEST_LINE = "新しい剣を手に入れた！"
