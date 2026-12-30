import SwiftUI
import AppIntents

extension Color {
    static let streak = Color(red: 254/255, green: 44/255, blue: 85/255)
}

extension View {
    @ViewBuilder func streakButton() -> some View {
        if #available(iOS 26, *) {
            self.buttonStyle(.glassProminent).buttonBorderShape(.capsule).tint(.streak)
        } else {
            self.buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.streak)
        }
    }
    @ViewBuilder func progressCard() -> some View {
        if #available(iOS 26, *) { self.glassEffect(.regular, in: .rect(cornerRadius: 26)) }
        else { self.background(.regularMaterial, in: RoundedRectangle(cornerRadius: 26)) }
    }
}

struct AccountPhoto: View {
    var size: CGFloat = 42
    @EnvironmentObject private var store: StreakStore
    var body: some View {
        Group {
            if let data = store.photo, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else { Image(systemName: "person.crop.circle.fill").resizable().foregroundStyle(.secondary) }
        }.frame(width: size, height: size).clipShape(Circle()).accessibilityLabel("TikTok account")
    }
}

@main
@MainActor
struct StreakSaverApp: App {
    @StateObject private var store = StreakStore.shared
    @Environment(\.scenePhase) private var phase
    @State private var login = false
    @State private var tab = 0

    var body: some Scene {
        WindowGroup {
            Group {
                if !store.signedIn {
                    VStack(spacing: 20) {
                        Image(systemName: "flame.fill").font(.system(size: 64)).foregroundStyle(Color.streak.gradient)
                        Text("Streak Saver").font(.largeTitle.bold())
                        Button { login = true } label: {
                            Text("Log in to TikTok").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
                        }.streakButton()
                    }.padding(32).frame(maxWidth: 460)
                } else {
                    TabView(selection: $tab) {
                        NavigationStack { TodayView(tab: $tab) }
                            .tabItem { Label("Home", systemImage: "flame.fill") }.tag(0)
                        NavigationStack { FriendsView() }
                            .tabItem { Label("Friends", systemImage: "person.2.fill") }.tag(1)
                        NavigationStack { SettingsView(login: $login) }
                            .tabItem { Label("Settings", systemImage: "gearshape.fill") }.tag(2)
                    }
                }
            }
            .disabled(store.loadingLabel != nil)
            .allowsHitTesting(!store.pulling)
            .accessibilityHidden(store.loadingLabel != nil)
            .overlay {
                if let label = store.loadingLabel {
                    ZStack {
                        Color.black.opacity(0.45).ignoresSafeArea()
                        VStack(spacing: 16) {
                            ProgressView().controlSize(.large)
                            Text(label).font(.headline).multilineTextAlignment(.center)
                            if store.running && store.restoreProgress == nil {
                                Button("Stop after this chat") { store.stop = true }
                                    .disabled(store.stop)
                            }
                        }
                        .padding(24).frame(maxWidth: 320)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 24))
                        .padding()
                    }
                    .accessibilityAddTraits(.isModal)
                }
            }
            .sheet(isPresented: $login) { LoginView() }
            .environmentObject(store)
            .tint(.streak)
            .alert("Streak Saver", isPresented: Binding(get: { store.notice != nil }, set: { if !$0 { store.notice = nil } })) {
                Button("OK") { store.notice = nil }
            } message: { Text(store.notice ?? "") }
            .onChange(of: phase, initial: true) { _, phase in
                if phase == .active { store.refresh() }
            }
            .task(id: phase) {
                guard phase == .active else { return }
                while !Task.isCancelled {
                    let now = Date()
                    let delay = nextActivityDay(after: now).timeIntervalSince(now)
                    do { try await Task.sleep(for: .seconds(delay)) } catch { return }
                    store.checkDayChange()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
                if phase == .active { store.checkDayChange() }
            }
            .onChange(of: store.signedIn) { _, _ in tab = 0 }
        }
    }
}

