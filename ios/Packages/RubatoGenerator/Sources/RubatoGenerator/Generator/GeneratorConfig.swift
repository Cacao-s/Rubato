public struct GeneratorConfig: Equatable, Sendable {
    public static let version = 3

    public var onsetAlignMs: Int64
    public var gridSnapMs: Int64
    public var onsetReferencePercentile: Double
    public var onsetMinRelativeStrength: Double
    public var melodyMinMidi: Int
    public var melodyMaxMidi: Int
    public var melodyMinNoteMs: Int64
    public var vocalBarRatio: Double
    public var melodyCoverageForVocal: Double
    public var minSectionBars: Int
    public var longNoteMinBeats: Double
    public var longNoteMinMs: Int64
    public var highNotePercentile: Double
    public var highNoteMinBeats: Double
    public var highNoteMinMs: Int64
    public var fastIntervalBeats: Double
    public var fastIntervalMs: Int64
    public var fastMinNotes: Int
    public var legatoGapMs: Int64
    public var legatoMaxStep: Int
    public var minLineNotes: Int
    public var instrumentalHoldMinBeats: Double
    public var instrumentalHoldMinMs: Int64
    public var instrumentalRunIntervalBeats: Double
    public var instrumentalRunIntervalMs: Int64
    public var instrumentalLegatoGapMs: Int64
    public var instrumentalMaxStep: Int
    public var instrumentalMinLineNotes: Int
    public var maxTapsPerSecond: Double
    public var endMarginBeats: Double
    public var pairStrongerThan: Double
    public var weightBeat: Double
    public var weightStrength: Double
    public var weightRole: Double
    public var weightPhrase: Double
    public var phraseGapBeats: Double
    public var poolRatio: Double
    public var poolMinGapBeats: Double
    public var floorWindowBeats: Double
    public var seamPadBeats: Int
    public var seamBeatToleranceMs: Int64
    public var seamExcludeBeats: Double
    public var placement: PlacementConfig

    public init(
        onsetAlignMs: Int64 = 35,
        gridSnapMs: Int64 = 30,
        onsetReferencePercentile: Double = 0.9,
        onsetMinRelativeStrength: Double = 0.15,
        melodyMinMidi: Int = 40,
        melodyMaxMidi: Int = 84,
        melodyMinNoteMs: Int64 = 60,
        vocalBarRatio: Double = 0.5,
        melodyCoverageForVocal: Double = 0.4,
        minSectionBars: Int = 2,
        longNoteMinBeats: Double = 1.0,
        longNoteMinMs: Int64 = 400,
        highNotePercentile: Double = 0.85,
        highNoteMinBeats: Double = 0.5,
        highNoteMinMs: Int64 = 250,
        fastIntervalBeats: Double = 0.25,
        fastIntervalMs: Int64 = 150,
        fastMinNotes: Int = 4,
        legatoGapMs: Int64 = 40,
        legatoMaxStep: Int = 5,
        minLineNotes: Int = 3,
        instrumentalHoldMinBeats: Double = 0.75,
        instrumentalHoldMinMs: Int64 = 300,
        instrumentalRunIntervalBeats: Double = 0.75,
        instrumentalRunIntervalMs: Int64 = 150,
        instrumentalLegatoGapMs: Int64 = 60,
        instrumentalMaxStep: Int = 5,
        instrumentalMinLineNotes: Int = 3,
        maxTapsPerSecond: Double = 8.0,
        endMarginBeats: Double = 0.5,
        pairStrongerThan: Double = 0.75,
        weightBeat: Double = 0.35,
        weightStrength: Double = 0.35,
        weightRole: Double = 0.2,
        weightPhrase: Double = 0.1,
        phraseGapBeats: Double = 1.0,
        poolRatio: Double = 1.0,
        poolMinGapBeats: Double = 0.25,
        floorWindowBeats: Double = 2.0,
        seamPadBeats: Int = 4,
        seamBeatToleranceMs: Int64 = 20,
        seamExcludeBeats: Double = 1.0,
        placement: PlacementConfig = PlacementConfig()
    ) {
        self.onsetAlignMs = onsetAlignMs
        self.gridSnapMs = gridSnapMs
        self.onsetReferencePercentile = onsetReferencePercentile
        self.onsetMinRelativeStrength = onsetMinRelativeStrength
        self.melodyMinMidi = melodyMinMidi
        self.melodyMaxMidi = melodyMaxMidi
        self.melodyMinNoteMs = melodyMinNoteMs
        self.vocalBarRatio = vocalBarRatio
        self.melodyCoverageForVocal = melodyCoverageForVocal
        self.minSectionBars = minSectionBars
        self.longNoteMinBeats = longNoteMinBeats
        self.longNoteMinMs = longNoteMinMs
        self.highNotePercentile = highNotePercentile
        self.highNoteMinBeats = highNoteMinBeats
        self.highNoteMinMs = highNoteMinMs
        self.fastIntervalBeats = fastIntervalBeats
        self.fastIntervalMs = fastIntervalMs
        self.fastMinNotes = fastMinNotes
        self.legatoGapMs = legatoGapMs
        self.legatoMaxStep = legatoMaxStep
        self.minLineNotes = minLineNotes
        self.instrumentalHoldMinBeats = instrumentalHoldMinBeats
        self.instrumentalHoldMinMs = instrumentalHoldMinMs
        self.instrumentalRunIntervalBeats = instrumentalRunIntervalBeats
        self.instrumentalRunIntervalMs = instrumentalRunIntervalMs
        self.instrumentalLegatoGapMs = instrumentalLegatoGapMs
        self.instrumentalMaxStep = instrumentalMaxStep
        self.instrumentalMinLineNotes = instrumentalMinLineNotes
        self.maxTapsPerSecond = maxTapsPerSecond
        self.endMarginBeats = endMarginBeats
        self.pairStrongerThan = pairStrongerThan
        self.weightBeat = weightBeat
        self.weightStrength = weightStrength
        self.weightRole = weightRole
        self.weightPhrase = weightPhrase
        self.phraseGapBeats = phraseGapBeats
        self.poolRatio = poolRatio
        self.poolMinGapBeats = poolMinGapBeats
        self.floorWindowBeats = floorWindowBeats
        self.seamPadBeats = seamPadBeats
        self.seamBeatToleranceMs = seamBeatToleranceMs
        self.seamExcludeBeats = seamExcludeBeats
        self.placement = placement
    }
}

