import AVFoundation
import PhotosUI
import SwiftUI

/// The message box, what its plus offers, and the voice recorder in its place.
struct Composer: View {
    let model: ThreadModel
    let partner: String
    @Binding var replyTo: Message?
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var text = ""
    @State private var once = false
    @State private var smileys = false
    @State private var sheet: Sheet?
    @State private var picking = false
    @State private var picked: PhotosPickerItem?
    @State private var recorder: Recorder?
    @State private var asking = false
    @State private var locating = false
    @State private var place: Place?
    @State private var sent = 0
    @FocusState private var typing: Bool

    private enum Sheet: String, Identifiable {
        case album, replies
        var id: Self { self }
    }

    var body: some View {
        VStack(spacing: Space.sm) {
            if let q = replyTo {
                HStack {
                    Quote(author: q.senderUid == app.uid ? "You" : partner, text: q.text.nonEmpty ?? q.kind, lines: 1).frame(maxWidth: .infinity, alignment: .leading)
                    Button("Cancel reply", systemImage: "xmark") { replyTo = nil }.labelStyle(.iconOnly).tint(p.textSecondary)
                }
                .transition(.fromBox)
            }
            if locating { Label("Locating…", systemImage: "location").font(.footnote).foregroundStyle(p.textSecondary).frame(maxWidth: .infinity, alignment: .leading) }
            if smileys { smileyRow.transition(.fromBox) }
            if let recorder { RecorderBar(recorder: recorder, cancel: { stop(send: false) }, send: { stop(send: true) }) } else { field }
        }
        .padding(.horizontal, Space.lg).padding(.vertical, Space.md)
        .animation(.message, value: replyTo)
        .animation(.message, value: smileys)
        .animation(.motion, value: locating)
        .sensoryFeedback(.impact(weight: .light), trigger: sent)
        .onAppear { text = app.chats.drafts[model.uid] ?? "" }
        .onChange(of: text) { app.chats.drafts[model.uid] = text.nonEmpty }
        .onChange(of: replyTo) { if replyTo != nil { typing = true } }
        .onDisappear { stop(send: false) }
        .photosPicker(isPresented: $picking, selection: $picked, matching: .any(of: [.images, .videos]), preferredItemEncoding: .compatible)
        .onChange(of: picked) {
            guard let item = picked else { return }
            picked = nil
            let once = once
            Task { await attempt(model.fail) { model.send(try must(await item.loadTransferable(type: Upload.self), "File"), once: once) } }
        }
        .sheet(item: $sheet) { which in
            switch which {
            case .album: AlbumSheet { model.send(album: $0, once: once) }
            case .replies: ReplySheet { id in Task { await attempt(model.fail) { text += try await app.site.chat.usePredefined(id, model.userUid) } } }
            }
        }
        .alert("Ask for a webcam chat?", isPresented: $asking) {
            Button("Ask") { model.outbox.send(webcamRequest, replyTo: nil) }
            Button("Cancel", role: .cancel) {}
        } message: { Text("Sent as a message. The site has no webcam of its own any more, so agree on an app together.") }
        .alert("Send your location?", item: $place) { at in
            Button("Send") { model.send(at) }
            Button("Cancel", role: .cancel) {}
        }
    }

    private var field: some View {
        HStack(alignment: .bottom, spacing: Space.md) {
            if model.busy {
                ZStack { if let done = model.progress { ProgressView(value: done).progressViewStyle(.circular) } else { ProgressView() } }.frame(width: 40, height: 40)
            } else { plus }
            TextField("Message", text: $text, axis: .vertical)
                .lineLimit(1...6)
                .focused($typing)
                .padding(.horizontal, Space.xl).padding(.vertical, 10)
                // Glass that answers touches takes taps from the text, and the rim around the text is none of its own: a tap anywhere here writes.
                .glass(interactive: false, in: .rect(cornerRadius: 20))
                .contentShape(.rect(cornerRadius: 20))
                .onTapGesture { typing = true }
                // Writing goes on at the chat's end, but an answer keeps what it is to in view.
                .onChange(of: typing) { if typing, replyTo == nil { model.toEnd += 1 } }
                .onChange(of: text) { if typing, !text.isEmpty { model.typed() } }
                // Return on a real keyboard sends, with Shift it breaks the line; the one on screen has no such key press.
                .onKeyPress(.return, phases: .down) { press in
                    if press.modifiers.contains(.shift) { return .ignored }
                    send()
                    return .handled
                }
            let ready = !text.trimmed.isEmpty
            Button("Send", systemImage: "arrow.up", action: send)
                .labelStyle(.iconOnly).font(.headline).symbolEffect(.bounce.up, value: sent)
                .foregroundStyle(ready ? p.onAccent : p.textSecondary)
                .frame(width: 40, height: 40)
                .glass(ready ? p.accent : nil, interactive: ready)
                .buttonStyle(.press)
                .disabled(!ready)
                // A quiet disc with nothing to send; with text it lights up and grows to full size.
                .scaleEffect(ready ? 1 : 0.88)
                .animation(.pop, value: ready)
        }
    }

