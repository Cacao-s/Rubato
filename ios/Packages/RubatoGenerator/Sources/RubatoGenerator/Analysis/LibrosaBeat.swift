/*
 * Ported from librosa 1.1.0 (https://github.com/librosa/librosa):
 *   - librosa/feature/rhythm.py: tempogram(), tempo()
 *   - librosa/core/audio.py: autocorrelate()
 *   - librosa/core/convert.py: tempo_frequencies()
 *   - librosa/beat.py: __beat_tracker(), __normalize_onsets(), __beat_local_score(), __beat_track_dp(),
 *     __trim_beats(), __last_beat(), __dp_backtrack()
 *   - librosa/util/utils.py: localmax()
 *
 * ISC License
 *
 * Copyright (c) 2013--2026, librosa development team.
 *
 * Permission to use, copy, modify, and/or distribute this software for any
 * purpose with or without fee is hereby granted, provided that the above
 * copyright notice and this permission notice appear in all copies.
 *
 * THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
 * WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
 * ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 * WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
 * ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
 * OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */
import Foundation

struct Tempogram {
    let winLength: Int
    let stride: Int
    let columns: [[Double]]
    let energy: [Double]
}

enum LibrosaBeat {
    private static let tinyFloat = 1.1754943508222875E-38

    static func tempogram(_ envelope: [Float], winLength: Int, stride: Int) -> Tempogram {
        precondition(winLength >= 1 && stride >= 1)
        let n = envelope.count
        let pad = winLength / 2
        var padded = [Double](repeating: 0, count: n + 2 * pad)
        let first = Double(envelope.first ?? 0)
        let last = Double(envelope.last ?? 0)
        for i in 0..<pad {
            padded[i] = first * Double(i) / Double(pad)
            padded[pad + n + i] = last * Double(pad - 1 - i) / Double(pad)
        }
        for i in 0..<n { padded[pad + i] = Double(envelope[i]) }

        let window = (0..<winLength).map { 0.5 - 0.5 * cos(2.0 * Double.pi * Double($0) / Double(winLength)) }
        var nfft = 1
        while nfft < 2 * winLength - 1 { nfft *= 2 }
        let fft = Radix2RealFft(max(2, nfft))
        var frame = [Float](repeating: 0, count: fft.size)
        var re = [Float](repeating: 0, count: fft.size / 2 + 1)
        var im = [Float](repeating: 0, count: fft.size / 2 + 1)
        var ac = [Float](repeating: 0, count: fft.size)

        let count = (n + stride - 1) / stride
        var columns: [[Double]] = []
        columns.reserveCapacity(count)
        var energy = [Double](repeating: 0, count: count)
        for c in 0..<count {
            let t = c * stride
            for i in 0..<winLength { frame[i] = Float(padded[t + i] * window[i]) }
            fft.forward(frame, re: &re, im: &im)
            for k in re.indices {
                re[k] = re[k] * re[k] + im[k] * im[k]
                im[k] = 0
            }
            fft.inverse(re: re, im: im, output: &ac)
            var peak = 0.0
            for l in 0..<winLength { peak = max(peak, abs(Double(ac[l]))) }
            energy[c] = Double(ac[0])
            let scale = peak < tinyFloat ? 1.0 : 1.0 / peak
            columns.append((0..<winLength).map { Double(ac[$0]) * scale })
        }
        return Tempogram(winLength: winLength, stride: stride, columns: columns, energy: energy)
    }

    static func tempoFrequencies(_ nBins: Int, frameRate: Double) -> [Double] {
        (0..<nBins).map { $0 == 0 ? .infinity : 60.0 * frameRate / Double($0) }
    }

    static func logPrior(_ bpms: [Double], startBpm: Double, stdBpm: Double, maxTempo: Double) -> [Double] {
        var prior = bpms.map { bpm -> Double in
            let z = (log2(bpm) - log2(startBpm)) / stdBpm
            return -0.5 * z * z
        }
        for i in 0..<(bpms.firstIndex { $0 < maxTempo } ?? 0) { prior[i] = -.infinity }
        return prior
    }

    static func bestTempo(_ column: [Double], bpms: [Double], logPrior: [Double]) -> Double {
        var best = -Double.infinity
        var bestIdx = 0
        for l in column.indices {
            let score = log1p(1e6 * column[l]) + logPrior[l]
            if score > best {
                best = score
                bestIdx = l
            }
        }
        return bpms[bestIdx]
    }

    static func beatTrack(
        _ envelope: [Float], frameRate: Double, bpm: [Double], tightness: Double, trim: Bool
    ) -> [Int] {
        precondition(!bpm.isEmpty && bpm.allSatisfy { $0 > 0 }, "bpm must be strictly positive")
        precondition(tightness > 0, "tightness must be strictly positive")
        precondition(
            bpm.count == 1 || bpm.count == envelope.count, "bpm size \(bpm.count) != envelope size \(envelope.count)")
        if envelope.isEmpty { return [] }

        let framesPerBeat = bpm.map { (frameRate * 60.0 / $0).rounded(.toNearestOrEven) }
        let localScore = beatLocalScore(normalizeOnsets(envelope), framesPerBeat)
        let (backlink, cumScore) = beatTrackDp(localScore, framesPerBeat, tightness)

        var beats = [Bool](repeating: false, count: localScore.count)
        var n = lastBeat(cumScore)
        while n >= 0 {
            beats[n] = true
            n = backlink[n]
        }
        trimBeats(localScore, &beats, trim: trim)
        return beats.indices.filter { beats[$0] }
    }