// Keep SwiftUI in charge of the pull gesture and completion. The caption belongs
// to the native spinner, above the large navigation title, never to a list row.
struct RefreshCaption: UIViewRepresentable {
    let status: String?
    var bottomGap: CGFloat = 0

    final class Anchor: UIView {
        var bottomGap: CGFloat = 0
        var status: String? { didSet { updateTitle() } }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            updateTitle()
        }
        override func layoutSubviews() {
            super.layoutSubviews()
            updateTitle()
        }
        private func updateTitle() {
            var ancestor = superview
            while let view = ancestor {
                if let control = (view as? UIScrollView)?.refreshControl {
                    // Reserve caption space before the pull starts. Move the whole control
                    // together so the gap between its spinner and title stays unchanged.
                    let title = status ?? "Checking streaks…"
                    if bottomGap > 0, control.transform.isIdentity {
                        control.transform = CGAffineTransform(translationX: 0, y: -bottomGap)
                    }
                    guard control.attributedTitle?.string != title else { return }
                    control.attributedTitle = NSAttributedString(string: title, attributes: [
                        .font: UIFont.preferredFont(forTextStyle: .footnote),
                        .foregroundColor: UIColor.secondaryLabel
                    ])
                    return
                }
                ancestor = view.superview
            }
        }
    }

    func makeUIView(context: Context) -> Anchor {
        let anchor = Anchor()
        anchor.isUserInteractionEnabled = false
        return anchor
    }

    func updateUIView(_ view: Anchor, context: Context) {
        view.bottomGap = bottomGap
        view.status = status
    }
}

