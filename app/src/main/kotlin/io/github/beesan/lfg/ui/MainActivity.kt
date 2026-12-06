// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import io.github.beesan.lfg.lookup.Move
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import io.github.beesan.lfg.core.SetupFlow
import io.github.beesan.lfg.core.SetupStep
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.StatsPeriod
import io.github.beesan.lfg.core.Updates
import io.github.beesan.lfg.backup.Backup
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.capture.DialogueSamples
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.capture.SoundCapture
import io.github.beesan.lfg.dict.DictState
import io.github.beesan.lfg.ocr.ScreenAi
import io.github.beesan.lfg.update.UpdateWorker
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    internal val model: MainViewModel by viewModels()

    /** A page asked for from outside: a widget opens Stats. */
    internal val requested = MutableStateFlow<Page?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) toSecondScreen()
        if (savedInstanceState == null) take(intent)
        setContent {
            val setup by model.setup.collectAsStateWithLifecycle()
            val ankiOptions by model.ankiOptions.collectAsStateWithLifecycle()
            val dictionary by model.dictionary.collectAsStateWithLifecycle()
            val fetchingDictionary by model.fetchingDictionary.collectAsStateWithLifecycle()
            val dictionaryKinds by model.dictionaryKinds.collectAsStateWithLifecycle()
            val reader by model.reader.collectAsStateWithLifecycle()
            val prefs by model.prefs.collectAsStateWithLifecycle()
            val pad by model.pad.collectAsStateWithLifecycle()
            val practising by PracticeActivity.showing.collectAsStateWithLifecycle()
            val shortcutPressed by model.shortcutPressed.collectAsStateWithLifecycle()
            val lines by model.lines.collectAsStateWithLifecycle()
            val linesLoaded by model.linesLoaded.collectAsStateWithLifecycle()
            val games by model.games.collectAsStateWithLifecycle()
            val stats by model.stats.collectAsStateWithLifecycle()
            val lookup by model.lineLookup.state.collectAsStateWithLifecycle()
            val diary by model.diary.state.collectAsStateWithLifecycle()
            val draft by model.diary.draft.collectAsStateWithLifecycle()
            val sharing by model.diary.sharing.collectAsStateWithLifecycle()
            val translation by model.translation.collectAsStateWithLifecycle()
            val explanation by model.explanation.collectAsStateWithLifecycle()
            val explained by model.explained.collectAsStateWithLifecycle()
            val keyTest by model.keyTest.collectAsStateWithLifecycle()
            val recap by model.recap.collectAsStateWithLifecycle()
            val asking by model.asking.collectAsStateWithLifecycle()
            val backupMessage by model.backupMessage.collectAsStateWithLifecycle()
            val pendingRestore by model.pendingRestore.collectAsStateWithLifecycle()
            val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { model.backUpTo(it) }
            val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { model.askRestore(it) }
            val saveLines = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { model.exportLinesTo(it) }
            val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { model.chooseBackupFolder(it) }
            val wheels by model.wheels.collectAsStateWithLifecycle()
            val wheelGame by model.wheelGame.collectAsStateWithLifecycle()
            val wheelMessage by model.wheelMessage.collectAsStateWithLifecycle()
            val saveWheel = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { model.saveWheelTo(it) }
            val openWheel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { model.loadWheelFrom(it) }
            val gameNameStatus by model.gameNameStatus.collectAsStateWithLifecycle()
            val steamTest by model.steamTest.collectAsStateWithLifecycle()
            // Which source the folder being picked is for; kept across the picker in case Android recreates this activity.
            var pickingFor by rememberSaveable { mutableStateOf("") }
            val pickGameFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { model.chooseGameFolder(pickingFor, it) }
            val styles by model.styles.collectAsStateWithLifecycle()
            val dictionaries by model.dictionaries.collectAsStateWithLifecycle()
            val sources by model.sources.collectAsStateWithLifecycle()
            val wordAudio by model.wordAudio.collectAsStateWithLifecycle()
            val nameBuilds by model.nameBuilds.collectAsStateWithLifecycle()
            val vnSearch by model.vnSearch.collectAsStateWithLifecycle()
            val dialogueBoxes by model.dialogueBoxes.collectAsStateWithLifecycle()
            val extraBoxes by model.extraBoxes.collectAsStateWithLifecycle()
            val boxDraw by model.boxDraw.collectAsStateWithLifecycle()
            val recording by SoundCapture.running.collectAsStateWithLifecycle()
            val update by Updates.state.collectAsStateWithLifecycle()
            // GitHub is asked once a day as the app opens; with "Get updates" on, what it has is fetched behind the app.
            LaunchedEffect(Unit) {
                Updates.check(applicationContext)
                val now = model.prefs.value
                if (now.updateApp) UpdateWorker.fetch(applicationContext, now.wifiOnly)
            }
            // What "Check now" in Settings found, and whether it is still asking.
            var updateChecked by remember { mutableStateOf<Updates.Checked?>(null) }
            var updateChecking by remember { mutableStateOf(false) }
            val checkForUpdate: () -> Unit = {
                lifecycleScope.launch {
                    updateChecking = true
                    updateChecked = Updates.check(applicationContext, force = true)
                    updateChecking = false
                    if (model.prefs.value.updateApp) UpdateWorker.fetch(applicationContext, wifiOnly = false, asked = true)
                }
            }
            // The button beside a newer LFG, on Home and in Settings. Only this tap ever installs: it ends LFG, and a game's reading with it.
            val takeUpdate: () -> Unit = {
                when (val found = update) {
                    is Updates.State.Ready -> (application as io.github.beesan.lfg.App).scope.launch { Updates.install(applicationContext) }
                    is Updates.State.Available ->
                        if (found.release.apk) UpdateWorker.fetch(applicationContext, wifiOnly = false, asked = true)
                        else open(Intent(Intent.ACTION_VIEW, Uri.parse(found.release.url)))
                    is Updates.State.Failed -> open(Intent(Intent.ACTION_VIEW, Uri.parse(found.release.url)))
                    else -> Unit
                }
            }
            val notListening = prefs.sentenceAudio && !recording
            // The colours Settings picked, light or dark as the theme says, "Match system" following the system.
            val palette = Palette.of(prefs.colours, prefs.theme, isSystemInDarkTheme())
            if (Lfg.palette != palette) Lfg.palette = palette
            SideEffect {
                window.setBackgroundDrawable(ColorDrawable(palette.bg))
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !palette.dark
                    isAppearanceLightNavigationBars = !palette.dark
                }
            }
            var page by rememberSaveable { mutableStateOf(Page.HOME) }
            // Where a line was opened from, Home or Lines, so back returns there.
            var lineFrom by rememberSaveable { mutableStateOf(Page.HOME) }
            // Pages with more than one way in (Goals from Home or Stats, Translation from Ask, Controls from the wheel,
            // the diary's settings from the diary) go back the way they came.
            var shownBefore by rememberSaveable { mutableStateOf(page) }
            var detour by rememberSaveable { mutableStateOf<Page?>(null) }
            var detourFrom by rememberSaveable { mutableStateOf<Page?>(null) }
            var goingBack by remember { mutableStateOf(false) }
            LaunchedEffect(page) {
                if (!goingBack && page in setOf(Page.GOALS, Page.DIARY_SETTINGS, Page.TRANSLATION, Page.CONTROLS) && shownBefore != page) {
                    detour = page
                    detourFrom = shownBefore
                }
                goingBack = false
                shownBefore = page
            }
            // The game whose own stats page is open, and the period it opened on.
            var statsGame by rememberSaveable { mutableStateOf("") }
            var statsGamePeriod by rememberSaveable { mutableStateOf(StatsPeriod.DAYS_30) }
            // Where an entry's writing page was opened from, so leaving it returns there.
            var writeFrom by rememberSaveable { mutableStateOf(Page.DIARY) }
            // Where a visual novel's search was opened from, a game's card or Character names, so it returns there.
            var vnSearchFrom by rememberSaveable { mutableStateOf(Page.GAMES) }
            val openDiary = {
                model.diary.load()
                page = Page.DIARY
            }
            val saved = rememberSaveableStateHolder()

            val ankiPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.connectAnki() else model.refresh()
            }
            val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) model.addDictionary(uri)
            }
            val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) model.addWordAudio(uri)
            }
            val recordConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val data = result.data
                if (result.resultCode == RESULT_OK && data != null) SoundCapture.start(this, result.resultCode, data)
            }
            val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                // Android routes game audio capture through its recording permission.
                if (granted) recordConsent.launch(SoundCapture.consentIntent(this))
            }
            val asked by requested.collectAsState()
            LaunchedEffect(asked) {
                asked?.let { page = it }
                requested.value = null
            }
            // Set-up, until it has been gone through once: which of its steps there are, and the one it is on.
            val settingUp = !prefs.setupDone
            val downloaded = dictionary is DictState.Ready && reader is io.github.beesan.lfg.ocr.ModelState.Ready
            val steps = SetupFlow.steps(prefs.usesController, pad != null, downloaded)
            val step = SetupFlow.settle(SetupStep.of(prefs.setupStep), steps)
            fun goTo(next: SetupStep) = model.updatePrefs { it.copy(setupStep = next.name) }
            var pickingShortcut by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(page) {
                if (page != Page.CONTROLS && pickingShortcut) pickingShortcut = false
            }
            val capturingShortcut = (settingUp && page == Page.HOME && step == SetupStep.BUTTON) || (page == Page.CONTROLS && pickingShortcut)
            androidx.compose.runtime.DisposableEffect(capturingShortcut) {
                choosingShortcut = capturingShortcut
                LfgAccessibilityService.choosingShortcut = capturingShortcut && hasWindowFocus()
                onDispose {
                    choosingShortcut = false
                    LfgAccessibilityService.choosingShortcut = false
                    model.forgetShortcutPressed()
                }
            }
            if (settingUp && page == Page.HOME) {
                // A controller turned on or paired while set-up asks about one is seen without a press.
                if (step == SetupStep.CONTROLLER || step == SetupStep.CONNECT) LaunchedEffect(step) {
                    while (true) {
                        model.lookForPad()
                        kotlinx.coroutines.delay(1_000)
                    }
                }
            }
            fun back() {
                goingBack = true
                if (page == detour) {
                    detourFrom?.let { from ->
                        detour = null
                        page = from
                        return
                    }
                }
                // Stats keeps its period and chart across the goals page, and opens on its defaults again after Home.
                if (page == Page.STATS) saved.removeState(Page.STATS)
                page = when (page) {
                    Page.LINE -> lineFrom
                    Page.LINES, Page.DIARY, Page.RECAP, Page.ASK, Page.STATS, Page.SETTINGS, Page.SEARCH -> Page.HOME
                    Page.WHEEL_EDIT -> Page.WHEEL
                    Page.DIARY_MONTH -> Page.DIARY
                    Page.DIARY_DAY -> Page.DIARY_MONTH
                    Page.DIARY_ENTRY -> Page.DIARY_DAY
                    Page.DIARY_WRITE -> writeFrom
                    Page.DIARY_SHARE -> Page.DIARY_ENTRY
                    Page.SOURCES -> Page.DICTIONARIES
                    Page.ANKI_FIELDS -> Page.ANKI
                    Page.VN_SEARCH -> vnSearchFrom
                    Page.BOX_DRAW -> Page.GAMES
                    Page.GOALS, Page.GAME_STATS -> Page.STATS
                    Page.HOME -> Page.HOME
                    else -> Page.SETTINGS
                }
            }
            // A line's page opened from over a game to ask about the line goes back to the game's lines.
            // In set-up, back is the question before.
            BackHandler(enabled = page == Page.HOME && settingUp && SetupFlow.previous(step, steps) != null) { SetupFlow.previous(step, steps)?.let(::goTo) }
            BackHandler(enabled = page != Page.HOME) {
                // From a kanji's entry, or a linked word's, B goes back to where it was reached from first, as over a game.
                if (page == Page.LINE && model.lineLookup.state.value.backTo != null) {
                    model.lineLookup.backToWord()
                    return@BackHandler
                }
                if ((page == Page.LINE && askFromGame) || (page == Page.RECAP && recapFromGame) || (page == Page.ASK && gameAskFromGame) || (page == Page.DIARY_WRITE && noteFromGame)) finish() else back() }

            ClickSounds(prefs.buttonSounds) { Box(Modifier.fillMaxSize().background(Lfg.Bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                val frame = Modifier.widthIn(max = 980.dp).padding(horizontal = 24.dp, vertical = 20.dp)
                Box(frame) {
                    when {
                        page == Page.HOME && settingUp -> {
                            val scroll = rememberScrollState()
                            Box(Modifier.padScroll(scroll).verticalScroll(scroll)) {
                                SetupScreen(
                                    step = step, steps = steps, setup = setup, dictionary = dictionary, reader = reader, prefs = prefs,
                                    pad = pad, pressed = shortcutPressed, keyTest = keyTest, practising = practising,
                                    actions = SetupActions(
                                        onLanguage = { picked ->
                                            model.updatePrefs { it.copy(language = picked.tag, setupStep = SetupFlow.next(step, steps).name) }
                                        },
                                        onTurnOn = ::openAccessibilitySettings,
                                        onOpenAppInfo = ::openAppInfo,
                                        onController = { yes ->
                                            // Without a controller a tap always looks a word up, even on a handheld that has one built in.
                                            val then = SetupFlow.next(SetupStep.CONTROLLER, SetupFlow.steps(yes, pad != null, downloaded))
                                            model.updatePrefs {
                                                it.copy(usesController = yes, tapLookup = if (yes) Prefs.TAP_AUTO else Prefs.TAP_ALWAYS, setupStep = then.name)
                                            }
                                        },
                                        onBluetooth = { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                                        onShortcut = { saved -> model.updatePrefs { it.copy(shortcut = saved, setupStep = SetupFlow.next(step, steps).name) } },
                                        onConnectAnki = { ankiPermission.launch(AnkiBridge.PERMISSION) },
                                        onInstallAnki = ::openAnkiDroidListing,
                                        onEverywhere = { all -> model.updatePrefs { it.copy(readButton = all, setupStep = SetupFlow.next(step, steps).name) } },
                                        onKey = { key ->
                                            model.forgetKeyTest()
                                            model.updatePrefs { it.copy(openRouterKey = key.trim()) }
                                        },
                                        onTestKey = model::testKey,
                                        onKeepDialogue = { yes ->
                                            model.updatePrefs { it.copy(keepDialogue = yes, keepDialogueAsked = true, setupStep = SetupFlow.next(step, steps).name) }
                                        },
                                        onWifiOnly = model::setWifiOnly,
                                        onRetry = model::retryDownloads,
                                        // The tutorial ends set-up itself, done or skipped.
                                        onTutorial = { PracticeActivity.start(this@MainActivity) },
                                        onFinish = { model.updatePrefs { it.copy(setupDone = true) } },
                                        onNext = { goTo(SetupFlow.next(step, steps)) },
                                        onBack = { SetupFlow.previous(step, steps)?.let(::goTo) },
                                    ),
                                )
                            }
                        }
                        page == Page.HOME -> HomeScreen(
                            lines = lines,
                            stats = stats,
                            prefs = prefs,
                            reading = setup.serviceOn,
                            shortcut = shortcutLabel(prefs),
                            loaded = linesLoaded,
                            problem = if (notListening) ("Game audio capture isn't running yet" to "Start")
                                else updateBanner(update),
                            onProblem = {
                                if (notListening) microphone.launch(android.Manifest.permission.RECORD_AUDIO) else takeUpdate()
                            },
                            onTurnOn = ::openAccessibilitySettings,
                            onOpenLine = {
                                model.openLine(it)
                                lineFrom = Page.HOME
                                page = Page.LINE
                            },
                            onLines = { page = Page.LINES },
                            onStats = { page = Page.STATS },
                            onGoals = { page = Page.GOALS },
                            onDiary = openDiary,
                            onRecap = {
                                model.openRecap()
                                page = Page.RECAP
                            },
                            onAsk = {
                                model.openAsk()
                                page = Page.ASK
                            },
                            onSettings = { page = Page.SETTINGS },
                        )
                        page == Page.LINES -> LinesScreen(
                            lines = lines,
                            explained = explained,
                            shortcut = shortcutLabel(prefs),
                            loaded = linesLoaded,
                            // Sentence audio is on from the start, and Android has to be asked each session before it can listen.
                            problem = ("Game audio capture isn't running yet" to "Start").takeIf { prefs.sentenceAudio && !recording },
                            onProblem = { microphone.launch(android.Manifest.permission.RECORD_AUDIO) },
                            onOpenLine = {
                                model.openLine(it)
                                lineFrom = Page.LINES
                                page = Page.LINE
                            },
                            onStats = { page = Page.STATS },
                            onSettings = { page = Page.SETTINGS },
                            onDiary = openDiary,
                            onRecap = {
                                model.openRecap()
                                page = Page.RECAP
                            },
                            onAsk = {
                                model.openAsk()
                                page = Page.ASK
                            },
                        )
                        page == Page.ASK -> AskScreen(
                            state = asking,
                            games = games,
                            on = prefs.ask,
                            hasKey = prefs.openRouterKey.isNotBlank(),
                            onGame = model::askGame,
                            onAsk = model::ask,
                            onTurnOn = { model.updatePrefs { it.copy(ask = true) } },
                            onKey = { page = Page.TRANSLATION },
                            askNow = gameAskFromGame,
                            onBack = { if (gameAskFromGame) finish() else back() },
                        )
                        page == Page.RECAP -> RecapScreen(
                            state = recap,
                            games = games,
                            hasKey = prefs.openRouterKey.isNotBlank(),
                            onWrite = model::writeRecap,
                            onAsk = model::askRecap,
                            onClearTalk = model::clearRecapTalk,
                            askNow = recapFromGame,
                            onKey = { page = Page.TRANSLATION },
                            onBack = { if (recapFromGame) finish() else back() },
                        )
                        page == Page.DIARY -> DiaryShelfScreen(
                            state = diary,
                            onBook = {
                                model.diary.openBook(it)
                                page = Page.DIARY_MONTH
                            },
                            onCalendar = {
                                model.diary.openCalendar()
                                page = Page.DIARY_MONTH
                            },
                            onSettings = { page = Page.DIARY_SETTINGS },
                            onBack = ::back,
                        )
                        page == Page.DIARY_MONTH -> DiaryMonthScreen(
                            state = diary,
                            today = diaryToday(),
                            onMonth = { model.diary.month(it.toLong()) },
                            onOpen = {
                                model.diary.openDay(it)
                                page = Page.DIARY_DAY
                            },
                            onBack = ::back,
                        )
                        page == Page.DIARY_DAY -> diary.page.let { open ->
                            if (open == null) {
                                // The day is being read, or is not in the diary after all.
                                if (diary.loaded) LaunchedEffect(Unit) { page = Page.DIARY }
                            } else {
                                DiaryDayScreen(
                                    page = open,
                                    today = diaryToday(),
                                    before = model.diary.neighbour(-1),
                                    after = model.diary.neighbour(1),
                                    onStep = { by -> model.diary.neighbour(by)?.let(model.diary::openDay) },
                                    onEntry = {
                                        model.diary.openEntry(it.id)
                                        page = Page.DIARY_ENTRY
                                    },
                                    onWrite = {
                                        model.diary.write(open)
                                        writeFrom = Page.DIARY_DAY
                                        page = Page.DIARY_WRITE
                                    },
                                    onBack = ::back,
                                )
                            }
                        }
                        page == Page.DIARY_ENTRY -> diary.entry.let { entry ->
                            if (entry == null) {
                                if (diary.loaded) LaunchedEffect(Unit) { page = Page.DIARY_DAY }
                            } else {
                                DiaryEntryScreen(
                                    entry = entry,
                                    page = diary.page,
                                    onShare = {
                                        model.diary.share(entry)
                                        page = Page.DIARY_SHARE
                                    },
                                    onEdit = {
                                        model.diary.edit(entry)
                                        writeFrom = Page.DIARY_ENTRY
                                        page = Page.DIARY_WRITE
                                    },
                                    onBack = ::back,
                                )
                            }
                        }
                        page == Page.DIARY_WRITE -> DiaryWriteScreen(
                            draft = draft,
                            onPicture = model.diary::picture,
                            onSave = { title, text ->
                                // Once it is kept: the entry's page has nothing to show before, and leaving ends the saving.
                                model.diary.save(title, text) { if (noteFromGame) finish() else page = Page.DIARY_ENTRY }
                            },
                            onShare = { title, text ->
                                // Saved first, then shared: there is one entry, not a saved one and a shared one.
                                model.diary.save(title, text) {
                                    model.diary.state.value.entry?.let(model.diary::share)
                                    page = Page.DIARY_SHARE
                                }
                            },
                            onCancel = { if (noteFromGame) finish() else back() },
                        )
                        page == Page.DIARY_SHARE -> diary.entry?.let { entry ->
                            DiaryShareScreen(
                                entry = entry,
                                picture = entry.picturePath?.takeIf { java.io.File(it).isFile } ?: diary.page?.picture,
                                sharing = sharing,
                                prefs = prefs,
                                onTranslate = model.diary::translate,
                                onShare = { choice -> shareEntry(entry, entry.picturePath?.takeIf { java.io.File(it).isFile } ?: diary.page?.picture, shareWords(entry, sharing, choice)) },
                                onBack = ::back,
                            )
                        }
                        page == Page.DIARY_SETTINGS -> DiarySettingsScreen(prefs, model::updatePrefs, ::back)
                        page == Page.LINE -> LineLookupScreen(
                            state = lookup,
                            styles = styles,
                            media = model::mediaBlocking,
                            onTap = { model.lineLookup.select(0, it) },
                            onLink = { link, index ->
                                when (link) {
                                    EntryLink.CARD -> model.lineLookup.addCard(index)
                                    EntryLink.AUDIO -> model.lineLookup.playAudio(index)
                                    // Notes on words are put away for now (data/Notes.kt).
                                    EntryLink.NOTE -> Unit
                                    EntryLink.KANJI -> model.lineLookup.lookUpKanji(index)
                                    EntryLink.BACK -> model.lineLookup.backToWord()
                                    EntryLink.SENSE -> model.lineLookup.pickSense(index)
                                    EntryLink.FIND -> model.lineLookup.followLink(index)
                                    EntryLink.UPDATE -> model.lineLookup.updateCard(index)
                                }
                            },
                            translation = translation,
                            explanation = explanation,
                            ai = prefs.aiReady,
                            canTranslate = prefs.translateReady,
                            translateContext = prefs.translateContext,
                            onTranslate = model::translateLine,
                            onExplain = model::explainLine,
                            onAsk = model::askLine,
                            askNow = askFromGame,
                            onBack = { if (askFromGame) finish() else back() },
                            pad = LinePad(
                                onFocused = model.lineLookup::startCursor,
                                onStep = { forward -> model.lineLookup.move(if (forward) Move.RIGHT else Move.LEFT) },
                                onCard = { model.lineLookup.addCard() },
                                onAudio = { model.lineLookup.playAudio() },
                                // X goes through the headword's kanji and the words its entry points at, as over a game.
                                onNote = { model.lineLookup.stepKanji() },
                                onEntry = { next -> if (next) model.lineLookup.nextEntry() else model.lineLookup.previousEntry() },
                                onUpdate = { model.lineLookup.updateCard() },
                            ),
                        )
                        page == Page.STATS -> saved.SaveableStateProvider(Page.STATS) {
                            StatsScreen(
                                stats, games, prefs.goals, { page = Page.GOALS },
                                onGame = { id, period ->
                                    statsGame = id
                                    statsGamePeriod = period
                                    page = Page.GAME_STATS
                                },
                                onBack = ::back,
                            )
                        }
                        page == Page.GAME_STATS -> GameStatsScreen(stats, games.firstOrNull { it.id == statsGame }, statsGame, statsGamePeriod, ::back, onRename = model::updateGame)
                        page == Page.GOALS -> GoalsScreen(prefs, model::updatePrefs, ::back)
                        page == Page.SETTINGS -> SettingsScreen(japanese = prefs.learning.japanese, onOpen = { page = it }, onBack = ::back)
                        // Settings › Tutorial: the practice screen opens, and Settings is what it comes back to.
                        page == Page.PRACTICE -> LaunchedEffect(Unit) {
                            PracticeActivity.start(this@MainActivity)
                            page = Page.SETTINGS
                        }
                        page == Page.LANGUAGE -> LanguageScreen(
                            prefs.learning, dictionary, fetchingDictionary, reader,
                            onPick = { picked -> model.updatePrefs { it.copy(language = picked.tag) } },
                            onRetry = model::retryDownloads,
                            onBack = ::back,
                        )
                        page == Page.PROFILES -> {
                            val profiles by model.profiles.collectAsStateWithLifecycle()
                            val profileMessage by model.profileMessage.collectAsStateWithLifecycle()
                            ProfilesScreen(
                                profiles, dictionary, fetchingDictionary, profileMessage,
                                onUse = model::useProfile,
                                onNew = model::newProfile,
                                onRename = model::renameProfile,
                                onTile = { profile -> addProfileTile(profile, model::profileTile) },
                                onRemove = model::removeProfile,
                                onBack = ::back,
                            )
                        }
                        page == Page.DICTIONARIES -> DictionariesScreen(
                            state = dictionary,
                            fetching = fetchingDictionary,
                            busy = dictionaries,
                            onAdd = { pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                            onMove = { title, up -> model.moveDictionary(title, up) },
                            onRemove = { model.removeDictionary(it) },
                            onSources = { page = Page.SOURCES },
                            onRemoveNames = { model.removeNames(it) },
                            wordAudio = wordAudio,
                            onAddAudio = { pickAudio.launch(arrayOf("*/*")) },
                            onRemoveAudio = { model.removeWordAudio() },
                            starterMissing = remember(dictionary, fetchingDictionary) { model.starterMissing() },
                            starterMegabytes = remember(dictionary, fetchingDictionary) { model.starterMegabytes() },
                            japanese = prefs.learning.japanese,
                            onStarter = model::fetchStarterDictionaries,
                            updates = prefs.updateDictionaries,
                            onUpdates = { on -> model.updatePrefs { it.copy(updateDictionaries = on) } },
                            updatesCheckedAt = remember(dictionary, fetchingDictionary) { model.dictionaryUpdatesCheckedAt() },
                            onCheckUpdates = model::checkDictionaryUpdates,
                            kanjiDictionary = prefs.kanjiDictionary,
                            onKanjiDictionary = { title -> model.updatePrefs { it.copy(kanjiDictionary = title) } },
                            kindOf = { title -> dictionaryKinds[title] ?: io.github.beesan.lfg.anki.DictionaryKind.defaultFor(title) },
                            onKind = model::setDictionaryKind,
                            onBack = ::back,
                        )
                        page == Page.SOURCES -> SourcesScreen(sources, ::back)
                        page == Page.ANKI -> AnkiScreen(
                            setup = setup,
                            options = ankiOptions,
                            prefs = prefs,
                            onChange = model::updatePrefs,
                            knownWords = (application as io.github.beesan.lfg.App).knownWords,
                            onLoadOptions = model::loadAnkiOptions,
                            onChooseModel = model::chooseAnkiModel,
                            onChooseDeck = model::chooseAnkiDeck,
                            onEditFields = { page = Page.ANKI_FIELDS },
                            onFindAgain = model::connectAnki,
                            onConnect = { ankiPermission.launch(AnkiBridge.PERMISSION) },
                            onBack = ::back,
                        )
                        page == Page.ANKI_FIELDS -> AnkiFieldsScreen(
                            target = setup.ankiTarget,
                            onSetField = model::setAnkiField,
                            dictionaries = (dictionary as? io.github.beesan.lfg.dict.DictState.Ready)?.dictionaries.orEmpty().filter { it.terms > 0 }.map { it.title },
                            onSetDictionary = model::setAnkiDictionaryField,
                            onReset = model::resetAnkiMapping,
                            onBack = ::back,
                        )
                        page == Page.APPEARANCE -> AppearanceScreen(prefs, model::updatePrefs, ::back)
                        page == Page.BACKUP -> BackupScreen(
                            prefs = prefs,
                            onChange = model::updatePrefs,
                            message = backupMessage,
                            pendingRestore = pendingRestore?.lastPathSegment?.substringAfterLast('/'),
                            onBackUp = { saveBackup.launch(Backup.fileName()) },
                            onPickRestore = { openBackup.launch(arrayOf("application/zip", "application/octet-stream")) },
                            onRestore = model::restore,
                            onCancelRestore = model::cancelRestore,
                            onExport = { saveLines.launch("lfg-lines-export.csv") },
                            onChooseFolder = { pickFolder.launch(null) },
                            onBack = ::back,
                        )
                        page == Page.TRANSLATION -> TranslationScreen(prefs, model::updateTranslation, keyTest, model::testKey, ::back)
                        page == Page.CONTROLS -> {
                            val hasSecondScreen = getSystemService(android.hardware.display.DisplayManager::class.java).displays.any {
                                it.displayId != android.view.Display.DEFAULT_DISPLAY && it.flags and android.view.Display.FLAG_PRIVATE == 0
                            }
                            ControlsScreen(
                                prefs = prefs,
                                onChange = model::updatePrefs,
                                hasSecondScreen = hasSecondScreen,
                                pickingShortcut = pickingShortcut,
                                pressedShortcut = shortcutPressed,
                                onPickingShortcut = { on ->
                                    if (!on) model.forgetShortcutPressed()
                                    pickingShortcut = on
                                },
                                onBack = ::back,
                            )
                        }
                        page == Page.WHEEL -> {
                            // Games a wheel can be given to: the one read last first, then the rest by name.
                            val played = lines.map { it.gameId }.distinct()
                            val wheelGames = games.filter { !it.app }.sortedBy { g -> played.indexOf(g.id).let { if (it < 0) Int.MAX_VALUE else it } }
                            WheelSettingsScreen(
                                prefs, model::updatePrefs, wheels, wheelGames, wheelGame, model::chooseWheel, wheelMessage,
                                onEdit = { page = Page.WHEEL_EDIT },
                                onSave = { saveWheel.launch("lfg-wheel.json") },
                                onLoad = { openWheel.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                                onReset = model::resetWheel,
                                onControls = { page = Page.CONTROLS },
                                onBack = ::back,
                            )
                        }
                        page == Page.WHEEL_EDIT -> {
                            val game = games.firstOrNull { it.id == wheelGame }?.takeIf { prefs.wheelPerGame }
                            WheelEditScreen(
                                set = game?.let { wheels[it.id] } ?: wheels[io.github.beesan.lfg.Wheels.SHARED] ?: io.github.beesan.lfg.core.WheelSet.DEFAULT,
                                whose = game?.title.orEmpty(),
                                onChange = model::setWheel,
                                onReset = model::resetWheel,
                                onBack = ::back,
                            )
                        }
                        page == Page.SEARCH -> SearchScreen(
                            lookup, styles, model::mediaBlocking, model::search,
                            onTap = { model.lineLookup.select(0, it) },
                            onLink = { link, index ->
                                when (link) {
                                    EntryLink.CARD -> model.lineLookup.addCard(index)
                                    EntryLink.AUDIO -> model.lineLookup.playAudio(index)
                                    EntryLink.KANJI -> model.lineLookup.lookUpKanji(index)
                                    EntryLink.BACK -> model.lineLookup.backToWord()
                                    EntryLink.SENSE -> model.lineLookup.pickSense(index)
                                    EntryLink.FIND -> model.lineLookup.followLink(index)
                                    EntryLink.UPDATE -> model.lineLookup.updateCard(index)
                                    else -> Unit
                                }
                            },
                            onBack = ::back,
                            fresh = model.searchFresh.collectAsStateWithLifecycle().value,
                            history = model.searchHistory.collectAsStateWithLifecycle().value,
                            onRemember = model::rememberSearch,
                            onClearHistory = model::clearSearchHistory,
                            onOpen = model::refreshSearchHistory,
                        )
                        page == Page.RECOGNITION -> RecognitionScreen(
                            reader, ScreenAi.available(), { model.downloadScreenAi() }, prefs.interfaceApart, model::setInterfaceApart,
                            japanese = prefs.learning.japanese,
                            furigana = prefs.furigana,
                            onFurigana = { on -> model.updatePrefs { it.copy(furigana = on) } },
                            onBack = ::back,
                        )
                        page == Page.STORAGE -> {
                            val storage by model.storage.collectAsStateWithLifecycle()
                            LaunchedEffect(Unit) { model.measureStorage() }
                            StorageScreen(
                                storage.usage, prefs.keepScreensDays, storage.message,
                                onKeepDays = { days -> model.updatePrefs { it.copy(keepScreensDays = days) } },
                                onCleanUp = model::cleanUpStorage,
                                wifiOnly = prefs.wifiOnly,
                                onWifiOnly = model::setWifiOnly,
                                onBack = ::back,
                            )
                        }
                        page == Page.DIALOGUE -> {
                            val dialogue by model.dialogue.collectAsStateWithLifecycle()
                            LaunchedEffect(Unit) { model.measureDialogue() }
                            LaunchedEffect(dialogue.zip) {
                                dialogue.zip?.let {
                                    sendDialogue(it)
                                    model.dialogueSent()
                                }
                            }
                            DialogueScreen(
                                keep = prefs.keepDialogue,
                                state = dialogue,
                                onKeep = { on -> model.updatePrefs { it.copy(keepDialogue = on, keepDialogueAsked = true) } },
                                onSend = model::zipDialogue,
                                onClear = model::clearDialogue,
                                onDiscord = { open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(DialogueSamples.DISCORD))) },
                                onBack = ::back,
                            )
                        }
                        page == Page.HELP -> {
                            val report by model.diagnostics.collectAsStateWithLifecycle()
                            LaunchedEffect(Unit) { model.gatherDiagnostics() }
                            HelpScreen(
                                report, onCopy = { report?.let(::copyReport) }, onShare = { report?.let(::shareReport) }, onBack = ::back,
                                version = remember { Updates.installed(applicationContext) },
                                update = update,
                                checked = updateChecked,
                                checking = updateChecking,
                                getUpdates = prefs.updateApp,
                                onGetUpdates = { on -> model.updatePrefs { it.copy(updateApp = on) } },
                                onCheck = checkForUpdate,
                                onUpdate = takeUpdate,
                            )
                        }
                        page == Page.GAMES -> {
                            val allProfiles by model.profiles.collectAsStateWithLifecycle()
                            val gameProfiles by model.gameProfiles.collectAsStateWithLifecycle()
                            val recentGames by model.recentGames.collectAsStateWithLifecycle()
                            GamesScreen(
                                recentGames, packageName, { model.updateGame(it) }, ::back,
                                boxes = dialogueBoxes, extraBoxes = extraBoxes, picture = model::lastPicture,
                                onDrawBox = { game, slot ->
                                    model.startBoxDraw(game, slot)
                                    page = Page.BOX_DRAW
                                },
                                onRemoveBox = model::removeBox,
                                onAlwaysBox = model::setBoxAlways,
                                names = (dictionary as? DictState.Ready)?.dictionaries.orEmpty().filter { it.vndb != null },
                                builds = nameBuilds,
                                // VNDB's character names are Japanese's alone.
                                namesActions = if (!prefs.learning.japanese) null else NamesRowActions(
                                    title = model::vnTitle,
                                    onSearch = { game ->
                                        model.startVnSearch(game)
                                        vnSearchFrom = Page.GAMES
                                        page = Page.VN_SEARCH
                                    },
                                    onAccept = { model.acceptVn(it) },
                                    onDecline = { model.declineVn(it) },
                                    onBuild = model::buildNames,
                                    onStop = model::stopNames,
                                    onRemove = { model.removeNames(it) },
                                ),
                                profileRow = { game -> GameProfileRow(game, allProfiles, gameProfiles[game.id]) { model.gameProfile(game.id, it) } },
                            )
                        }
                        page == Page.BOX_DRAW -> boxDraw?.let { draw ->
                            val all = listOf(dialogueBoxes[draw.game.id]) + extraBoxes[draw.game.id].orEmpty()
                            BoxDrawScreen(
                                draw.game, draw.slot, draw.path,
                                others = all.filterIndexed { i, _ -> i != draw.slot - 1 }.filterNotNull(),
                                swapConfirm = prefs.swapConfirm,
                                onSave = { box ->
                                    model.saveBox(draw.game, draw.slot, box)
                                    back()
                                },
                                onBack = ::back,
                            )
                        }
                        page == Page.VN_SEARCH -> {
                            val game = games.firstOrNull { it.id == vnSearch.gameId }
                            VnSearchScreen(
                                game, vnSearch, model::searchVn,
                                onPick = {
                                    model.pickVn(it)
                                    page = vnSearchFrom
                                },
                                onDecline = {
                                    game?.let(model::declineVn)
                                    page = vnSearchFrom
                                },
                                onBack = ::back,
                            )
                        }
                        page == Page.CHARACTER_NAMES -> {
                            val namesGames by model.namesGames.collectAsStateWithLifecycle()
                            CharacterNamesScreen(
                                prefs, namesGames, model::vnTitle, nameBuilds,
                                onChoose = { game ->
                                    model.startVnSearch(game)
                                    vnSearchFrom = Page.CHARACTER_NAMES
                                    page = Page.VN_SEARCH
                                },
                                onChange = model::updatePrefs, onBack = ::back,
                            )
                        }
                        page == Page.GAME_NAMES -> GameNamesScreen(
                            prefs = prefs,
                            status = gameNameStatus,
                            steamTest = steamTest,
                            onCheck = model::checkGameNames,
                            onChoose = { source ->
                                pickingFor = source
                                pickGameFolder.launch(null)
                            },
                            onForget = model::forgetGameFolder,
                            onChange = model::updatePrefs,
                            onTestSteam = model::testSteam,
                            onBack = ::back,
                        )
                        page == Page.APPS -> AppsScreen(prefs, model::updatePrefs, onBack = ::back)
                        page == Page.MEDIA -> MediaScreen(
                            prefs, recording, model::updatePrefs,
                            onStartRecording = {
                                if (prefs.sentenceAudio) microphone.launch(android.Manifest.permission.RECORD_AUDIO)
                                else recordConsent.launch(SoundCapture.consentIntent(this@MainActivity))
                            },
                            onBack = ::back,
                        )
                        else -> Unit
                    }
                }
            } }
        }
    }

    /** Set-up is asking which buttons the shortcut should be: they are its answer before they are anything else. */
    private var choosingShortcut = false

    // Lint takes Activity's own dispatchKeyEvent for androidx.core's restricted one of the same name.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // A face button while the shortcut is picked: held, it is the answer; a short press is the page's, given on letting go.
        if (choosingShortcut && event.keyCode in io.github.beesan.lfg.core.Shortcut.FACE) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) return true
            if (event.eventTime - event.downTime >= io.github.beesan.lfg.core.Shortcut.HOLD_MS) {
                model.shortcutHeld(event.keyCode)
                return true
            }
            super.dispatchKeyEvent(android.view.KeyEvent.changeAction(event, android.view.KeyEvent.ACTION_DOWN))
            return super.dispatchKeyEvent(event)
        }
        if (choosingShortcut && (event.action == android.view.KeyEvent.ACTION_UP || event.repeatCount == 0) &&
            model.shortcutKey(event.keyCode, event.action == android.view.KeyEvent.ACTION_DOWN)
        ) {
            return true
        }
        // The LFG button is the service's: on these pages Android would take it (L3, R3, Start) for a press of
        // whatever button has the pad's focus, and open the Play Store or answer a question for the player.
        // Only the buttons Android turns into such a press: L1, R1, L2 and R2 step through entries and diary days here.
        val (first, second) = io.github.beesan.lfg.core.Shortcut.keys(model.prefs.value.shortcut)
        val pressing = setOf(
            android.view.KeyEvent.KEYCODE_BUTTON_THUMBL, android.view.KeyEvent.KEYCODE_BUTTON_THUMBR,
            android.view.KeyEvent.KEYCODE_BUTTON_START, android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
        )
        if (!choosingShortcut && event.keyCode in pressing && (event.keyCode == first || event.keyCode == second)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Asked onto a screen while already on one: that is the person moving LFG, as the Thor's
        // swap-screens does, so it stays where it is put. Only a start from out of sight goes to the second.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) toSecondScreen()
        take(intent)
    }

    /** The diary entry's page was opened from over a game: saving or leaving it goes back to the game's lines. */
    internal var noteFromGame = false

    /** A line's page was opened from over a game to write a question on: leaving it goes back to the game's lines. */
    internal var askFromGame by mutableStateOf(false)
    internal var recapFromGame by mutableStateOf(false)
    internal var gameAskFromGame by mutableStateOf(false)

    /**
     * The service hears every press as the answer to "Pick your LFG button" only while this page has the
     * buttons: a game played meanwhile, on this screen or the other, keeps its LFG button.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        LfgAccessibilityService.choosingShortcut = choosingShortcut && hasFocus
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
        Updates.inFront(applicationContext)
    }

    companion object {
        const val ACTION_STATS = "io.github.beesan.lfg.action.STATS"

        /** A diary entry written from over a game: [EXTRA_LINE] is the line's id, and [EXTRA_GAME] the game's, for a note on no kept line. */
        const val ACTION_NOTE = "io.github.beesan.lfg.action.NOTE"
        /** A day of the diary, opened from its widget: [EXTRA_GAME] is the game's id, [EXTRA_DAY] the day, in days since 1970. */
        const val ACTION_DIARY_DAY = "io.github.beesan.lfg.action.DIARY_DAY"
        const val EXTRA_GAME = "game"
        const val EXTRA_DAY = "day"
        /** A question to be written about an explained line, from over a game: [EXTRA_LINE] is the line's id. */
        const val ACTION_ASK_LINE = "io.github.beesan.lfg.action.ASK_LINE"
        const val EXTRA_LINE = "line"
        /** A question to be written about a game's recap, from over a game: [EXTRA_GAME] is the game's id, [EXTRA_RECAP_TEXT] any current recap text. */
        const val ACTION_ASK_RECAP = "io.github.beesan.lfg.action.ASK_RECAP"
        /** A question to be written about a game, from the wheel over it on a two-screen handheld: [EXTRA_GAME] is the game's id. */
        const val ACTION_ASK_GAME = "io.github.beesan.lfg.action.ASK_GAME"
        const val EXTRA_RECAP_TEXT = "recap_text"
        /**
         * One of the app's pages, opened from the wheel over a game: [EXTRA_PAGE] is one of the PAGE_ names,
         * and [EXTRA_GAME] the id of the game in front, for the pages that are about one game.
         */
        const val ACTION_OPEN = "io.github.beesan.lfg.action.OPEN"
        const val EXTRA_PAGE = "page"
        const val PAGE_STATS = "stats"
        const val PAGE_NAMES = "names"
        const val PAGE_SEARCH = "search"
        const val PAGE_SETTINGS = "settings"
        const val PAGE_DIARY = "diary"
        internal const val EXTRA_MOVED = "moved"
    }
}