    private var plus: some View {
        Menu {
            Button("Gallery", systemImage: "photo.on.rectangle") { picking = true }
            Button("Private album", systemImage: "lock") { sheet = .album }
            Button("Voice", systemImage: "mic", action: record)
            Button("Location", systemImage: "location", action: locate)
            Button("Webcam", systemImage: "video") { asking = true }
            Button("Quick replies", systemImage: "text.bubble") { sheet = .replies }
            Button("Smileys", systemImage: "face.smiling") { smileys.toggle() }
            Divider()
            Toggle("View once", systemImage: "timer", isOn: $once)
        } label: {
            Image(systemName: once ? "timer" : "plus").font(.headline).foregroundStyle(once ? p.accentInk : p.text).frame(width: 40, height: 40).glass()
        }
        .accessibilityLabel(once ? "Attach, view once" : "Attach")
    }

    /// One tap sends one and closes them.
    private var smileyRow: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 56))], spacing: Space.md) {
            ForEach(Smileys.ids, id: \.self) { id in
                Button {
                    model.outbox.send(Smileys.code(id), replyTo: replyTo)
                    (replyTo, smileys) = (nil, false)
                    sent += 1
                } label: {
                    ZStack { if let image = app.smileys.image(id, height: 40) { image } else { Text("🙂").font(.largeTitle) } }.frame(maxWidth: .infinity, minHeight: 48).contentShape(.rect)
                }
                .buttonStyle(.press)
                .accessibilityLabel("Send smiley \(id)")
            }
        }
        .padding(Space.md)
        .glass(interactive: false, in: .rect(cornerRadius: Radius.lg))
        .task { await app.smileys.load(app.pictures) }
    }

    private func send() {
        let words = text.trimmed
        if words.isEmpty { return }
        model.outbox.send(words, replyTo: replyTo)
        text = ""
        replyTo = nil
        sent += 1
    }

    /// Always a fresh fix, as for the own position: a held one may be minutes and streets away.
    private func locate() {
        locating = true
        Task {
            place = await app.locator.here()
            locating = false
            if place == nil { model.fail("No location yet") }
        }
    }

    private func record() {
        Task {
            guard await AVAudioApplication.requestRecordPermission() else { return model.fail("Microphone access needed") }
            do { recorder = try Recorder() } catch { model.fail("No microphone") }
        }
    }

    private func stop(send: Bool) {
        guard let recorder else { return }
        self.recorder = nil
        Task {
            guard let file = await recorder.stop(keep: send) else { return send ? model.fail("No microphone") : () }
            model.outbox.send(audio: file)
        }
    }
}

private struct AlbumSheet: View {
    let send: ([String]) -> Void
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var items: [AlbumItem]?
    @State private var chosen: [String] = []

    var body: some View {
        TileSheet(title: "Private album", items: items, id: \.uid, empty: "No private media") { item in
            let on = chosen.contains(item.uid)
            Button { if on { chosen.removeAll { $0 == item.uid } } else { chosen.append(item.uid) } } label: {
                Picture(url: item.thumb)
                    .overlay { if item.video { PlayMark() } }
                    .overlay { if on { RoundedRectangle(cornerRadius: Radius.md).strokeBorder(p.accentInk, lineWidth: 3) } }
                    .overlay(alignment: .topTrailing) { if on { Image(systemName: "checkmark.circle.fill").foregroundStyle(p.onAccent, p.accent).padding(Space.sm) } }
            }
            .buttonStyle(.plain)
            .accessibilityLabel(item.video ? "Video" : "Photo")
            .accessibilityAddTraits(on ? .isSelected : [])
        } action: {
            Button(chosen.isEmpty ? "Send" : "Send \(chosen.count)") {
                dismiss()
                send(chosen)
            }
            .disabled(chosen.isEmpty)
        }
        .task {
            await attempt({
                notices.fail($0)
                dismiss()
            }) { items = try await app.site.albums.albums().items.filter(\.isPrivate) }
        }
    }
}

private struct ReplySheet: View {
    let pick: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var all: [Choice]?
    @State private var error: String?
    @State private var tries = 0

    var body: some View {
        NavigationStack {
            List(all ?? []) { reply in
                Button(reply.label) {
                    dismiss()
                    pick(reply.id)
                }
                .foregroundStyle(p.text).lineLimit(3).listRowBackground(p.surface1)
            }
            .overlay {
                if let error { Failed(message: error) { tries += 1 } } else if let all { if all.isEmpty { ContentUnavailableView("No quick replies", systemImage: "text.bubble") } } else { Waiting() }
            }
            .page()
            .navigationTitle("Quick replies")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } } }
            .task(id: tries) {
                error = nil
                await attempt({ error = $0 }) { all = try await app.site.chat.predefined() }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
