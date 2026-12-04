// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.beesan.lfg.App
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.core.GameWelcome
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.Shortcut
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.games.Covers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent modal activity shown over a game the first time LFG sees it:
 * asks whether to use LFG on it, and if so confirms its name and checks VNDB
 * for character names before reading begins.
 */
class GameWelcomeActivity : ComponentActivity() {
    private val app get() = application as App
    private var ui by mutableStateOf<GameWelcomeUi?>(null)
    private var steamAppId = ""
    private var searchJob: Job? = null
    private var answered = false
    private var currentGameId = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        showing = true
        load(intent.getStringExtra(EXTRA_GAME_ID))

        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle()
            val palette = Palette.of(prefs.colours, prefs.theme, isSystemInDarkTheme())
            if (Lfg.palette != palette) Lfg.palette = palette
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
            val state = ui
            if (state != null) {
                BackHandler {
                    if (state.saving) return@BackHandler
                    if (state.step == 2) ui = state.copy(step = 1)
                    else dismissForNow()
                }
                ClickSounds(prefs.buttonSounds) {
                    GameWelcomeScreen(
                        ui = state,
                        onUseLfg = ::enterDetails,
                        onDeclineLfg = ::declineGame,
                        onDismiss = ::dismissForNow,
                        onBack = { ui = state.copy(step = 1) },
                        onTitleChange = { typed -> ui = ui?.copy(title = typed) },
                        onSearchVn = { q -> runVnCheck(q) },
                        onSelectVn = { id -> ui = ui?.copy(selectedVnId = id) },
                        onConfirm = ::confirmGame,
                    )
                }
            }
        }
    }

    /**
     * The LFG shortcut is pressed over the game out of habit: Android would take its stick clicks, Start or Select
     * for a press of the focused choice and answer for the player. They are swallowed; A, B and the D-pad still answer.
     */
    // Lint takes Activity's own dispatchKeyEvent for androidx.core's restricted one of the same name.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val (first, second) = Shortcut.keys(app.settings.prefs.value.shortcut)
        if (event.keyCode in PRESSING && (event.keyCode == first || event.keyCode == second)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val nextId = intent.getStringExtra(EXTRA_GAME_ID)
        if (!nextId.isNullOrEmpty() && nextId != currentGameId) load(nextId)
    }

    override fun onDestroy() {
        showing = false
        if (!answered && currentGameId.isNotEmpty() && isFinishing) {
            LfgAccessibilityService.snoozeWelcome(currentGameId)
        }
        super.onDestroy()
    }

    private fun load(gameId: String?) {
        if (gameId.isNullOrEmpty()) {
            finish()
            return
        }
        currentGameId = gameId
        answered = false
        searchJob?.cancel()
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val game = app.database.games().byId(gameId) ?: return@withContext null
                val hostLabel = if (game.detected.isNotEmpty()) {
                    app.database.games().byPackage(game.packageName)?.title ?: appLabel(game.packageName)
                } else {
                    null
                }
                val steam = Covers.steamAppId(this@GameWelcomeActivity, game.id)
                val cover = Covers.steamHeader(this@GameWelcomeActivity, game)
                val icon = if (cover == null) Covers.appIcon(this@GameWelcomeActivity, game, ICON_PX) else null
                val linkedBuilt = game.linkedVn?.takeIf { app.characterNames.isBuilt(it) }?.let { setOf(it) }.orEmpty()
                Triple(game, Triple(hostLabel, steam, linkedBuilt), cover to icon)
            }
            if (loaded == null) {
                finish()
                return@launch
            }
            val (game, meta, art) = loaded
            val (hostLabel, steam, linkedBuilt) = meta
            steamAppId = steam
            val prefs = app.settings.prefs.value
            ui = GameWelcomeUi(
                game = game,
                hostLabel = hostLabel,
                steamCover = art.first,
                appIcon = art.second,
                japanese = prefs.learning.japanese,
                usesController = prefs.usesController,
                step = 1,
                title = game.title,
                selectedVnId = game.linkedVn,
                builtIds = linkedBuilt,
            )
        }
    }

    private fun enterDetails() {
        val current = ui ?: return
        ui = current.copy(step = 2)
        if (current.japanese && !current.searched && !current.searching) {
            runVnCheck(current.title)
        }
    }

    private fun runVnCheck(query: String) {
        val current = ui ?: return
        val q = query.trim()
        if (q.isEmpty()) return
        searchJob?.cancel()
        ui = current.copy(searching = true, error = null, lastQuery = q)
        searchJob = lifecycleScope.launch {
            val result = runCatching { app.characterNames.checkForGame(current.game, q, steamAppId) }
            val err = result.exceptionOrNull()
            if (err is CancellationException) return@launch
            val check = result.getOrNull()
            if (check != null) {
                val built = withContext(Dispatchers.IO) {
                    check.results.mapNotNull { vn -> vn.id.takeIf { app.characterNames.isBuilt(it) } }.toSet()
                }
                val latest = ui ?: return@launch
                val picked = GameWelcome.initialSelection(
                    linkedVn = latest.game.linkedVn.takeIf { q.equals(latest.game.title.trim(), ignoreCase = true) },
                    match = check.match,
                    results = check.results,
                )
                ui = latest.copy(
                    searching = false,
                    searched = true,
                    results = check.results,
                    match = check.match,
                    selectedVnId = picked,
                    builtIds = built,
                    error = null,
                )
            } else {
                val latest = ui ?: return@launch
                ui = latest.copy(
                    searching = false,
                    searched = true,
                    error = err?.message?.takeIf { it.isNotBlank() } ?: "Couldn't reach VNDB right now. You can link it later in Settings.",
                )
            }
        }
    }

    private fun declineGame() {
        val current = ui ?: return
        if (current.saving) return
        ui = current.copy(saving = true)
        answered = true
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                app.database.games().setReadingWelcomed(current.game.id, Game.READ_OFF, true)
            }
            LfgAccessibilityService.clearSnoozeWelcome(current.game.id)
            LfgAccessibilityService.gamesChanged = true
            finish()
        }
    }

    private fun confirmGame() {
        val current = ui ?: return
        if (current.saving) return
        val newTitle = current.title.trim().ifEmpty { current.game.title }
        ui = current.copy(saving = true)
        answered = true
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val latest = app.database.games().byId(current.game.id) ?: current.game
                val keepReading = if (latest.reading == Game.READ_ON) Game.READ_ON else Game.READ_AUTO
                val updated = latest.copy(title = newTitle, reading = keepReading, welcomed = true)
                app.database.games().update(updated)
                if (latest.title != newTitle) {
                    app.database.games().renameLines(updated.id, newTitle)
                    app.database.games().renameNotes(updated.id, newTitle)
                }
                if (current.japanese) {
                    val chosenId = current.selectedVnId
                    when {
                        chosenId != null -> {
                            val vn = current.results.firstOrNull { it.id == chosenId }
                            val title = vn?.let { it.alttitle ?: it.title }
                            val how = if (chosenId == latest.linkedVn && latest.vndbHow.isNotEmpty()) {
                                latest.vndbHow
                            } else {
                                GameWelcome.howFor(chosenId, current.match)
                            }
                            app.characterNames.link(updated, chosenId, how, title)
                        }
                        // Only mark as "not a visual novel" when VNDB actually responded cleanly (not on offline/network error).
                        current.searched && current.error == null -> {
                            app.characterNames.decline(updated)
                        }
                    }
                }
            }
            LfgAccessibilityService.clearSnoozeWelcome(current.game.id)
            LfgAccessibilityService.gamesChanged = true
            finish()
        }
    }

    private fun dismissForNow() {
        if (currentGameId.isNotEmpty()) LfgAccessibilityService.snoozeWelcome(currentGameId)
        answered = true
        finish()
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) {
        packageName
    }

    companion object {
        private const val TAG = "LfgGameWelcome"
        private const val EXTRA_GAME_ID = "game_id"
        private const val ICON_PX = 96

        /** Buttons Android turns into a press of the focused control when nothing takes them. */
        private val PRESSING = setOf(
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
        )

        /** True while the first-time game screen is open. */
        @Volatile
        var showing: Boolean = false
            private set

        /** Opens the first-time screen for [gameId] over the game on [displayId]. */
        fun launch(context: Context, gameId: String, displayId: Int): Boolean {
            val intent = Intent(context, GameWelcomeActivity::class.java)
                .putExtra(EXTRA_GAME_ID, gameId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
                true
            } catch (e: Exception) {
                Log.w(TAG, "could not open game welcome screen", e)
                false
            }
        }
    }
}
