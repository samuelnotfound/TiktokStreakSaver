import SwiftUI
import WebKit

struct RunDetails: View {
    let run: StreakRunResult
    var body: some View {
        List {
            Section {
                Text(run.displaySummary).font(.headline)
                Text(run.runTime, format: .dateTime.month().day().hour().minute())
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            if let notes = run.notes, !notes.isEmpty {
                Section("Activity") {
                    ForEach(notes.indices, id: \.self) { index in Text(notes[index]) }
                }
            }
            if !run.friendResults.isEmpty {
                Section("Messages") {
                    ForEach(run.friendResults, id: \.friendId) { result in
                        Label {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(result.username).font(.headline)
                                Text(result.detail).font(.callout).foregroundStyle(.secondary)
                                Text(result.timestamp, style: .time).font(.caption).foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: result.success ? "checkmark.circle.fill" : "exclamationmark.circle")
                                .foregroundStyle(result.success ? Color.green : Color.orange)
                        }
                    }
                }
            }
        }
    }
}

struct HistoryView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var confirm = false

    var body: some View {
        List {
            ForEach(store.history, id: \.runTime) { run in
                NavigationLink {
                    RunDetails(run: run).navigationTitle("Run details")
                } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(run.runTime, format: .dateTime.month().day().hour().minute()).font(.headline)
                        Text(run.displaySummary)
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .overlay {
            if store.history.isEmpty {
                ContentUnavailableView("No runs yet", systemImage: "clock.arrow.circlepath",
                    description: Text("Message results will appear here."))
            }
        }
        .navigationTitle("History")
        .toolbar {
            if !store.history.isEmpty {
                Button("Clear", role: .destructive) { confirm = true }.disabled(store.running)
            }
        }
        .confirmationDialog("Clear run history on this device?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Clear history", role: .destructive) {
                guard SharedSettings.shared.clearHistory() else {
                    store.notice = "Couldn’t clear run history on this device."
                    return
                }
                store.history = []
                store.refresh()
            }
        }
    }
}

struct OptionsView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var text = ""
    @State private var random = false
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        Form {
            Section {
                TextField("Streak message", text: $text, axis: .vertical)
                    .lineLimit(3...8).disabled(random)
                    .listRowSeparator(.hidden)
                Toggle(isOn: $random) { Label("Randomize messages", systemImage: "shuffle") }
                    .listRowSeparator(.hidden)
            } header: { Text("Message") } footer: {
                Text("When enabled, each chat gets a message from the built-in list.")
            }
        }
        .navigationTitle("Message")
        .onAppear { text = store.message; random = store.randomize }
        .toolbar {
            Button("Save") {
                store.message = text.isEmpty ? SharedConstants.defaultMessage : text
                store.randomize = random
                store.saveOptions()
                dismiss()
            }.disabled(store.running || (!random && text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty))
        }
    }
}

private extension View {
    func settingsRow() -> some View {
        listRowInsets(EdgeInsets(top: 9, leading: 16, bottom: 9, trailing: 16))
            .listRowSeparator(.hidden)
    }
}

