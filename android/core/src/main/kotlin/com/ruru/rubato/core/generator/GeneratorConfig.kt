package com.ruru.rubato.core.generator

/**
 * 自動產生的門檻與權重（D-40、D-44、D-45、`research/tech-analysis.md`〈5. 規則轉節奏點〉）。
 * 全部是初值，試玩原型再調。改任何一個，同一首歌產生的結果就會不同，要把 [VERSION] 加一（寫進 `analyzed[].cfg`）。
 * 長度、速度一律用「拍」或「相對這首歌」算，取 max 的毫秒數是太快的歌的下限。
 */
data class GeneratorConfig(
    /** 音符開頭往 ±35 ms 內最近的 SuperFlux 起音靠 */
    val onsetAlignMs: Long = 35,
    /** 離 1/4 拍格線 30 ms 以內就吸到格線上，超過照原本的時間（保留切分、搖擺） */
    val gridSnapMs: Long = 30,

    /** D-40 白噪音的假起音：同一頻段裡，強度不到「第 90 百分位 × 0.15」的起音丟掉 */
    val onsetReferencePercentile: Double = 0.9,
    val onsetMinRelativeStrength: Double = 0.15,

    /** 主旋律只看人聲音域（D-43 `constrain_frequency`） */
    val melodyMinMidi: Int = 40,
    val melodyMaxMidi: Int = 84,
    /** 被更高的音截斷後剩不到這麼長的，不算旋律 */
    val melodyMinNoteMs: Long = 60,

    /** 一小節裡 YAMNet 說有人聲的時間佔一半以上，這小節算有人聲 */
    val vocalBarRatio: Double = 0.5,
    /** 沒有 YAMNet 時改看主旋律：一小節裡有旋律音的時間佔 40% 以上算有人聲（tech-analysis〈做不到時的替代規則〉） */
    val melodyCoverageForVocal: Double = 0.4,
    /** 至少連續 2 小節才換段（D-44 風險） */
    val minSectionBars: Int = 2,

    /** 長按（拉長的音）：長度 ≥ max(1 拍, 400 ms) */
    val longNoteMinBeats: Double = 1.0,
    val longNoteMinMs: Long = 400,
    /** 長按（高音）：音高在這首歌主旋律的前 15%，而且長度 ≥ max(0.5 拍, 250 ms) */
    val highNotePercentile: Double = 0.85,
    val highNoteMinBeats: Double = 0.5,
    val highNoteMinMs: Long = 250,
    /** 唱得快：連續 ≥ 4 個音，開頭間隔都 ≤ max(0.25 拍, 150 ms) */
    val fastIntervalBeats: Double = 0.25,
    val fastIntervalMs: Long = 150,
    val fastMinNotes: Int = 4,
    /** 連著唱：前後音的間隙 ≤ 40 ms、每步音高差 ≤ 5 個半音；連著唱的音至少 3 個才畫線 */
    val legatoGapMs: Long = 40,
    val legatoMaxStep: Int = 5,
    val minLineNotes: Int = 3,
    /**
     * 沒有人聲但有旋律的段落（WD-13 修訂，使用者 2026-12-22）：旋律音也產生長按和畫線，點擊仍跟著鼓。
     * 依據：示範歌曲（160 BPM、90 秒、整首無人聲、Basic Pitch 1,141 個音），每個值只動一個、其他固定；括號是長按／畫線個數，點擊固定 371。
     * - 長按長度 ≥ max([instrumentalHoldMinBeats] 拍, [instrumentalHoldMinMs] ms）：
     *   1 拍／400 ms 只有 5 個；1 拍／300 ms 14；0.75 拍／300 ms 24（選這個，約每 4 秒 1 個）；0.75 拍／250 ms 35；0.5 拍／250 ms 52（太密，難度 47）。
     * - 畫線開頭間隔 ≤ max([instrumentalRunIntervalBeats] 拍, [instrumentalRunIntervalMs] ms）：0.25 拍 0 條；0.5 拍 6；0.75 拍 10（選這個）；1 拍 11，再大就是慢旋律也變線。
     * - 畫線音數 [instrumentalMinLineNotes]：3 個 10 條；4 個 4 條；5 個 0 條。選 3，和人聲的畫線一樣。
     * - 前後音間隙 [instrumentalLegatoGapMs]：30、60、100、150 ms 結果完全一樣，取 60 ms；每步音高 [instrumentalMaxStep]：2 個半音 6 條起，5、7 一樣，取 5（和人聲一致）。
     * - 結果（無人聲示範歌曲）：點擊 371、長按 24、畫線 10，難度 27 → 41。
     * 試玩原型再調。
     */
    val instrumentalHoldMinBeats: Double = 0.75,
    val instrumentalHoldMinMs: Long = 300,
    val instrumentalRunIntervalBeats: Double = 0.75,
    val instrumentalRunIntervalMs: Long = 150,
    val instrumentalLegatoGapMs: Long = 60,
    val instrumentalMaxStep: Int = 5,
    val instrumentalMinLineNotes: Int = 3,
    /** 密集點擊每秒最多 8 個（兩手輪流） */
    val maxTapsPerSecond: Double = 8.0,
    /** 最後一個點（長按的尾巴）距離結束時間至少 0.5 拍 */
    val endMarginBeats: Double = 0.5,
    /** 沒有人聲的段落：小節頭的低頻起音比這首歌 75% 的低頻起音強時，左右各一個（D-61 上限 2） */
    val pairStrongerThan: Double = 0.75,

    /** D-45 重要度 ＝ 0.35 × 拍位 ＋ 0.35 × 強度 ＋ 0.2 × 角色 ＋ 0.1 × 樂句 */
    val weightBeat: Double = 0.35,
    val weightStrength: Double = 0.35,
    val weightRole: Double = 0.2,
    val weightPhrase: Double = 0.1,
    /** 前面空了 1 拍以上之後的第一個點算樂句開頭 */
    val phraseGapBeats: Double = 1.0,
    /** 候選池最多是預設點數的 1 倍（拉桿上限 2.0 倍） */
    val poolRatio: Double = 1.0,
    /** 候選和其他點至少隔 1/4 拍 */
    val poolMinGapBeats: Double = 0.25,
    /** 往下拉時，原本有點的每 2 拍至少留 1 個 */
    val floorWindowBeats: Double = 2.0,

    /** 改範圍（WD-31）：新段前後多帶 4 拍；新舊拍點差 20 ms 以內照舊格線延伸；落在舊點 1 拍以內的新點丟掉 */
    val seamPadBeats: Int = 4,
    val seamBeatToleranceMs: Long = 20,
    val seamExcludeBeats: Double = 1.0,

    val placement: PlacementConfig = PlacementConfig(),
) {
    companion object {
        /** 門檻設定的版本，寫進 `analyzed[].cfg` */
        const val VERSION = 3
    }
}