public struct PlacementConfig: Equatable, Sendable {
    public var xStep: Double
    public var comfortSpeed: Double
    public var comfortWeight: Double
    public var alternateMs: Int64
    public var alternateWeight: Double
    public var pitchWeight: Double
    public var pitchMinX: Double
    public var pitchMaxX: Double
    public var repeatTolerance: Double
    public var repeatWeight: Double
    public var symmetryWeight: Double
    public var spreadWeight: Double
    public var spreadCap: Double
    public var centerWeight: Double
    public var clusterWeight: Double
    public var clusterSigma: Double
    public var clusterHistory: Int
    public var moveWeight: Double
    public var overlapWeight: Double
    public var lineSlopes: [Double]

    public init(
        xStep: Double = 0.05,
        comfortSpeed: Double = 1.2,
        comfortWeight: Double = 1.0,
        alternateMs: Int64 = 200,
        alternateWeight: Double = 0.5,
        pitchWeight: Double = 1.0,
        pitchMinX: Double = 0.12,
        pitchMaxX: Double = 0.88,
        repeatTolerance: Double = 0.03,
        repeatWeight: Double = 0.3,
        symmetryWeight: Double = 1.0,
        spreadWeight: Double = 0.3,
        spreadCap: Double = 0.5,
        centerWeight: Double = 0.02,
        clusterWeight: Double = 1.0,
        clusterSigma: Double = 0.15,
        clusterHistory: Int = 6,
        moveWeight: Double = 1.3,
        overlapWeight: Double = 1.0,
        lineSlopes: [Double] = [0.03, 0.015, 0.008, 0.0, -0.008, -0.015, -0.03]
    ) {
        self.xStep = xStep
        self.comfortSpeed = comfortSpeed
        self.comfortWeight = comfortWeight
        self.alternateMs = alternateMs
        self.alternateWeight = alternateWeight
        self.pitchWeight = pitchWeight
        self.pitchMinX = pitchMinX
        self.pitchMaxX = pitchMaxX
        self.repeatTolerance = repeatTolerance
        self.repeatWeight = repeatWeight
        self.symmetryWeight = symmetryWeight
        self.spreadWeight = spreadWeight
        self.spreadCap = spreadCap
        self.centerWeight = centerWeight
        self.clusterWeight = clusterWeight
        self.clusterSigma = clusterSigma
        self.clusterHistory = clusterHistory
        self.moveWeight = moveWeight
        self.overlapWeight = overlapWeight
        self.lineSlopes = lineSlopes
    }
}