    private static func normalizeOnsets(_ onsets: [Float]) -> [Double] {
        let n = onsets.count
        var mean = 0.0
        for v in onsets { mean += Double(v) }
        mean /= Double(n)
        var ss = 0.0
        for v in onsets { ss += (Double(v) - mean) * (Double(v) - mean) }
        let std = n > 1 ? (ss / Double(n - 1)).squareRoot() : 0.0
        let norm = std + tinyFloat
        return onsets.map { Double($0) / norm }
    }

    private static func beatLocalScore(_ onsets: [Double], _ framesPerBeat: [Double]) -> [Double] {
        let n = onsets.count
        var out = [Double](repeating: 0, count: n)
        if framesPerBeat.count == 1 {
            let fpb = framesPerBeat[0]
            let half = fpb.toInt()
            let window = gaussianWindow(fpb)
            for i in 0..<n {
                var acc = 0.0
                for j in window.indices {
                    let idx = i + half - j
                    if idx >= 0 && idx < n { acc += window[j] * onsets[idx] }
                }
                out[i] = acc
            }
        } else {
            var cache: [Double: [Double]] = [:]
            for i in 0..<n {
                let fpb = framesPerBeat[i]
                let window: [Double]
                if let cached = cache[fpb] {
                    window = cached
                } else {
                    window = gaussianWindow(fpb)
                    cache[fpb] = window
                }
                let k2 = window.count / 2
                var acc = 0.0
                var k = max(0, i + k2 - n + 1)
                let end = min(i + k2, window.count)
                while k < end {
                    acc += window[k] * onsets[i + k2 - k]
                    k += 1
                }
                out[i] = acc
            }
        }
        return out
    }

    private static func gaussianWindow(_ fpb: Double) -> [Double] {
        let half = fpb.toInt()
        return (0..<2 * half + 1).map {
            let x = Double($0 - half) * 32.0 / fpb
            return exp(-0.5 * x * x)
        }
    }

    private static func beatTrackDp(
        _ localScore: [Double], _ framesPerBeat: [Double], _ tightness: Double
    ) -> (backlink: [Int], cumScore: [Double]) {
        var backlink = [Int](repeating: 0, count: localScore.count)
        var cumScore = [Double](repeating: 0, count: localScore.count)
        var maxScore = -Double.infinity
        for v in localScore { maxScore = max(maxScore, v) }
        let scoreThresh = 0.01 * maxScore
        var firstBeat = true
        backlink[0] = -1
        cumScore[0] = localScore[0]
        let timeVarying = framesPerBeat.count > 1

        for i in localScore.indices {
            let fpb = timeVarying ? framesPerBeat[i] : framesPerBeat[0]
            let logFpb = log(fpb)
            var bestScore = -Double.infinity
            var beatLocation = -1
            var loc = i - (fpb / 2.0).rounded(.toNearestOrEven).toInt()
            let stop = (Double(i) - 2.0 * fpb - 1.0).toInt()
            while loc > stop {
                if loc < 0 { break }
                let d = log(Double(i - loc)) - logFpb
                let score = cumScore[loc] - tightness * d * d
                if score > bestScore {
                    bestScore = score
                    beatLocation = loc
                }
                loc -= 1
            }
            cumScore[i] = beatLocation >= 0 ? localScore[i] + bestScore : localScore[i]
            if firstBeat && localScore[i] < scoreThresh {
                backlink[i] = -1
            } else {
                backlink[i] = beatLocation
                firstBeat = false
            }
        }
        return (backlink, cumScore)
    }

    private static func lastBeat(_ cumScore: [Double]) -> Int {
        let n = cumScore.count
        let isMax = localMax(cumScore)
        let peaks = cumScore.indices.filter { isMax[$0] }.map { cumScore[$0] }.sorted()
        let half = peaks.count / 2
        let median: Double
        if peaks.isEmpty {
            median = 0
        } else if peaks.count % 2 == 1 {
            median = peaks[half]
        } else {
            median = 0.5 * (peaks[half - 1] + peaks[half])
        }
        let threshold = 0.5 * median
        return cumScore.indices.last { isMax[$0] && cumScore[$0] >= threshold } ?? n - 1
    }

    private static func localMax(_ x: [Double]) -> [Bool] {
        let n = x.count
        var out = [Bool](repeating: false, count: n)
        if n < 2 { return out }
        for i in 1..<n - 1 { out[i] = x[i] > x[i - 1] && x[i] >= x[i + 1] }
        out[n - 1] = x[n - 1] > x[n - 2]
        return out
    }

    private static func trimBeats(_ localScore: [Double], _ beats: inout [Bool], trim: Bool) {
        var threshold = 0.0
        if trim {
            let beatScores = localScore.indices.filter { beats[$0] }.map { localScore[$0] }
            let smooth = convolveSame(beatScores, [0.0, 0.5, 1.0, 0.5, 0.0])
            var ss = 0.0
            for v in smooth { ss += v * v }
            threshold = 0.5 * (ss / Double(smooth.count)).squareRoot()
        }
        let n = localScore.count
        var i = 0
        while i < n && localScore[i] <= threshold {
            beats[i] = false
            i += 1
        }
        i = n - 1
        while i >= 0 && localScore[i] <= threshold {
            beats[i] = false
            i -= 1
        }
    }

    private static func convolveSame(_ a: [Double], _ v: [Double]) -> [Double] {
        let long = a.count >= v.count ? a : v
        let short = a.count >= v.count ? v : a
        if short.isEmpty { return [] }
        var full = [Double](repeating: 0, count: long.count + short.count - 1)
        for i in long.indices { for j in short.indices { full[i + j] += long[i] * short[j] } }
        let offset = (short.count - 1) - short.count / 2
        return long.indices.map { full[offset + $0] }
    }
}
