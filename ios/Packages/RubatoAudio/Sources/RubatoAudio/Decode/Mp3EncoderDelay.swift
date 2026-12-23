import AudioToolbox
import Foundation

enum Mp3EncoderDelay {
    static func untrimmedFrames(in url: URL) -> Int64 {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return 0 }
        defer { try? handle.close() }
        guard let tagged = declaredFrames(handle), tagged > 0 else { return 0 }
        return max(tagged - trimmedFrames(url), 0)
    }

    static func declaredFrames(_ handle: FileHandle) -> Int64? {
        guard let head = try? handle.read(upToCount: 10), head.count == 10 else { return nil }
        var offset: UInt64 = 0
        let h = [UInt8](head)
        if h[0...2].elementsEqual("ID3".utf8) {
            offset = 10 + h[6...9].reduce(0) { $0 << 7 | UInt64($1 & 0x7F) }
        }
        guard (try? handle.seek(toOffset: offset)) != nil,
            let data = try? handle.read(upToCount: 256), data.count == 256
        else { return nil }
        let f = [UInt8](data)
        guard f[0] == 0xFF, f[1] & 0xE0 == 0xE0, (f[1] >> 1) & 3 == 1 else { return nil }
        let mpeg1 = (f[1] >> 3) & 3 == 3
        let mono = f[3] >> 6 == 3
        let tag = 4 + (mpeg1 ? (mono ? 17 : 32) : (mono ? 9 : 17))
        let name = f[tag..<(tag + 4)]
        guard name.elementsEqual("Xing".utf8) || name.elementsEqual("Info".utf8) else { return nil }
        let delay = tag + 141
        return Int64(f[delay]) << 4 | Int64(f[delay + 1]) >> 4
    }

    private static func trimmedFrames(_ url: URL) -> Int64 {
        var file: AudioFileID?
        guard AudioFileOpenURL(url as CFURL, .readPermission, kAudioFileMP3Type, &file) == noErr, let file else { return 0 }
        defer { AudioFileClose(file) }
        var info = AudioFilePacketTableInfo()
        var size = UInt32(MemoryLayout<AudioFilePacketTableInfo>.size)
        guard AudioFileGetProperty(file, kAudioFilePropertyPacketTableInfo, &size, &info) == noErr else { return 0 }
        return Int64(info.mPrimingFrames)
    }
}
