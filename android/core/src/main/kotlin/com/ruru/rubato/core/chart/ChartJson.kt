package com.ruru.rubato.core.chart

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

/** 譜面讀不懂或不合規則（存檔、匯入、還原共用，D-11、D-16） */
open class ChartFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 譜面的 `v` 或 `geo` 比 App 新：請玩家先更新 App（design S12、data-model〈Migration 與版本〉） */
class ChartTooNewException(val field: String, val found: Int, val supported: Int) :
    ChartFormatException("chart $field $found is newer than supported $supported")

/**
 * 譜面 JSON 的讀寫（data-model〈譜面 JSON〉，欄位名照 M-15）。
 * - 讀：先看 `v`，舊版在記憶體一路升級到目前版本（M-17），再轉成 [Chart] 並檢查。
 * - 寫：一律寫目前版本；比例座標、重要度取 3 位小數，BPM、拉桿倍率取 1 位小數（D-13、D-45）。
 */
object ChartJson {
    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun decode(text: String): Chart = decode(text, ChartMigrations.DEFAULT)

    internal fun decode(text: String, migrations: ChartMigrations): Chart {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw ChartFormatException("chart is not valid JSON", e)
        }
        val upgraded = migrations.upgrade(root as? JsonObject ?: throw ChartFormatException("chart must be a JSON object"))
        val dto = try {
            json.decodeFromJsonElement(ChartDto.serializer(), upgraded)
        } catch (e: SerializationException) {
            throw ChartFormatException("chart fields are invalid: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ChartFormatException("chart fields are invalid: ${e.message}", e)
        }
        val chart = dto.toChart()
        ChartValidator.requireValid(chart)
        return chart
    }

    fun encode(chart: Chart): String = json.encodeToString(ChartDto.serializer(), chart.toDto())
}

/**
 * 舊版譜面的升級入口（M-17）：`steps[v]` 把 v 版的 JSON 轉成 v + 1 版，`v` 欄位由這裡改寫。
 * 譜面格式改版時，在 [DEFAULT] 加一步並把 [ChartJson.CURRENT_VERSION] 加一（同時 `user_version` 也要加一）。
 */