struct Metric: View {
    let label: String
    let count: String
    let icon: String
    let color: Color
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 5) {
                Image(systemName: icon).foregroundStyle(color.gradient)
                Text(count).font(.title3.bold().monospacedDigit()).contentTransition(.numericText())
            }
            Text(label).font(.caption).foregroundStyle(.secondary)
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct TodayView: View {
    @EnvironmentObject private var store: StreakStore
    @Binding var tab: Int
    @State private var selection = false
    @State private var showRuns = false
    @State private var pendingIDs = Set<String>()
    @State private var showPending = false
    @State private var confirm = false
    private var due: [FriendConfig] { store.pickerFriends }
    private var hasFriends: Bool { store.enabled.contains { !$0.isGroup } }
    private var card: some View {
        let progress = DailyProgress(store.friends, issues: store.readIssues)
        return VStack(alignment: .leading, spacing: 18) {
            Text("Daily Automation Progress").font(.headline)
            HStack {
                Metric(label: "Streaks", count: "\(progress.streaks)", icon: "person.2.fill", color: .secondary)
                Metric(label: "Active", count: "\(progress.active)", icon: "flame.fill", color: .orange)
                Metric(label: "Waiting", count: "\(progress.waiting)", icon: "clock", color: .secondary)
            }
            if !store.skipHistory, let pending = progress.pendingActivity, !store.checking, !store.running {
                Button { showPending = true } label: {
                    HStack {
                        Text(pending)
                        Image(systemName: "chevron.right").font(.caption2)
                    }.font(.footnote).foregroundStyle(.secondary)
                }.accessibilityHint("Review chats and retry activity checks")
            }
            Button { showRuns = true } label: {
                HStack(spacing: 6) {
                    Text("Last run").foregroundStyle(.secondary)
                    Spacer()
                    if let last = store.history.first {
                        Text(last.runTime, format: .dateTime.month().day().hour().minute())
                    } else { Text("Never") }
                    Image(systemName: "chevron.right").font(.caption2.bold()).foregroundStyle(.secondary)
                }.font(.subheadline).contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityHint("Show run results")
        }.padding(20).progressCard()
        .alert("Pending activity", isPresented: $showPending) {
            Button("Retry checks") {
                let ids = Set(progress.pending.map(\.id))
                Task { await store.checkActivity(refreshMessages: true, only: ids) }
            }.disabled(store.checking || store.running || progress.pending.isEmpty)
            Button("Close", role: .cancel) {}
        } message: {
            Text(progress.pending.map { f in
                let reason = store.readIssues[f.id] ?? (f.activity?.verifiedToday == true
                    ? "Sent today. Reply history is incomplete." : "Today’s messages haven’t fully loaded.")
                let flame = f.fading ? "Fading" : "Active"
                return "\(f.listName) · \(flame)\n\(reason)"
            }.joined(separator: "\n\n"))
        }
    }
    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                HStack {
                    AccountPhoto()
                    VStack(alignment: .leading) {
                        Text(store.displayName.isEmpty ? (store.accountName.isEmpty ? "Home" : store.accountName) : store.displayName)
                            .font(.title2.bold())
                        if !store.displayName.isEmpty && !store.accountName.isEmpty {
                            Text(store.accountName).foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                }
                card
                if !store.pulling && !store.running && !store.progress.isEmpty { Text(store.progress).font(.footnote).foregroundStyle(.secondary).lineLimit(2) }
                if !store.running {
                    if !hasFriends {
                        Button { tab = 1 } label: {
                            Text("Add a friend").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 9)
                        }.streakButton()
                    } else if due.isEmpty {
                        Text("All set for today").font(.headline).foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity).padding(.vertical, 9)
                    } else {
                        let needsMessage = !store.randomize && store.message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        Button {
                            pendingIDs = Set(due.map(\.id))
                            confirm = true
                        } label: {
                            Text("Send now").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 9)
                        }.streakButton().disabled(needsMessage)
                        Button("Choose recipients") { selection = true }.disabled(needsMessage)
                    }
                }
                NavigationLink { ShortcutGuide() } label: { Label("Daily automation", systemImage: "clock") }
            }.padding(20)
                .background(RefreshCaption(status: store.pullStatus))
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .refreshable { await store.refreshFromPull() }
        .task {
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(90)) } catch { return }
                await store.checkActivity()
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(isPresented: $showRuns) { HistoryView() }
        .sheet(isPresented: $selection) { RecipientPicker() }
        .onChange(of: due.map(\.id)) { _, ids in if ids.isEmpty { confirm = false } }
        .alert(store.skipHistory ? "Send now?" : "Check chats and send?", isPresented: $confirm) {
            Button("Cancel", role: .cancel) {}
            Button("Send now") { let chosen = pendingIDs; Task { await store.run(only: chosen) } }
        } message: {
            let preview = store.randomize ? "A random message will be chosen for each chat." : store.message
            Text("\(preview)\n\n\(store.sendWarning)")
        }
    }
}

struct RecipientPicker: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State private var ids = Set<String>()
    @State private var confirm = false
    var body: some View {
        NavigationStack {
            let choices = store.pickerFriends
            List(choices) { f in
                Button {
                    if !ids.insert(f.id).inserted { ids.remove(f.id) }
                } label: {
                    HStack {
                        Image(systemName: ids.contains(f.id) ? "checkmark.circle.fill" : "circle")
                        FriendLabel(friend: f, showUsername: true).foregroundStyle(.primary)
                        Spacer()
                    }
                }
            }
            .onChange(of: choices.map(\.id), initial: true) { _, available in
                if !ids.isSubset(of: available) {
                    confirm = false
                    ids.formIntersection(available)
                }
                if available.isEmpty { dismiss() }
            }
            .navigationTitle("Choose chats").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send (\(ids.count))") { confirm = true }.disabled(ids.isEmpty || store.running)
                }
            }
            .alert("Send to selected chats (\(ids.count))?", isPresented: $confirm) {
                Button("Cancel", role: .cancel) {}
                Button("Send now") { let chosen = ids; dismiss(); Task { await store.run(only: chosen) } }
            } message: { Text(store.sendWarning) }
        }
    }
}