struct SettingsView: View {
    @EnvironmentObject private var store: StreakStore
    @Binding var login: Bool
    @State private var logout = false
    @State private var confirmEvening = false
    var body: some View {
        Form {
            Section("TikTok account") {
                HStack(spacing: 12) {
                    AccountPhoto(size: 48)
                    VStack(alignment: .leading, spacing: 3) {
                        if store.signedIn {
                            Text(store.displayName.isEmpty ? (store.accountName.isEmpty ? "Signed in" : store.accountName) : store.displayName).font(.headline)
                            if !store.displayName.isEmpty && !store.accountName.isEmpty {
                                Text(store.accountName).font(.subheadline).foregroundStyle(.secondary).textSelection(.enabled)
                            }
                        } else { Text("Sign in required") }
                    }
                    Spacer()
                    if store.importing && store.loadingLabel == nil && !store.pulling { ProgressView() }
                }.settingsRow()
                if store.signedIn {
                    Button {
                        Task {
                            await store.importStreaks(force: true)
                            if store.accountName.isEmpty && store.signedIn { login = true }
                        }
                    } label: { Label("Refresh profile", systemImage: "arrow.clockwise") }
                    .disabled(store.importing).settingsRow()
                    Button { logout = true } label: {
                        Label("Sign out", systemImage: "rectangle.portrait.and.arrow.right")
                            .foregroundStyle(Color.streak)
                    }.tint(.streak).settingsRow()
                } else {
                    Button { login = true } label: { Label("Sign in to TikTok", systemImage: "person.crop.circle") }
                        .settingsRow()
                }
            }.disabled(store.running)
            Section {
                NavigationLink { ShortcutGuide() } label: { Label("Daily automation", systemImage: "clock") }
                    .settingsRow()
                NavigationLink { OptionsView() } label: { Label("Message", systemImage: "message") }
                    .settingsRow()
                Picker(selection: $store.priority) {
                    Text("Mixed").tag(SharedConstants.chatPriorityMixed)
                    Text("Friends first").tag(SharedConstants.chatPriorityFriendsFirst)
                    Text("Groups first").tag(SharedConstants.chatPriorityGroupsFirst)
                } label: { Label("Chat order", systemImage: "arrow.up.arrow.down") }
                .settingsRow()
                Toggle(isOn: $store.skipFailures) { Label("Continue after errors", systemImage: "forward.end") }
                    .settingsRow()
                VStack(alignment: .leading, spacing: 6) {
                    Toggle(isOn: $store.skipHistory) { Label("Skip message history", systemImage: "bolt") }
                    Text("By default, the app skips friends you’ve already messaged today. With this setting on, the app skips that check and sends the message anyway.")
                        .font(.footnote).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                        .padding(.leading, 34)
                }.settingsRow()
                Toggle(isOn: $store.autoRestore) { Label("Auto-restore streaks", systemImage: "arrow.counterclockwise") }
                    .settingsRow()
            } header: { Text("Sending") } footer: {
                Text("Auto-restore can use a limited TikTok restore for a friend during a send.")
            }
            .disabled(store.running)
            .onChange(of: store.skipHistory) { _, enabled in
                store.saveOptions()
                if enabled { store.activityTask?.cancel() }
                else { Task { await store.checkActivity(refreshMessages: true) } }
            }
            .onChange(of: store.skipFailures) { _, _ in store.saveOptions() }
            .onChange(of: store.priority) { _, _ in store.saveOptions() }
            .onChange(of: store.autoRestore) { _, _ in store.saveOptions() }
            Section {
                Toggle(isOn: $store.remind) { Label("Reply reminders", systemImage: "moon") }
                    .settingsRow()
                Toggle(isOn: $store.quietGroups) { Label("Message quiet groups", systemImage: "person.2") }
                    .settingsRow()
                Button { confirmEvening = true } label: { Label("Check now", systemImage: "checkmark.circle") }
                    .disabled(store.running).settingsRow()
            } header: { Text("Evening check") } footer: {
                Text(store.skipHistory ? "Turn off Skip message history to check replies and quiet groups." : "When enabled, quiet groups get a message if nobody has written today.")
            }
            .disabled(store.running || store.skipHistory)
            .alert("Check now?", isPresented: $confirmEvening) {
                Button("Cancel", role: .cancel) {}
                Button("Check now") { Task { await store.run(evening: true) } }
            } message: {
                Text(store.quietGroups ? "Check replies and send a message to enabled groups that have been quiet all day." : "Check today’s replies without messaging groups.")
            }
            .onChange(of: store.remind) { _, _ in store.saveOptions() }
            .onChange(of: store.quietGroups) { _, _ in store.saveOptions() }
            Section("About") {
                Link(destination: URL(string: "https://github.com/samuelnotfound/TiktokStreakSaver/blob/main/PRIVACY.md")!) {
                    Label("Privacy policy", systemImage: "hand.raised")
                }.settingsRow()
                Link(destination: URL(string: "https://github.com/samuelnotfound/TiktokStreakSaver")!) {
                    Label("GitHub", systemImage: "arrow.up.right.square")
                }.settingsRow()
                LabeledContent {
                    Text(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                } label: { Label("Version", systemImage: "info.circle") }
                .settingsRow()
            }
        }
        .formStyle(.grouped)
        .environment(\.defaultMinListRowHeight, 50)
        .navigationTitle("Settings")
        .confirmationDialog("Sign out of TikTok on this device?", isPresented: $logout, titleVisibility: .visible) {
            Button("Sign out") {
                Task {
                    do { try await LoginSession.logout(); AccountProfile.clear(); store.signedIn = false; store.refresh() }
                    catch { store.notice = "Could not clear the TikTok session." }
                }
            }.tint(.streak)
        }
    }


}

struct ShortcutGuide: View {
    var body: some View {
        List {
            Section {
                Label("In Shortcuts, open Automation and tap +.", systemImage: "1.circle")
                Label("Choose Time of Day, set a daily time, and select Run Immediately.", systemImage: "2.circle")
                Label("Add the Maintain TikTok Streaks action from Streak Saver.", systemImage: "3.circle")
            } header: { Text("Daily automation") } footer: {
                Text("The shortcut opens Streak Saver and skips chats already confirmed today. Your iPhone may need to be unlocked.")
            }
            Section("Evening check") {
                Text("Create a second daily automation for the evening, for example at 8 PM. Choose Check Streak Replies. It reminds you who has not replied and sends only to enabled groups that were quiet all day.")
            }
            Link("Open Shortcuts", destination: URL(string: "shortcuts://")!)
            Button("Enable run notifications") { StreakNotifications.requestAuthorizationIfNeeded() }
        }.navigationTitle("Shortcuts")
    }
}

struct LoginView: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State private var browser = WKWebView()
    @State private var error = false
    @State private var capturing = false

    var body: some View {
        NavigationStack {
            LoginBrowser(browser: browser)
                .navigationTitle("Sign in to TikTok").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") { Task { await finish(manual: true) } }
                    }
                }
                .task {
                    while !Task.isCancelled {
                        if await finish(manual: false) { return }
                        do { try await Task.sleep(for: .milliseconds(650)) } catch { return }
                    }
                }
                .alert("Sign-in incomplete", isPresented: $error) {
                    Button("OK") {}
                } message: { Text("Finish signing in to TikTok.") }
        }
    }
    @MainActor @discardableResult
    private func finish(manual: Bool) async -> Bool {
        guard !capturing, !Task.isCancelled else { return false }
        capturing = true
        defer { capturing = false }
        guard (try? await LoginSession.capture(browser)) == true, !Task.isCancelled else {
            if manual { error = true }
            return false
        }
        browser.stopLoading()
        store.nextImport = .distantPast
        store.signedIn = true
        dismiss()
        store.refresh()
        return true
    }

}

// The only embedded browser in the iOS app is for interactive sign-in.
private struct LoginBrowser: UIViewRepresentable {
    let browser: WKWebView
    func makeUIView(context: Context) -> WKWebView {
        browser.allowsBackForwardNavigationGestures = true
        browser.customUserAgent = SharedSettings.shared.getLoginUserAgent()
        browser.load(URLRequest(url: URL(string: "https://www.tiktok.com/login")!))
        return browser
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
