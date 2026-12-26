package com.ruru.rubato.ui

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ruru.rubato.R
import com.ruru.rubato.backup.BackupModel
import com.ruru.rubato.backup.RestoreNotice
import com.ruru.rubato.audio.AudioDecodeException
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.audio.ProtectedAudioException
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.audio.UnsupportedAudioException
import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.calibration.DefaultLatency
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.edit.EditState
import com.ruru.rubato.core.generator.NoRhythmException
import com.ruru.rubato.core.generator.SpeedLayout
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.core.share.LevelFileException
import com.ruru.rubato.core.share.LevelFileProblem
import com.ruru.rubato.core.share.LevelSong
import com.ruru.rubato.create.Generated
import com.ruru.rubato.create.GenerationPipeline
import com.ruru.rubato.create.GenerationStage
import com.ruru.rubato.create.PendingGeneration
import com.ruru.rubato.create.SongInfo
import com.ruru.rubato.create.SongInfoLoader
import com.ruru.rubato.db.BackgroundStore
import com.ruru.rubato.db.BestRecordRepository
import com.ruru.rubato.db.BestUpdate
import com.ruru.rubato.db.DbChartStore
import com.ruru.rubato.db.DbEditDraftStore
import com.ruru.rubato.db.DbGameSettingsStore
import com.ruru.rubato.db.DemoSongRef
import com.ruru.rubato.db.GameListItem
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.ListSort
import com.ruru.rubato.db.PlayRecordRepository
import com.ruru.rubato.db.Reassigned
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongLabel
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.db.level
import com.ruru.rubato.db.sortedBy
import com.ruru.rubato.demo.DemoSong
import com.ruru.rubato.edit.EditorController
import com.ruru.rubato.edit.SongSources
import com.ruru.rubato.library.LibraryPrefs
import com.ruru.rubato.library.Notice
import com.ruru.rubato.library.PickMode
import com.ruru.rubato.library.RecordsModel
import com.ruru.rubato.library.SongAccess
import com.ruru.rubato.library.SongListener
import com.ruru.rubato.library.SongMatch
import com.ruru.rubato.library.SongMismatch
import com.ruru.rubato.library.SongVerdict
import com.ruru.rubato.library.UriPermissions
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.OutputLatency
import com.ruru.rubato.share.ImportDraft
import com.ruru.rubato.share.LevelTransfer
import com.ruru.rubato.play.LiveVibration
import com.ruru.rubato.play.PlayController
import com.ruru.rubato.play.PlayOptions
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prepare.PrepareAlert
import com.ruru.rubato.prepare.PrepareAnswers
import com.ruru.rubato.prepare.PrepareChecks
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.prototype.DevTools
import com.ruru.rubato.prototype.PrototypeSettings
import com.ruru.rubato.prototype.PrototypeSettingsStore
import com.ruru.rubato.settings.BackgroundModel
import com.ruru.rubato.settings.DeviceStore
import com.ruru.rubato.settings.SettingsPage
import com.ruru.rubato.settings.SettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 畫面（design〈導覽結構〉）：S1 我的遊戲、S3 選範圍、S4 產生中、S14 準備開始、S15、S10、S11、S5～S6 遊玩、S7 結算、S8 修改、S18 遊玩紀錄；原型專用的試玩設定、量測 */
enum class Screen { GAMES, SONG_PICK, IMPORT_LEVEL, RANGE, GENERATE, PREPARE, HOW_TO, CALIBRATE, TOUCH_TEST, PLAY, RESULT, SETTINGS, MEASURE, APP_SETTINGS, RECORDS, EDIT }

sealed interface GenerationUi {
    data object Idle : GenerationUi
    data class Running(val stage: GenerationStage, val progress: Float) : GenerationUi
    data class Done(val generated: Generated) : GenerationUi

    data class Failed(val message: UiText, val remedy: Remedy) : GenerationUi

    enum class Remedy { OTHER_SONG, OTHER_RANGE, TRY_AGAIN }
}

/** S7：[best] 是這局存完最佳紀錄的結果（測試譜面、沒有遊戲時是 null） */
class ResultUi(
    val song: PlayableSong,
    val summary: ScoreSummary,
    val gameId: String?,
    val songUri: String?,
    val best: BestUpdate?,
)

/** S16 歌對不上（D-70）：等玩家選「換一首」（[discard]）或「照樣使用」（[use]）。重新指定音樂和匯入找歌共用 */
class SongMismatchPrompt(
    val old: SongLabel,
    val info: SongInfo,
    val mismatch: SongMismatch,
    val use: () -> Unit,
    val discard: () -> Unit,
)

/** S14 準備開始：一個遊戲的讀取進度、提醒和玩家已經處理掉的事 */
class PrepareState(val game: GameListItem) {
    var progress: Float by mutableStateOf(0f)
    var loaded: Boolean by mutableStateOf(false)
    var alerts: List<PrepareAlert> by mutableStateOf(emptyList())
    var callNotice: Boolean by mutableStateOf(false)
    var output: OutputDevice? by mutableStateOf(null)
    var offsetMs: Int by mutableStateOf(0)
    var bestRec = game.best
    var chart: Chart? = null
    var chartRev: Int = game.chartRev
    var pcm: DecodedPcm? = null
    var answers = PrepareAnswers()
    var job: Job? = null
    val hasMusic: Boolean get() = pcm != null
}

