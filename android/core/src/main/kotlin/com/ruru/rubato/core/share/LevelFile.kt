package com.ruru.rubato.core.share

import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartFormatException
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartTooNewException
import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.edit.RangeRules
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** 關卡檔裡的歌（D-70 比對用）：標籤原文，沒有就是 null；[fileName] 只在歌名是 null 時才有（M-25） */
data class LevelSong(
    val title: String?,
    val artist: String?,
    val fileName: String?,
    val durationMs: Long,
    /** What the song sounds like, to line the level up with another copy of it. */
    val print: SongPrint? = null,
)

/** 分享關卡檔（`.rubato`，data-model〈分享關卡檔〉）：歌的資訊、範圍、整份譜面；不含音樂、最佳紀錄、難度 */
data class LevelFile(
    val appVersion: String,
    val exportedAt: Long,
    val song: LevelSong,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val chart: Chart,
)

/** 匯入失敗的原因：不是關卡檔或壞了，或來自較新版的 App（design S12） */
enum class LevelFileProblem { NOT_LEVEL, TOO_NEW }

class LevelFileException(val problem: LevelFileProblem, message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 關卡檔的讀寫。匯入的檔案是別人給的，當不可信資料檢查（D-16）：
 * 大小、`kind`、`format`、字串長度、範圍、譜面規則、範圍內至少一個啟用的點。
 */
object LevelFileCodec {
    const val KIND = "rubato.level"
    const val FORMAT = 1
    const val EXTENSION = "rubato"
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_TEXT_LENGTH = 500

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(file: LevelFile): String {
        val chartElement = json.parseToJsonElement(ChartJson.encode(file.chart))
        val root = buildJsonObject {
            put("kind", KIND)
            put("format", FORMAT)
            put("appVersion", file.appVersion)
            put("exportedAt", file.exportedAt)
            put(
                "song",
                buildJsonObject {
                    put("title", file.song.title)
                    put("artist", file.song.artist)
                    put("fileName", if (file.song.title == null) file.song.fileName else null)
                    put("durationMs", file.song.durationMs)
                    file.song.print?.let { put("print", it.text) }
                },
            )
            put(
                "range",
                buildJsonObject {
                    put("startMs", file.rangeStartMs)
                    put("endMs", file.rangeEndMs)
                },
            )
            put("chart", chartElement)
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun decode(bytes: ByteArray): LevelFile {
        if (bytes.size > MAX_BYTES) throw notLevel("file is larger than $MAX_BYTES bytes")
        val text = try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw notLevel("not UTF-8", e)
        }
        return decode(text)
    }

    fun decode(text: String): LevelFile {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject ?: throw notLevel("root is not an object")
        } catch (e: SerializationException) {
            throw notLevel("not JSON", e)
        } catch (e: IllegalArgumentException) {
            throw notLevel("not JSON", e)
        }
        if (root.string("kind") != KIND) throw notLevel("kind is not $KIND")
        val format = root.int("format") ?: throw notLevel("format is missing")
        if (format < 1) throw notLevel("format must be >= 1")
        if (format > FORMAT) throw LevelFileException(LevelFileProblem.TOO_NEW, "format $format is newer than $FORMAT")

        val songObject = root["song"] as? JsonObject ?: throw notLevel("song is missing")
        val duration = songObject.long("durationMs") ?: throw notLevel("song.durationMs is missing")
        if (duration <= 0) throw notLevel("song.durationMs must be > 0")
        if (duration > ChartValidator.MAX_TIME_MS) throw notLevel("song.durationMs is out of range")
        val song = LevelSong(
            title = songObject.nullableText("title"),
            artist = songObject.nullableText("artist"),
            fileName = songObject.nullableText("fileName"),
            durationMs = duration,
            print = songObject.string("print")?.let(SongPrint::parse),
        )
        val rangeObject = root["range"] as? JsonObject ?: throw notLevel("range is missing")
        val start = rangeObject.long("startMs") ?: throw notLevel("range.startMs is missing")
        val end = rangeObject.long("endMs") ?: throw notLevel("range.endMs is missing")
        RangeRules.validate(start, end)?.let { throw notLevel("range is not valid: $it") }

        val chartElement = root["chart"] as? JsonObject ?: throw notLevel("chart is missing")
        val chart = try {
            ChartJson.decode(chartElement.toString())
        } catch (e: ChartTooNewException) {
            throw LevelFileException(LevelFileProblem.TOO_NEW, e.message.orEmpty(), e)
        } catch (e: ChartFormatException) {
            throw notLevel(e.message.orEmpty(), e)
        }
        val problems = ChartValidator.rangeProblems(chart, start, end)
        if (problems.isNotEmpty()) throw notLevel(problems.joinToString("; "))

        return LevelFile(
            appVersion = root.nullableText("appVersion").orEmpty(),
            exportedAt = root.long("exportedAt") ?: 0L,
            song = song,
            rangeStartMs = start,
            rangeEndMs = end,
            chart = chart,
        )
    }

    /** 預設檔名「歌名.rubato」：檔名不能用的字元換成 `_`（design S12） */
    fun defaultFileName(label: String): String {
        val cleaned = label.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(80).ifEmpty { "rubato" }
        return "$cleaned.$EXTENSION"
    }

    private fun notLevel(message: String, cause: Throwable? = null) = LevelFileException(LevelFileProblem.NOT_LEVEL, message, cause)

    private fun JsonObject.primitive(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

    private fun JsonObject.string(key: String): String? = primitive(key)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? = primitive(key)?.takeIf { !it.isString }?.intOrNull

    private fun JsonObject.long(key: String): Long? = primitive(key)?.takeIf { !it.isString }?.longOrNull

    private fun JsonObject.nullableText(key: String): String? {
        val element: JsonElement = this[key] ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) throw notLevel("$key must be a string or null")
        if (primitive.content.length > MAX_TEXT_LENGTH) throw notLevel("$key is longer than $MAX_TEXT_LENGTH")
        return primitive.content
    }
}
