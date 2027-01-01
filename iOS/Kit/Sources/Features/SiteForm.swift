import SwiftUI

/// A form of the site: its own fields, words and choices. `more`: under it, what is not saved with it.
struct SiteForm<More: View>: View {
    let title: String
    let load: @MainActor () async throws -> [Field]
    let save: @MainActor ([String: String]) async throws -> Void
    /// What the site has, as read and as saved.
    var known: ([String: String]) -> Void = { _ in }
    @ViewBuilder let more: More
    @Environment(Notices.self) private var notices
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var fields: [Field]?
    @State private var values: [String: String] = [:]
    @State private var kept: [String: String] = [:]
    /// Secrets typed again, by field.
    @State private var again: [String: String] = [:]
    @State private var error: String?
    @State private var tries = 0
    @State private var busy = false
    @State private var discarding = false

    private var changed: Bool { fields != nil && values != kept }

    var body: some View {
        ZStack {
            if let fields { form(fields.filter(\.editable)) } else if let error { Failed(message: error) { tries += 1 } } else { Waiting() }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .readable().page()
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(changed)
        .toolbar {
            if changed { ToolbarItem(placement: .cancellationAction) { Button("Back", systemImage: "chevron.left") { discarding = true } } }
            ToolbarItem(placement: .confirmationAction) { if busy { ProgressView() } else { Button(action: submit) { Text("Save").opacity(changed ? 1 : 0.4) }.disabled(!changed) } }
        }
        .alert("Discard changes?", isPresented: $discarding) {
            Button("Discard", role: .destructive) { dismiss() }
            Button("Cancel", role: .cancel) {}
        }
        .task(id: tries) {
            // Shown again after a look elsewhere: what was typed stays.
            if fields != nil { return }
            error = nil
            await attempt({ error = $0 }) {
                let all = try await load()
                values = Dictionary(all.map { ($0.name, $0.value) }) { a, _ in a }
                kept = values
                fields = all
                known(values)
            }
        }
    }

    private func form(_ fields: [Field]) -> some View {
        let (texts, choices) = (fields.filter(\.options.isEmpty), fields.filter { !$0.options.isEmpty })
        // One group needs no name.
        let named = !texts.isEmpty && !choices.isEmpty
        return Form {
            Group {
                if !texts.isEmpty {
                    Section(named ? "Details" : "") {
                        ForEach(texts) { f in
                            input(f.words, f, value(f.name))
                            if f.secret, values[f.name]?.isEmpty == false { input("Repeat new password", f, Binding { again[f.name] ?? "" } set: { again[f.name] = $0 }) }
                        }
                    }
                }
                if !choices.isEmpty {
                    Section(named ? "Options" : "") {
                        ForEach(choices) { f in Picker(f.words, selection: value(f.name)) { ForEach(f.options) { Text($0.label).tag($0.id) } } }
                    }
                }
                more
            }
            .listRowBackground(p.row)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private func value(_ name: String) -> Binding<String> { Binding { values[name] ?? "" } set: { values[name] = $0 } }

    @ViewBuilder private func input(_ label: String, _ f: Field, _ value: Binding<String>) -> some View {
        if f.multiline {
            VStack(alignment: .leading, spacing: Space.xs) {
                Text(label).font(.footnote).foregroundStyle(p.textSecondary)
                TextField("Not set", text: value, axis: .vertical).lineLimit(3...12).accessibilityLabel(label)
            }
        } else {
            LabeledContent(label) {
                Group { if f.secret { SecureField("Unchanged", text: value).textContentType(.newPassword) } else { TextField("Not set", text: value) } }.multilineTextAlignment(.trailing).accessibilityLabel(label)
            }
        }
    }

    private func submit() {
        guard let fields else { return }
        let secrets = fields.filter(\.secret).map(\.name)
        if secrets.contains(where: { values[$0] != kept[$0] && values[$0] != again[$0] ?? "" }) { return notices.fail("Passwords differ") }
        busy = true
        Task {
            await attempt(notices.fail) {
                try await save(values)
                for name in secrets { values[name] = "" }
                (kept, again) = (values, [:])
                known(values)
                notices.say("Saved")
            }
            busy = false
        }
    }
}

private extension Field {
    /// The site's label without its colon and its notes.
    var words: String { label.replacing(/\s*\((optional|recommended)\)/.ignoresCase(), with: "").trimmingCharacters(in: CharacterSet(charactersIn: ": ")) }
}