class ChartMigrations(
    val currentVersion: Int,
    private val steps: Map<Int, (JsonObject) -> JsonObject>,
) {
    init {
        for (v in 1 until currentVersion) require(v in steps) { "missing chart migration $v -> ${v + 1}" }
    }

    fun upgrade(chart: JsonObject): JsonObject {
        var version = (chart["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw ChartFormatException("chart v is missing or not an integer")
        if (version < 1) throw ChartFormatException("chart v must be >= 1, was $version")
        if (version > currentVersion) throw ChartTooNewException("v", version, currentVersion)
        var current = chart
        while (version < currentVersion) {
            val step = steps.getValue(version)
            version++
            current = JsonObject(step(current) + ("v" to JsonPrimitive(version)))
        }
        return current
    }

    companion object {
        val DEFAULT = ChartMigrations(ChartJson.CURRENT_VERSION, emptyMap())
    }
}

internal fun round3(value: Double): Double = (value * 1000.0).roundToLong() / 1000.0

internal fun round1(value: Double): Double = (value * 10.0).roundToLong() / 10.0

@Serializable
internal data class ChartDto(
    val v: Int,
    val geo: Int,
    val timing: TimingDto,
    val sweep: SweepDto,
    val density: DensityDto,
    val analyzed: List<AnalyzedSpanDto>,
    val notes: List<NoteDto>,
)

@Serializable
internal data class TimingDto(val bpm: Double, val variable: Boolean, val beats: List<Long>, val bars: List<Int>)

@Serializable
internal data class SweepDto(val periodMs: Long, val originMs: Long, val yTop: Double, val yBot: Double, val firstDir: String)

@Serializable
internal data class DensityDto(val value: Double, val base: Int)

@Serializable
internal data class AnalyzedSpanDto(val startMs: Long, val endMs: Long, val gen: String, val cfg: Int)

@Serializable
internal data class NoteDto(
    val t: Long,
    val k: String,
    val x: Double,
    val d: Long? = null,
    val p: List<@Serializable(with = LinePointAsArraySerializer::class) LinePoint>? = null,
    val s: String,
    val i: Double? = null,
    val on: Boolean,
)

/** 畫線的點寫成 `[時間, x]`（data-model〈譜面 JSON〉`p`） */
internal object LinePointAsArraySerializer : KSerializer<LinePoint> {
    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor

    override fun serialize(encoder: Encoder, value: LinePoint) {
        val out = encoder as? JsonEncoder ?: throw SerializationException("line points are JSON only")
        out.encodeJsonElement(buildJsonArray {
            add(value.t)
            add(round3(value.x))
        })
    }

    override fun deserialize(decoder: Decoder): LinePoint {
        val input = decoder as? JsonDecoder ?: throw SerializationException("line points are JSON only")
        val array = input.decodeJsonElement() as? JsonArray
        if (array == null || array.size != 2) throw SerializationException("line point must be [time, x]")
        val time = (array[0] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?: throw SerializationException("line point time must be an integer")
        val x = (array[1] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            ?: throw SerializationException("line point x must be a number")
        return LinePoint(time, x)
    }
}

private fun ChartDto.toChart(): Chart = Chart(
    geometryVersion = geo,
    timing = Timing(timing.bpm, timing.variable, timing.beats, timing.bars),
    sweep = Sweep(
        periodMs = sweep.periodMs,
        originMs = sweep.originMs,
        yTop = sweep.yTop,
        yBot = sweep.yBot,
        firstDir = SweepDirection.fromCode(sweep.firstDir)
            ?: throw ChartFormatException("unknown sweep.firstDir '${sweep.firstDir}'"),
    ),
    density = Density(density.value, density.base),
    analyzed = analyzed.map { AnalyzedSpan(it.startMs, it.endMs, it.gen, it.cfg) },
    notes = notes.mapIndexed { index, note -> note.toNote(index) }
        .sortedWith(compareBy<Note> { it.t }.thenBy { it.x }),
)

private fun NoteDto.toNote(index: Int): Note {
    val source = NoteSource.fromCode(s) ?: throw ChartFormatException("notes[$index]: unknown source '$s'")
    return when (NoteKind.fromCode(k)) {
        NoteKind.TAP -> TapNote(t, x, source, i, on)
        NoteKind.HOLD -> HoldNote(t, x, d ?: throw ChartFormatException("notes[$index]: hold needs d"), source, i, on)
        NoteKind.LINE -> LineNote(t, x, p ?: throw ChartFormatException("notes[$index]: line needs p"), source, i, on)
        null -> throw ChartFormatException("notes[$index]: unknown kind '$k'")
    }
}

private fun Chart.toDto(): ChartDto = ChartDto(
    v = ChartJson.CURRENT_VERSION,
    geo = geometryVersion,
    timing = TimingDto(round1(timing.bpm), timing.variable, timing.beats, timing.bars),
    sweep = SweepDto(sweep.periodMs, sweep.originMs, round3(sweep.yTop), round3(sweep.yBot), sweep.firstDir.code),
    density = DensityDto(round1(density.value), density.base),
    analyzed = analyzed.map { AnalyzedSpanDto(it.startMs, it.endMs, it.gen, it.cfg) },
    notes = notes.sortedWith(compareBy<Note> { it.t }.thenBy { it.x }).map { it.toDto() },
)

private fun Note.toDto(): NoteDto = NoteDto(
    t = t,
    k = kind.code,
    x = round3(x),
    d = (this as? HoldNote)?.durationMs,
    p = (this as? LineNote)?.points,
    s = source.code,
    i = importance?.let(::round3),
    on = enabled,
)
