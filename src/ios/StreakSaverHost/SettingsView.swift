import SwiftUI
import WebKit

struct HistoryView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var confirm = false

    var body: some View {
        List {
            ForEach(store.history, id: \.runTime) { run in
                NavigationLink {
                    List {
                        if run.errorMessage != nil { Text(run.displaySummary) }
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
                    }.navigationTitle("Run details")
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
                SharedSettings.shared.clearHistory()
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
                Toggle(isOn: $random) { SettingLabel("Randomize messages", "shuffle") }
                    .settingsRow()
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
        listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
            .listRowSeparator(.hidden)
    }
}

private struct SettingLabel: View {
    let title: String
    let icon: String

    init(_ title: String, _ icon: String) {
        self.title = title
        self.icon = icon
    }

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(Color.streak)
                .frame(width: 24)
                .accessibilityHidden(true)
            Text(title)
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject private var store: StreakStore
    @Binding var login: Bool
    @State private var logout = false
    var body: some View {
        Form {
            Section("TikTok account") {
                HStack(spacing: 14) {
                    AccountPhoto(size: 60)
                    VStack(alignment: .leading, spacing: 3) {
                        if store.signedIn {
                            Text(store.displayName.isEmpty ? (store.accountName.isEmpty ? "Signed in" : store.accountName) : store.displayName).font(.headline)
                            if !store.displayName.isEmpty && !store.accountName.isEmpty {
                                Text(store.accountName).font(.subheadline).foregroundStyle(.secondary).textSelection(.enabled)
                            }
                        } else { Text("Sign in required") }
                    }
                    Spacer()
                    if store.importing { ProgressView() }
                }.padding(.vertical, 4).settingsRow()
                if store.signedIn {
                    Button {
                        Task {
                            await store.importStreaks(force: true)
                            if store.accountName.isEmpty || store.photo == nil { login = true }
                        }
                    } label: { SettingLabel("Refresh profile", "arrow.clockwise") }
                    .disabled(store.importing).settingsRow()
                    Button(role: .destructive) { logout = true } label: {
                        SettingLabel("Sign out", "rectangle.portrait.and.arrow.right")
                    }.settingsRow()
                } else {
                    Button { login = true } label: { SettingLabel("Sign in to TikTok", "person.crop.circle") }
                        .settingsRow()
                }
            }.disabled(store.running)
            Section {
                NavigationLink { OptionsView() } label: { SettingLabel("Message", "message") }
                    .settingsRow()
                Picker(selection: $store.priority) {
                    Text("Mixed").tag(SharedConstants.chatPriorityMixed)
                    Text("Friends first").tag(SharedConstants.chatPriorityFriendsFirst)
                    Text("Groups first").tag(SharedConstants.chatPriorityGroupsFirst)
                } label: { SettingLabel("Chat order", "arrow.up.arrow.down") }
                .settingsRow()
                Toggle(isOn: $store.skipFailures) { SettingLabel("Continue after a failed chat", "forward.end") }
                    .settingsRow()
                Toggle(isOn: $store.autoRestore) { SettingLabel("Auto-restore streaks", "arrow.counterclockwise") }
                    .settingsRow()
            } header: { Text("Sending") } footer: {
                Text("Auto-restore may use a limited TikTok restore for an eligible friend during a send. Groups are excluded.")
            }
            .disabled(store.running)
            .onChange(of: store.skipFailures) { _, _ in store.saveOptions() }
            .onChange(of: store.priority) { _, _ in store.saveOptions() }
            .onChange(of: store.autoRestore) { _, _ in store.saveOptions() }
            Section {
                Toggle(isOn: $store.remind) { SettingLabel("Remind me about missing replies", "moon") }
                    .settingsRow()
                Toggle(isOn: $store.quietGroups) { SettingLabel("Message quiet groups", "person.2") }
                    .settingsRow()
                Button { Task { await store.run(evening: true) } } label: { SettingLabel("Check now", "checkmark.circle") }
                    .disabled(store.running).settingsRow()
            } header: { Text("Evening check") } footer: {
                Text("Checking now can send to enabled groups with no messages today.")
            }
            .onChange(of: store.remind) { _, _ in store.saveOptions() }
            .onChange(of: store.quietGroups) { _, _ in store.saveOptions() }
            Section {
                NavigationLink { ShortcutGuide() } label: { SettingLabel("Daily automation", "clock") }
                    .settingsRow()
                NavigationLink {
                    ScrollView { Text(policy).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading).padding() }
                        .navigationTitle("Privacy policy").navigationBarTitleDisplayMode(.inline)
                } label: { SettingLabel("Privacy policy", "hand.raised") }
                .settingsRow()
                Link(destination: URL(string: "https://github.com/Jon2G/TiktokStreakSaver")!) {
                    SettingLabel("GitHub", "arrow.up.right.square")
                }.settingsRow()
                LabeledContent {
                    Text(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                } label: { SettingLabel("Version", "info.circle") }
                .settingsRow()
            }
        }
        .environment(\.defaultMinListRowHeight, 44)
        .listSectionSpacing(.compact)
        .navigationTitle("Settings")
        .confirmationDialog("Sign out of TikTok on this device?", isPresented: $logout, titleVisibility: .visible) {
            Button("Sign out", role: .destructive) {
                Task {
                    do { try await LoginSession.logout(); AccountProfile.clear(); store.signedIn = false; store.refresh() }
                    catch { store.notice = "Could not clear the TikTok session." }
                }
            }
        }
    }

    private var policy: String {
        guard let url = Bundle.main.url(forResource: "PRIVACY", withExtension: "md"),
              let value = try? String(contentsOf: url, encoding: .utf8) else { return "Privacy policy unavailable." }
        return value.replacingOccurrences(of: "**", with: "").replacingOccurrences(of: "## ", with: "")
            .replacingOccurrences(of: "# ", with: "").replacingOccurrences(of: "\u{60}", with: "")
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