/**
 * 左右位置的打分（D-46、tech-analysis〈左右位置：演算法草圖〉）。硬條件（邊緣、遮擋、同時數）在 [NotePlacement]，
 * 這裡只決定「放得下的位置裡哪個比較順手」。
 */
data class PlacementConfig(
    /** 候選 x：0.5 往兩邊每 0.05 一格，濾掉超出邊緣的（約 17 個） */
    val xStep: Double = 0.05,
    /** 和前一個點的移動速度不超過每秒 1.2 個寬度，超過的部分扣分 */
    val comfortSpeed: Double = 1.2,
    val comfortWeight: Double = 1.0,
    /** 很快的連續點（< 0.2 秒）放在另一半邊，讓兩手輪流 */
    val alternateMs: Long = 200,
    val alternateWeight: Double = 0.5,
    /** 主旋律左右跟著音高走：音域的第 10～90 百分位對到 x 0.12～0.88，離目標越遠扣越多 */
    val pitchWeight: Double = 1.0,
    val pitchMinX: Double = 0.12,
    val pitchMaxX: Double = 0.88,
    /** 連續放在同一個位置扣分（同一個音重複除外） */
    val repeatTolerance: Double = 0.03,
    val repeatWeight: Double = 0.3,
    /** 同時的點左右對稱、彼此拉開 */
    val symmetryWeight: Double = 1.0,
    val spreadWeight: Double = 0.3,
    val spreadCap: Double = 0.5,
    /** 沒有其他理由時稍微偏向中間（只當平手時的決勝，太大會把點都拉到中間） */
    val centerWeight: Double = 0.02,
    /**
     * 往寬度散開（2026-12-22）：離最近 [clusterHistory] 個點越近扣越多，每個點是寬度 [clusterSigma] 的高斯。
     * 和 [moveWeight]、[comfortSpeed] 拉鋸：前者把點推開，後兩者不讓相鄰的點跳太遠。
     */
    val clusterWeight: Double = 1.0,
    val clusterSigma: Double = 0.15,
    val clusterHistory: Int = 6,
    /** 和前一個點的左右距離每 1 個寬度扣這麼多，相鄰的點盡量近一點、手追得上 */
    val moveWeight: Double = 1.3,
    /** 和旁邊同時在畫面上的點疊到的比例越大扣越多（硬條件只擋疊超過 25%，這裡讓能不疊就不疊） */
    val overlapWeight: Double = 1.0,
    /** 畫線每個點相對線頭的 x：每個半音位移幾個寬度，各試一次 */
    val lineSlopes: List<Double> = listOf(0.03, 0.015, 0.008, 0.0, -0.008, -0.015, -0.03),
)
