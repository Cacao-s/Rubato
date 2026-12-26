package com.ruru.rubato.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.db.GameListItem
import com.ruru.rubato.db.PlayRecord
import com.ruru.rubato.db.PlayRecordRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** S18 遊玩紀錄：這個關卡的，或全部歌曲的 */
class RecordsModel(val game: GameListItem, private val store: PlayRecordRepository) {
    enum class Scope { GAME, ALL }

    var scope: Scope by mutableStateOf(Scope.GAME)
    var failed: Boolean by mutableStateOf(false)
        private set
    private var all: List<PlayRecord>? by mutableStateOf(null)

    /** 新的在前面；還在讀是 null */
    val shown: List<PlayRecord>? get() = if (scope == Scope.ALL) all else all?.filter { it.gameId == game.id }

    suspend fun load() {
        try {
            all = withContext(Dispatchers.IO) { store.list() }
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
}