/**
 * App 的狀態（D-04 的 AppViewModel）：S1 清單、建立遊戲（S2～S4）、S14 準備、遊玩、S7 結算與最佳紀錄、S8 的接線。
 * 資料庫的存取都在背景執行緒；每次寫完 [GameRepository.dataVersion] 加 1，清單自己重查。
 */
class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val db = RubatoDb.get(app)
    val games = GameRepository(db)
    private val bestRecords = BestRecordRepository(db, games)
    private val playRecords = PlayRecordRepository(db)
    private val chartStore = DbChartStore(db, games)
    private val draftStore = DbEditDraftStore(db)
    private val gameSettings = DbGameSettingsStore(db)
    private val prefs = LibraryPrefs(app)
    private val protoStore = PrototypeSettingsStore(app)
    private val outputs = OutputDeviceTracker(app)
    private val listener = SongListener(app)
    val device = DeviceStore(app)

    /** S9～S11、S19 共用的設定狀態 */
    val settingsState: SettingsState by lazy { SettingsState(app, gameSettings, device, onSpeedChanged = ::reload) }

    val background: BackgroundModel by lazy { BackgroundModel(viewModelScope, settingsState, BackgroundStore(db)) }

    val backup: BackupModel by lazy { BackupModel(app, viewModelScope, games) }

    var settings: PrototypeSettings by mutableStateOf(if (DevTools.enabled) protoStore.load() else PrototypeSettings(showStats = false))
        private set

    private var shownScreen: Screen by mutableStateOf(Screen.GAMES)
    var screen: Screen
        get() = shownScreen
        private set(value) {
            shownScreen = value
            if (value != Screen.RECORDS) records = null
            if (value == Screen.GAMES) background.reset()
        }

    // ---- S1 ----
    var list: List<GameListItem> by mutableStateOf(emptyList())
        private set
    var listLoaded: Boolean by mutableStateOf(false)
        private set
    var listError: Boolean by mutableStateOf(false)
        private set
    var missingIds: Set<String> by mutableStateOf(emptySet())
        private set
    var selectedId: String? by mutableStateOf(null)
    var sort: ListSort by mutableStateOf(prefs.sort)
        private set
    var message: Notice? by mutableStateOf(null)
        private set
    var loadingSong: Boolean by mutableStateOf(false)
        private set
    var nearPermissionLimit: Boolean by mutableStateOf(false)
        private set

    // ---- 建立遊戲 ----
    var song: SongInfo? by mutableStateOf(null)
        private set
    var rangeStartMs: Long by mutableStateOf(0L)
    var rangeLengthMs: Long by mutableStateOf(DEFAULT_LENGTH_MS)
    var generation: GenerationUi by mutableStateOf(GenerationUi.Idle)
        private set
    var generationInterrupted: Boolean by mutableStateOf(false)
        private set
    var createdGameId: String? by mutableStateOf(null)
        private set
    private var job: Job? = null
    private var generating: PendingGeneration? = null

    // ---- S14、遊玩、S7、S8 ----
    var prepare: PrepareState? by mutableStateOf(null)
        private set
    /**
     * 遊玩中的這一局（S5、S6），連同它的播放器由這裡管（修正 I）：Activity 重建（換語言、深淺色、字級）時遊玩畫面會拆掉重建，
     * 這一局和播放器留著，暫停中回來按「繼續」照樣接著玩；離開遊玩（結算、結束、試玩回 S8、ViewModel 清掉）才在 [endPlay] 釋放。
     */
    var play: PlayController? by mutableStateOf(null)
        private set
    var result: ResultUi? by mutableStateOf(null)
        private set
    var editor: EditorController? by mutableStateOf(null)
        private set
    private var playingGameId: String? = null

    // ---- S18 ----
    var records: RecordsModel? by mutableStateOf(null)
        private set

    init {
        RestoreNotice.take(app)?.let { restored ->
            message = Notice(UiText(R.string.s13_restored, restored), problem = false)
            RestoreNotice.applyLanguage(gameSettings.load().language)
        }
        val settings = gameSettings.load()
        AppTheme.select(settings.themeId)
        UiSound.enabled = settings.uiSound
        UiSound.load(app)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { seedDemoSong() }
            } catch (_: Exception) {
            }
            games.dataVersion.collect { loadList() }
        }
        saved.get<Bundle>(PendingGeneration.KEY)?.let(PendingGeneration::from)?.let(::resumeGenerate)
    }

    // ---- 清單 ----

    /** 示範歌曲（F7）：第一次打開放進清單，之後刪掉就不再放，要用 S9 的「恢復示範歌曲」（[restoreDemoSong]） */
    private fun seedDemoSong() {
        if (prefs.demoSeeded) return
        addDemoSong()
        prefs.demoSeeded = true
    }

    private fun addDemoSong(): String {
        val demo = SongRef(DemoSongRef.URI, SongKind.ASSET, DemoSong.TITLE, DemoSong.ARTIST, "demo-song.mp3", DemoSong.DURATION_MS)
        return games.create(demo, DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS, DemoSong.loadChart(getApplication()), System.currentTimeMillis())
    }

    val canRestoreDemo: Boolean get() = listLoaded && !listError && list.none { it.isDemo }
    private var restoringDemo = false

    fun restoreDemoSong() {
        if (restoringDemo || !canRestoreDemo) return
        restoringDemo = true
        viewModelScope.launch {
            message = try {
                val id = withContext(Dispatchers.IO) { addDemoSong() }
                loadList()
                selectedId = id
                Notice(UiText(R.string.s9_demo_restored), problem = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Notice(UiText(R.string.s9_demo_failed), problem = true)
            } finally {
                restoringDemo = false
            }
        }
    }

    fun reload() {
        viewModelScope.launch { loadList() }
    }

    /** S1、S2 的結果提示時間到或被點掉；已經換成別的提示就不動 */
    fun dismissMessage(shown: Notice) {
        if (message === shown) message = null
    }

    private suspend fun loadList() {
        try {
            val (items, missing) = withContext(Dispatchers.IO) {
                val all = games.list()
                all to all.filter { !SongAccess.isReadable(getApplication(), it.song?.uri) }.map { it.id }.toSet()
            }
            list = items.sortedBy(sort)
            missingIds = missing
            listError = false
            if (list.none { it.id == selectedId }) selectedId = list.firstOrNull()?.id
            nearPermissionLimit = withContext(Dispatchers.IO) { UriPermissions.isNearLimit(getApplication()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            listError = true
        } finally {
            listLoaded = true
        }
    }

    fun chooseSort(value: ListSort) {
        sort = value
        prefs.sort = value
        list = list.sortedBy(value)
        selectedId = list.firstOrNull()?.id
    }

    /** 一個遊戲自己的判定線速度；null 是照設定 */
    fun setSpeed(id: String, speed: PlaySpeed?) {
        viewModelScope.launch(Dispatchers.IO) { games.setSpeed(id, speed) }
    }

    fun deleteGame(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val uri = games.delete(id)
                prefs.forgetWarned(id)
                if (uri != null && games.usageOf(uri) == 0) UriPermissions.release(getApplication(), uri)
            }
        }
    }

    // ---- 導覽 ----

    fun updateSettings(value: PrototypeSettings) {
        settings = value
        protoStore.save(value)
    }

    fun go(target: Screen) {
        message = null
        if (target == Screen.GAMES) {
            if (screen == Screen.RANGE || screen == Screen.GENERATE) discardPickedSong()
            generation = GenerationUi.Idle
            createdGameId = null
            prepare?.job?.cancel()
            prepare = null
        }
        screen = target
    }

    var settingsStart: SettingsPage by mutableStateOf(SettingsPage.MAIN)
        private set

    fun openSettings(start: SettingsPage = SettingsPage.MAIN) {
        if (start == SettingsPage.BACKUP) backup.open()
        settingsState.reload()
        settingsStart = start
        go(Screen.APP_SETTINGS)
    }

    // ---- 選歌（S2）----

    var pickMode: PickMode by mutableStateOf(PickMode.NewGame)
        private set
    private var pickReturn: Screen = Screen.GAMES

    /** 開 S2：新增遊戲、重新指定音樂、幫匯入的關卡找歌（design S2）；「←」回到來的畫面 */
    fun openSongPicker(mode: PickMode) {
        pickMode = mode
        pickReturn = when {
            mode is PickMode.ImportFind -> Screen.IMPORT_LEVEL
            screen == Screen.PREPARE -> Screen.PREPARE
            screen == Screen.EDIT -> Screen.EDIT
            else -> Screen.GAMES
        }
        message = null
        screen = Screen.SONG_PICK
    }

    fun backToSongs() {
        discardPickedSong()
        openSongPicker(PickMode.NewGame)
    }

    fun openReassignPicker(gameId: String) {
        val game = list.firstOrNull { it.id == gameId } ?: return
        openSongPicker(PickMode.Reassign(gameId, game.label))
    }

    fun closeSongPicker() {
        message = null
        screen = pickReturn
    }

    /** S2：音樂清單選好（[SongKind.MEDIA_STORE]，不用長期權限）或檔案挑選器選好（[SongKind.DOCUMENT]，D-09 要長期存取權限） */
    fun onSongPicked(uri: Uri?, kind: String = SongKind.DOCUMENT) {
        if (uri == null) return
        val mode = pickMode
        message = null
        loadingSong = true
        viewModelScope.launch {
            try {
                val (info, permitted) = withContext(Dispatchers.IO) {
                    val info = SongInfoLoader.load(getApplication(), uri, kind)
                    info to (kind != SongKind.DOCUMENT || UriPermissions.take(getApplication(), uri))
                }
                if (!permitted) message = Notice(UiText(R.string.s1_msg_permission), problem = true)
                when (mode) {
                    PickMode.NewGame -> {
                        if (info.durationMs < MIN_LENGTH_MS) {
                            message = Notice(UiText(R.string.s1_msg_too_short), problem = true)
                            releaseIfUnused(info)
                            return@launch
                        }
                        song = info
                        rangeStartMs = 0
                        rangeLengthMs = minOf(DEFAULT_LENGTH_MS, info.durationMs)
                        screen = Screen.RANGE
                    }
                    is PickMode.Reassign -> onReassignPicked(mode, info)
                    is PickMode.ImportFind -> onImportSongPicked(mode, info)
                }
            } catch (_: UnsupportedAudioException) {
                message = Notice(UiText(R.string.s1_msg_unsupported), problem = true)
            } catch (_: ProtectedAudioException) {
                message = Notice(UiText(R.string.s1_msg_protected), problem = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = Notice(UiText(R.string.s1_msg_unreadable), problem = true)
            } finally {
                loadingSong = false
            }
        }
    }

    private suspend fun releaseIfUnused(info: SongInfo) = withContext(Dispatchers.IO) {
        if (info.sourceKind != SongKind.DOCUMENT) return@withContext
        SongSources.encode(info.source)?.let { if (games.usageOf(it) == 0) UriPermissions.release(getApplication(), it) }
    }

    private fun discardPickedSong() {
        val picked = song ?: return
        song = null
        if (createdGameId != null) return
        viewModelScope.launch { releaseIfUnused(picked) }
    }

    // ---- 歌對不上（S16、D-70）、重新指定音樂（DQ-01）----

    var mismatchPrompt: SongMismatchPrompt? by mutableStateOf(null)
        private set

    private suspend fun onReassignPicked(mode: PickMode.Reassign, info: SongInfo) {
        val ref = songRefOf(info) ?: return
        val print = songPrint(mode.gameId)
        val verdict = compare(ref, print, mode.label) { games.row(mode.gameId)?.level() }
        val mismatch = verdict.mismatch
        if (mismatch == null) {
            applyReassign(mode.gameId, info, verdict.offsetMs)
        } else {
            mismatchPrompt = SongMismatchPrompt(
                old = mode.label,
                info = info,
                mismatch = mismatch,
                use = { viewModelScope.launch { applyReassign(mode.gameId, info) } },
                discard = { viewModelScope.launch { releaseIfUnused(info) } },
            )
        }
    }

    /** 選的歌是不是關卡的那首：歌名、長度之外，有指紋就聽過再決定。移動後剩不到一個關卡，就當成對不上 */
    private suspend fun compare(song: SongRef, print: SongPrint?, label: SongLabel, level: () -> EditState?): SongVerdict {
        val metadata = SongMatch.check(label.title, label.durationMs, song.title, song.durationMs)
        val heard = print?.let { listener.compare(it, song.uri, song.durationMs) }
        val verdict = SongVerdict.of(metadata, heard)
        if (verdict.offsetMs == 0L) return verdict
        val fits = withContext(Dispatchers.IO) { level()?.shifted(verdict.offsetMs) != null }
        return if (fits) verdict else SongVerdict.Differs(metadata ?: SongMismatch(titleDiffers = false, durationDiffers = false, soundDiffers = true))
    }

    /** 遊戲的歌的指紋。還沒有指紋的舊遊戲，歌還在就現在做 */
    private suspend fun songPrint(gameId: String): SongPrint? {
        val row = withContext(Dispatchers.IO) { games.row(gameId) } ?: return null
        row.song_print?.let(SongPrint::parse)?.let { return it }
        val made = row.song_uri?.let { listener.print(it, row.range_start_ms, row.range_end_ms) } ?: return null
        withContext(Dispatchers.IO) { games.setSongPrint(gameId, made) }
        return made
    }

    /** S16「照樣使用」「換一首」：「換一首」留在 S2 */
    fun confirmMismatch() {
        val prompt = mismatchPrompt ?: return
        mismatchPrompt = null
        prompt.use()
    }

    fun cancelMismatch() {
        val prompt = mismatchPrompt ?: return
        mismatchPrompt = null
        prompt.discard()
    }

    private suspend fun applyReassign(gameId: String, info: SongInfo, offsetMs: Long = 0) {
        val ref = songRefOf(info) ?: return
        val outcome = withContext(Dispatchers.IO) {
            games.reassignSong(gameId, ref, offsetMs).also { r ->
                if (r.oldUri != null && r.oldUri != ref.uri && games.usageOf(r.oldUri) == 0) UriPermissions.release(getApplication(), r.oldUri)
            }
        }
        loadList()
        message = Notice(reassigned(outcome, aligned = offsetMs != 0L), problem = false)
        when (pickReturn) {
            Screen.PREPARE -> openPrepare(gameId)
            Screen.EDIT -> {
                editor?.takeIf { it.gameId == gameId }?.onSongReassigned(ref.uri, ref.title, ref.durationMs, offsetMs)
                screen = Screen.EDIT
            }
            else -> screen = Screen.GAMES
        }
    }

    private fun reassigned(outcome: Reassigned, aligned: Boolean): UiText = if (outcome.others > 0) {
        UiText(if (aligned) R.string.s1_msg_reassigned_others_aligned else R.string.s1_msg_reassigned_others, outcome.others)
    } else {
        UiText(if (aligned) R.string.s1_msg_reassigned_aligned else R.string.s1_msg_reassigned)
    }

    private fun songRefOf(info: SongInfo): SongRef? {
        val uri = SongSources.encode(info.source) ?: return null
        return SongRef(uri, info.sourceKind, info.tagTitle, info.artist, info.fileName, info.durationMs)
    }

    // ---- S12 分享（S1「分享」→ 對話框）----

    var sharing: GameListItem? by mutableStateOf(null)
        private set
    private val levelTransfer = LevelTransfer(app, games)

    fun openShare(gameId: String) {
        sharing = list.firstOrNull { it.id == gameId }
    }

    fun closeShare() {
        sharing = null
    }

    /** 「傳給朋友」：寫到暫存檔，回系統分享畫面的 Intent */
    suspend fun shareIntent(gameId: String): Intent? = try {
        songPrint(gameId)
        withContext(Dispatchers.IO) { levelTransfer.build(gameId, System.currentTimeMillis())?.let(levelTransfer::shareIntent) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        message = Notice(UiText(R.string.s12_save_failed, e.message ?: e.javaClass.simpleName), problem = true)
        null
    }

    /** 「存成檔案」要的預設檔名：歌名.rubato */
    suspend fun levelFileName(gameId: String): String? {
        songPrint(gameId)
        return withContext(Dispatchers.IO) { levelTransfer.build(gameId, System.currentTimeMillis())?.fileName }
    }

    /** 「存成檔案」：系統儲存畫面選好位置後寫入 */
    fun saveLevelTo(gameId: String, uri: Uri?) {
        sharing = null
        if (uri == null) return
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val built = levelTransfer.build(gameId, System.currentTimeMillis()) ?: throw IllegalStateException("no game")
                    levelTransfer.writeTo(uri, built)
                }
                Notice(UiText(R.string.s12_saved), problem = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Notice(UiText(R.string.s12_save_failed, e.message ?: e.javaClass.simpleName), problem = true)
            }
        }
    }

    // ---- S12 匯入 ----

    var importDraft: ImportDraft? by mutableStateOf(null)
        private set

    /** 讀關卡檔（S1 的「匯入關卡」選好檔，或在別的 App 點關卡檔）：驗證通過才進 S12 匯入畫面 */
    fun onLevelFilePicked(uri: Uri?) {
        if (uri == null) return
        if (screen in setOf(Screen.PLAY, Screen.EDIT, Screen.GENERATE, Screen.CALIBRATE, Screen.TOUCH_TEST)) return
        viewModelScope.launch {
            try {
                val level = withContext(Dispatchers.IO) { levelTransfer.read(uri) }
                val draft = ImportDraft(level)
                list.firstOrNull { game ->
                    val old = game.song
                    old != null && game.id !in missingIds && sameSong(level.song, old)
                }?.let {
                    draft.song = it.song
                    draft.sameSongTitle = it.title
                }
                importDraft = draft
                message = null
                screen = Screen.IMPORT_LEVEL
                draft.song?.let { listen(it, draft) }
            } catch (e: LevelFileException) {
                message = Notice(UiText(if (e.problem == LevelFileProblem.TOO_NEW) R.string.s12_err_too_new else R.string.s12_err_not_level), problem = true)
                if (screen != Screen.GAMES) screen = Screen.GAMES
            }
        }
    }

    /** 手機裡已經有同一首歌：歌名都有標籤而且相同，長度差在容許值內（design S12） */
    private fun sameSong(level: LevelSong, mine: SongRef): Boolean {
        val a = level.title?.trim()
        val b = mine.title?.trim()
        return a != null && b != null && a.equals(b, ignoreCase = true) &&
            kotlin.math.abs(level.durationMs - mine.durationMs) <= SongMatch.DURATION_TOLERANCE_MS
    }

    private suspend fun listen(song: SongRef, draft: ImportDraft) {
        draft.verdict = null
        draft.listening = true
        val verdict = compare(song, draft.level.song.print, draft.label) { draft.state }
        if (draft.song != song) return
        draft.verdict = verdict
        draft.listening = false
    }

    fun openImportSongPicker() {
        val draft = importDraft ?: return
        openSongPicker(PickMode.ImportFind(draft.label))
    }

    private suspend fun onImportSongPicked(mode: PickMode.ImportFind, info: SongInfo) {
        val draft = importDraft ?: return
        val ref = songRefOf(info) ?: return
        val verdict = compare(ref, draft.level.song.print, mode.label) { draft.state }
        fun use() {
            val previous = draft.song
            draft.song = ref
            draft.verdict = verdict
            draft.listening = false
            draft.sameSongTitle = null
            screen = Screen.IMPORT_LEVEL
            if (previous != null && previous.uri != ref.uri) viewModelScope.launch { releaseUnusedUri(previous.uri) }
        }
        val mismatch = verdict.mismatch
        if (mismatch == null) {
            use()
        } else {
            mismatchPrompt = SongMismatchPrompt(
                old = mode.label,
                info = info,
                mismatch = mismatch,
                use = ::use,
                discard = { viewModelScope.launch { releaseIfUnused(info) } },
            )
        }
    }

    private suspend fun releaseUnusedUri(uri: String) = withContext(Dispatchers.IO) {
        if (!uri.startsWith("content://media/") && games.usageOf(uri) == 0) UriPermissions.release(getApplication(), uri)
    }

    /** 「匯入」（選了歌）或「先匯入，之後再選歌」（UQ-05）：一律新增一個遊戲，不蓋掉舊的 */
    fun confirmImport(withSong: Boolean) {
        val draft = importDraft ?: return
        if (draft.busy || draft.createdId != null) return
        if (withSong && (draft.song == null || draft.listening)) return
        val chosen = if (withSong) draft.song else null
        val offsetMs = if (withSong) draft.verdict?.offsetMs ?: 0 else 0
        draft.busy = true
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val level = draft.shifted(offsetMs)
                    games.create(
                        song = chosen,
                        rangeStartMs = level.rangeStartMs,
                        rangeEndMs = level.rangeEndMs,
                        chart = level.chart,
                        nowMs = System.currentTimeMillis(),
                        label = draft.label,
                        print = level.song.print,
                    )
                }
                loadList()
                selectedId = id
                draft.createdId = id
                message = Notice(UiText(R.string.s12_imported), problem = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = Notice(UiText(R.string.s12_err_import_failed), problem = true)
            } finally {
                draft.busy = false
            }
        }
    }

    /** 匯入完成的「開始玩」 */
    fun importedPlay(gameId: String) {
        importDraft = null
        openPrepare(gameId)
    }

    /** 離開匯入畫面：沒匯入就丟掉選到的歌，釋放剛拿的長期權限 */
    fun closeImport() {
        val draft = importDraft
        importDraft = null
        if (draft != null && draft.createdId == null) {
            draft.song?.let { picked -> viewModelScope.launch { releaseUnusedUri(picked.uri) } }
        }
        go(Screen.GAMES)
    }

    // ---- 建立（S3 → S4）----

    /** S3「建立」→ S4；產生完存成一筆遊戲 */
    fun startGenerate() {
        val info = song ?: return
        generate(PendingGeneration(info, rangeStartMs, rangeStartMs + rangeLengthMs, UUID.randomUUID().toString()))
    }

    private fun resumeGenerate(work: PendingGeneration) {
        song = work.song
        rangeStartMs = work.startMs
        rangeLengthMs = work.endMs - work.startMs
        generation = GenerationUi.Running(GenerationStage.DECODE, 0f)
        generationInterrupted = true
        screen = Screen.GENERATE
        job = viewModelScope.launch {
            val finished = withContext(Dispatchers.IO) { games.list().any { it.id == work.gameId } }
            if (finished) {
                createdGameId = work.gameId
                selectedId = work.gameId
                forgetGenerating()
                go(Screen.GAMES)
            } else {
                job = null
                generate(work, interrupted = true)
            }
        }
    }

    private fun generate(work: PendingGeneration, interrupted: Boolean = false) {
        job?.cancel()
        generating = work
        saved[PendingGeneration.KEY] = work.toBundle()
        generationInterrupted = interrupted
        generation = GenerationUi.Running(GenerationStage.DECODE, 0f)
        screen = Screen.GENERATE
        job = viewModelScope.launch {
            val outcome = try {
                val generated = GenerationPipeline(getApplication()).run(work.song, work.startMs, work.endMs) { stage, progress ->
                    generation = GenerationUi.Running(stage, progress)
                }
                withContext(Dispatchers.IO) {
                    games.create(songRefOf(work.song), work.startMs, work.endMs, generated.song.chart, System.currentTimeMillis(), work.gameId, print = generated.print)
                }
                loadList()
                createdGameId = work.gameId
                selectedId = work.gameId
                GenerationUi.Done(generated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SongUnavailableException) {
                GenerationUi.Failed(UiText(R.string.s4_fail_unavailable), GenerationUi.Remedy.OTHER_SONG)
            } catch (_: AudioDecodeException) {
                GenerationUi.Failed(UiText(R.string.s4_fail_decode), GenerationUi.Remedy.OTHER_SONG)
            } catch (_: NoRhythmException) {
                GenerationUi.Failed(UiText(R.string.s4_fail_no_rhythm), GenerationUi.Remedy.OTHER_RANGE)
            } catch (_: OutOfMemoryError) {
                GenerationUi.Failed(UiText(R.string.s4_fail_memory), GenerationUi.Remedy.OTHER_RANGE)
            } catch (e: Exception) {
                GenerationUi.Failed(UiText(R.string.s4_fail_other, e.javaClass.simpleName), GenerationUi.Remedy.TRY_AGAIN)
            }
            forgetGenerating()
            generation = outcome
        }
    }

    private fun forgetGenerating() {
        generating = null
        saved.remove<Bundle>(PendingGeneration.KEY)
    }

    /** S4「取消」：回 S3，範圍保留 */
    fun cancelGenerate() {
        val running = job
        val id = generating?.gameId
        job = null
        forgetGenerating()
        generation = GenerationUi.Idle
        screen = Screen.RANGE
        viewModelScope.launch {
            running?.cancelAndJoin()
            if (id != null) withContext(Dispatchers.IO) { games.delete(id) }
        }
    }

    // ---- S14 準備開始 ----

    /** 每次開始都重新解碼（D-62），讀完做開始前的檢查；沒有要提醒的就直接進 S5 */
    fun openPrepare(gameId: String) {
        val game = list.firstOrNull { it.id == gameId } ?: return
        prepare?.job?.cancel()
        val state = PrepareState(game)
        prepare = state
        screen = Screen.PREPARE
        state.job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val stored = games.chart(gameId) ?: throw IllegalStateException("no chart")
                    state.chart = SpeedLayout.apply(ChartJson.decode(stored.chartJson), game.speed, game.rangeStartMs, game.rangeEndMs)
                    state.chartRev = stored.chartRev
                    state.bestRec = bestRecords.get(gameId, game.speed)
                    val uri = game.song?.uri
                    state.pcm = if (uri == null) {
                        null
                    } else {
                        try {
                            val durationMs = game.song.durationMs
                            val endMs = minOf(game.rangeEndMs + GenerationPipeline.DECODE_TAIL_MS, durationMs).coerceAtLeast(game.rangeStartMs + 1)
                            AudioFileDecoder(getApplication()).decode(
                                source = SongSources.decode(uri),
                                startUs = maxOf(0L, game.rangeStartMs - GenerationPipeline.DECODE_LEAD_MS) * 1000,
                                endUs = endMs * 1000,
                                onProgress = { state.progress = it },
                                isCancelled = { !isActive },
                            )
                        } catch (_: SongUnavailableException) {
                            null
                        } catch (_: AudioDecodeException) {
                            null
                        }
                    }
                    state.pcm?.let { rememberSound(game, it) }
                }
                background.prepare()
                state.progress = 1f
                state.loaded = true
                evaluate(state)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failPrepare(R.string.s1_msg_game_unreadable)
            } catch (_: OutOfMemoryError) {
                failPrepare(R.string.s4_fail_memory)
            }
        }
    }

    /** 還沒有指紋的舊遊戲，第一次玩的時候補上 */
    private fun rememberSound(game: GameListItem, pcm: DecodedPcm) {
        if (games.songPrint(game.id) != null) return
        SongListener.print(pcm, game.rangeStartMs, game.rangeEndMs)?.let { games.setSongPrint(game.id, it) }
    }

    private fun failPrepare(@StringRes reason: Int) {
        prepare = null
        screen = Screen.GAMES
        message = Notice(UiText(reason), problem = true)
    }

    private fun guaranteedFingers(): Int {
        val pm = getApplication<Application>().packageManager
        return if (pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND)) 5 else 2
    }

    private fun evaluate(state: PrepareState) {
        val output = outputs.current()
        state.output = output
        state.offsetMs = latency(output, state.hasMusic).offsetMs
        val touchMax = device.touchMaxFingers
        state.alerts = PrepareChecks.alerts(
            hasMusic = state.hasMusic,
            output = output,
            calibrated = output != null && device.calibrationEntry(output) != null,
            simultaneous = state.game.maxSimul,
            touchMax = touchMax,
            guaranteedFingers = guaranteedFingers(),
            alreadyWarned = touchMax != null && prefs.wasWarned(state.game.id, state.chartRev, touchMax),
            answers = state.answers,
        )
        if (state.alerts.isEmpty()) proceed(state)
    }

    /** 沒有要提醒的了：通話中不能開始；第一次玩先看 S15；然後進 S5 */
    private fun proceed(state: PrepareState) {
        if (inCall()) {
            state.callNotice = true
            return
        }
        state.callNotice = false
        if (!device.tutorialSeen) {
            screen = Screen.HOW_TO
        } else {
            startPrepared(state)
        }
    }

    private fun inCall(): Boolean {
        val mode = getApplication<Application>().getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
    }

    fun retryPrepare() = prepare?.let(::evaluate)

    fun onPrepareOutputChanged() {
        val state = prepare ?: return
        if (screen != Screen.PREPARE || !state.loaded || outputs.current() == state.output) return
        state.answers = state.answers.copy(calibrationSkipped = false)
        evaluate(state)
    }

    // ---- S10（從 S14、S6 進來）----

    fun openCalibration() {
        settingsState.refreshOutput()
        go(Screen.CALIBRATE)
    }

    fun leaveCalibration() {
        val paused = play
        if (paused == null) {
            backToPrepare()
        } else {
            paused.calibrationClosed()
            screen = Screen.PLAY
        }
    }

    fun acceptMissingMusic() = answer { it.copy(missingMusicAccepted = true) }

    fun skipCalibration() = answer { it.copy(calibrationSkipped = true) }

    fun acceptTouchLimit() {
        val state = prepare ?: return
        device.touchMaxFingers?.let { prefs.markWarned(state.game.id, state.chartRev, it) }
        answer { it.copy(touchAccepted = true) }
    }

    private fun answer(change: (PrepareAnswers) -> PrepareAnswers) {
        val state = prepare ?: return
        state.answers = change(state.answers)
        evaluate(state)
    }

    /** S10、S11 回到 S14：再檢查一次（校正過、測過就不會再提醒） */
    fun backToPrepare() {
        val state = prepare
        if (state == null) {
            screen = Screen.GAMES
            return
        }
        screen = Screen.PREPARE
        evaluate(state)
    }

    /** S15「知道了，開始」 */
    fun tutorialDone() {
        device.tutorialSeen = true
        val state = prepare
        if (state == null) screen = Screen.GAMES else startPrepared(state)
    }

    private fun startPrepared(state: PrepareState) {
        if (screen == Screen.PLAY) return
        val chart = state.chart ?: return
        val game = state.game
        val song = PlayableSong(game.title ?: getApplication<Application>().getString(R.string.common_untitled), game.artist, state.pcm, chart, game.rangeStartMs, game.rangeEndMs, game.difficulty, game.speed)
        viewModelScope.launch(Dispatchers.IO) { games.markPlayed(game.id, System.currentTimeMillis()) }
        beginPlay(song, game.id, game.song?.uri, state.hasMusic)
        state.pcm = null
    }

    // ---- 遊玩（S5～S7）----

    private fun latency(output: OutputDevice?, hasMusic: Boolean): OutputLatency = when {
        !hasMusic -> OutputLatency(DefaultLatency.TOUCH_ONLY_MS, OutputLatency.Basis.TOUCH_ONLY)
        output == null -> OutputLatency(DefaultLatency.forKind(OutputKind.SPEAKER), OutputLatency.Basis.PRESET)
        else -> OutputLatency(device.offsetFor(output), if (device.calibrationEntry(output) != null) OutputLatency.Basis.MEASURED else OutputLatency.Basis.PRESET)
    }

    /** 目前輸出裝置要扣的延遲校正（毫秒），S8 邊播邊加點和遊玩判定用同一個算法（[latency]） */
    private fun compensationFor(hasMusic: Boolean): Int = latency(outputs.current(), hasMusic).offsetMs

    /** 測試譜面（除錯入口）：沒有音樂，固定含點擊、長按、畫線；不存成績 */
    fun playDemo() {
        val chart = DemoChart.build()
        val notes = chart.playableNotes(DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS)
        beginPlay(
            PlayableSong(
                title = DemoChart.TITLE,
                artist = null,
                pcm = null,
                chart = chart,
                rangeStartMs = DemoChart.RANGE_START_MS,
                rangeEndMs = DemoChart.RANGE_END_MS,
                difficulty = Difficulty.of(notes, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS),
            ),
            gameId = null,
            songUri = null,
            hasMusic = false,
        )
    }

    fun replay() {
        val shown = result ?: return
        val id = shown.gameId
        if (id != null) openPrepare(id) else playDemo()
    }

    /** 開一局（S5）；instrumentation 測試（PlayRecreateTest）也直接從這裡開 */
    internal fun beginPlay(song: PlayableSong, gameId: String?, songUri: String?, hasMusic: Boolean, isTrial: Boolean = false) {
        message = null
        playingGameId = gameId
        endPlay()
        val chosen = gameSettings.load()
        play = PlayController(
            getApplication(),
            song,
            settings,
            PlayOptions(chosen.hitSound, chosen.hitSoundBluetooth, device.refreshChoice),
            isTrial = isTrial,
            vibration = if (chosen.haptic) LiveVibration.ifSupported(getApplication()) else null,
            picture = background.picture,
            latencyOf = { latency(it, hasMusic) },
        ) { summary -> if (isTrial) exitPlay() else showResult(song, summary, gameId, songUri) }
        screen = Screen.PLAY
    }

    private fun showResult(song: PlayableSong, summary: ScoreSummary, gameId: String?, songUri: String?) {
        viewModelScope.launch {
            val update = gameId?.let { id ->
                try {
                    withContext(Dispatchers.IO) { bestRecords.record(id, song.speed, summary, System.currentTimeMillis()) }
                } catch (_: Exception) {
                    null
                }
            }
            result = ResultUi(song.withoutMusic(), summary, gameId, songUri, update)
            endPlay()
            screen = Screen.RESULT
        }
    }

    /** 遊玩畫面離開（結束、不記成績）：回 S1，試玩回 S8 停在結束的地方，釋放這一局的音訊 */
    fun exitPlay() {
        val trialEndMs = play?.takeIf { it.isTrial }?.pausedAtMs
        endPlay()
        val editing = editor
        if (trialEndMs != null && editing != null) {
            editing.onTrialFinished(trialEndMs)
            screen = Screen.EDIT
        } else {
            go(Screen.GAMES)
        }
    }

    /** 這一局不要了：釋放播放器、打擊音效、音訊焦點（遊玩畫面拆掉時不釋放，見 [play]） */
    private fun endPlay() {
        play?.release()
        play = null
    }

    override fun onCleared() {
        endPlay()
        editor?.release()
    }

    // ---- S18 遊玩紀錄 ----

    fun openRecords(gameId: String) {
        val game = list.firstOrNull { it.id == gameId } ?: return
        message = null
        screen = Screen.RECORDS
        records = RecordsModel(game, playRecords)
        reloadRecords()
    }

    fun reloadRecords() {
        val opened = records ?: return
        viewModelScope.launch { opened.load() }
    }

    // ---- S8 修改關卡 ----

    /** S1、S7、S14 的「修改」：帶真的 gameId，讀、存都走資料庫 */
    fun openEditor(gameId: String) {
        viewModelScope.launch {
            val (stored, draft, hasBest) = withContext(Dispatchers.IO) {
                Triple(chartStore.load(gameId), draftStore.load(gameId), bestRecords.exists(gameId))
            }
            if (stored == null) return@launch
            background.prepare()
            val loaded = prepare?.takeIf { it.game.id == gameId && it.loaded }?.pcm
            editor?.release()
            editor = EditorController(
                context = getApplication(),
                scope = viewModelScope,
                game = stored,
                initialPcm = loaded,
                chartStore = chartStore,
                draftStore = draftStore,
                draft = draft,
                hasBestRecord = hasBest,
                compensationMs = ::compensationFor,
                onTrial = { trial -> beginPlay(trial, null, null, trial.pcm != null, isTrial = true) },
                onLeave = {
                    editor = null
                    selectedId = gameId
                    go(Screen.GAMES)
                },
                onReassign = { openReassignPicker(gameId) },
                snap = device.editSnap,
                onSnap = { device.editSnap = it },
            ).also { it.maxFingers = device.touchMaxFingers }
            prepare?.job?.cancel()
            prepare = null
            screen = Screen.EDIT
        }
    }

    /** 切到背景：沒存的修改存成草稿（S8） */
    fun onHostStopped() {
        backup.auto.onAppLeft()
        editor?.onHostStopped()
    }

    companion object {
        /** 預設從頭開始的前 1 分半（F1、WD-30） */
        const val DEFAULT_LENGTH_MS = 90_000L
        const val MIN_LENGTH_MS = 10_000L

        /** 範圍最長 5 分鐘（F1、DQ-02） */
        const val MAX_LENGTH_MS = 300_000L

        fun countsText(song: PlayableSong): String {
            val counts = ChartStats.counts(song.chart.playableNotes(song.rangeStartMs, song.rangeEndMs))
            return "點擊 ${counts.tap} · 長按 ${counts.hold} · 畫線 ${counts.line}"
        }
    }
}
