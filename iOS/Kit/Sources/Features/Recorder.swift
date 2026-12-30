import AVFoundation
import Lame
import SwiftUI

private let rate = 44_100
private let longest = 300.0

/// A voice message: recorded as it comes, made into the MP3 the site takes once it is whole.
@MainActor
final class Recorder {
    private let recorder: AVAudioRecorder
    private let raw = URL.temporaryDirectory.appending(path: "\(UUID()).wav")

    init() throws {
        try AVAudioSession.sharedInstance().setCategory(.record)
        try AVAudioSession.sharedInstance().setActive(true)
        recorder = try AVAudioRecorder(url: raw, settings: [
            AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: Double(rate), AVNumberOfChannelsKey: 1, AVLinearPCMBitDepthKey: 16, AVLinearPCMIsFloatKey: false, AVLinearPCMIsBigEndianKey: false,
        ])
        // Up to the site's 5 minutes.
        guard recorder.record(forDuration: longest) else {
            Sound.rest()
            throw SiteError.refused("No microphone")
        }
    }

    private var last = 0.0

    /// Stands still once the longest is reached, or a call ends it.
    var seconds: Double {
        if recorder.isRecording { last = recorder.currentTime }
        return last
    }

    /// The MP3, or nil when it is not wanted or came to nothing.
    func stop(keep: Bool) async -> URL? {
        recorder.stop()
        Sound.rest()
        let raw = raw
        defer { try? FileManager.default.removeItem(at: raw) }
        return keep ? await Task.detached(priority: .userInitiated) { try? encode(raw) }.value : nil
    }
}

/// 64 kbit/s mono, a second at a time.
private nonisolated func encode(_ raw: URL) throws -> URL {
    let input = try AVAudioFile(forReading: raw, commonFormat: .pcmFormatInt16, interleaved: false)
    let lame = try must(lame_init(), "Recording")
    defer { lame_close(lame) }
    lame_set_num_channels(lame, 1)
    lame_set_mode(lame, MONO)
    // The same rate in and out: nothing is resampled.
    lame_set_in_samplerate(lame, Int32(rate))
    lame_set_out_samplerate(lame, Int32(rate))
    lame_set_VBR(lame, vbr_off)
    lame_set_brate(lame, 64)
    // Its fast mode: a voice gains nothing audible from the slower search.
    lame_set_quality(lame, 7)
    lame_set_write_id3tag_automatic(lame, 0)
    // No Xing frame: it would stay a silent first frame.
    lame_set_bWriteVbrTag(lame, 0)
    guard lame_init_params(lame) >= 0, let block = AVAudioPCMBuffer(pcmFormat: input.processingFormat, frameCapacity: AVAudioFrameCount(rate)) else { throw SiteError.refused("Recording failed") }
    // LAME's documented worst case for one call.
    var out = [UInt8](repeating: 0, count: rate * 5 / 4 + 7200)
    var mp3 = Data()
    while input.framePosition < input.length {
        try input.read(into: block)
        let pcm = block.int16ChannelData![0]
        let n = lame_encode_buffer(lame, pcm, pcm, Int32(block.frameLength), &out, Int32(out.count))
        guard n >= 0 else { throw SiteError.refused("Recording failed") }
        mp3 += out[..<Int(n)]
    }
    let n = lame_encode_flush(lame, &out, Int32(out.count))
    guard n >= 0 else { throw SiteError.refused("Recording failed") }
    mp3 += out[..<Int(n)]
    let file = URL.temporaryDirectory.appending(path: "\(UUID()).mp3")
    try mp3.write(to: file)
    return file
}

/// In the message box's place while it records; leaving the app or the chat ends it.
struct RecorderBar: View {
    let recorder: Recorder
    let cancel: () -> Void
    let send: () -> Void
    @Environment(\.palette) private var p
    @Environment(\.scenePhase) private var phase

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
            HStack(spacing: Space.xl) {
                Button("Cancel", systemImage: "xmark", action: cancel).labelStyle(.iconOnly).frame(width: 40, height: 40).glassEffect(.regular.interactive()).buttonStyle(.plain)
                Label(playTime(recorder.seconds), systemImage: "mic.fill").monospacedDigit().foregroundStyle(p.error).symbolEffect(.pulse).frame(maxWidth: .infinity)
                Button("Send", systemImage: "arrow.up", action: send)
                    .labelStyle(.iconOnly).font(.headline).foregroundStyle(p.onAccent)
                    .frame(width: 40, height: 40).glassEffect(.regular.tint(p.accent).interactive()).buttonStyle(.plain)
                    .disabled(recorder.seconds < 1)
            }
        }
        .accessibilityElement(children: .contain)
        .onChange(of: phase) { if phase == .background { cancel() } }
    }
}
