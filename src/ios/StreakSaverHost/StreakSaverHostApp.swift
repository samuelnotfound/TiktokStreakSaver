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
                        Text("Your current streaks are added automatically. Scheduled messages skip friends you’ve already messaged today.")
                            .multilineTextAlignment(.center).foregroundStyle(.secondary)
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
            .sheet(isPresented: $login) { LoginView() }
            .environmentObject(store)
            .tint(.streak)
            .alert("Streak Saver", isPresented: Binding(get: { store.notice != nil }, set: { if !$0 { store.notice = nil } })) {
                Button("OK") { store.notice = nil }
            } message: { Text(store.notice ?? "") }
            .onChange(of: phase, initial: true) { _, phase in
                if phase == .active { store.refresh() }
            }
            .onChange(of: store.signedIn) { _, _ in tab = 0 }
        }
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

extension FriendConfig {
    var live: Bool { guard !isGroup, let a = activity else { return false }; return a.days >= 3 && a.ended > Date() }
    var fading: Bool { live && (activity?.activeBefore ?? .distantFuture) <= Date() }
}

struct TodayView: View {
    @EnvironmentObject private var store: StreakStore
    @Binding var tab: Int
    @State private var selection = false
    @State private var showRuns = false
    @State private var confirm = false
    @FocusState private var writing: Bool
    private var due: [FriendConfig] { store.due.filter { !$0.isGroup } }
    private var dailyCount: Int { store.enabled.filter { !$0.isGroup }.count }
    private var sent: Int { dailyCount - due.count }
    private var action: String {
        if dailyCount == 0 { return "Add a friend" }
        return due.isEmpty ? "See who got it" : "Send now"
    }
    private var card: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Daily Automation Progress").font(.headline)
            HStack {
                Metric(label: "Streaks", count: "\(store.friends.filter(\.live).count)", icon: "flame.fill", color: .orange)
                Metric(label: "Sent today", count: "\(sent)", icon: "checkmark.circle.fill", color: .green)
                Metric(label: "Fading", count: "\(store.friends.filter(\.fading).count)", icon: "flame.fill", color: .gray)
            }
            ProgressView(value: Double(sent), total: Double(max(1, dailyCount))).tint(.streak)
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Remaining").font(.caption).foregroundStyle(.secondary)
                    Text(due.count == 1 ? "1 chat" : "\(due.count) chats").bold().foregroundStyle(Color.streak)
                }
                Spacer()
                Button { showRuns = true } label: {
                    VStack(alignment: .trailing, spacing: 4) {
                        Text("Last run").font(.caption).foregroundStyle(.secondary)
                        HStack(spacing: 5) {
                            if let last = store.history.first {
                                Text(last.runTime, format: .dateTime.month().day().hour().minute())
                            } else { Text("Never") }
                            Image(systemName: "chevron.right").font(.caption2.bold()).foregroundStyle(.secondary)
                        }
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityHint("Show run results")
            }.font(.subheadline)
        }.padding(20).progressCard()
    }
    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                HStack {
                    AccountPhoto()
                    VStack(alignment: .leading) {
                        Text(store.displayName.isEmpty ? "Streak Saver" : store.displayName).font(.title2.bold())
                        if !store.accountName.isEmpty { Text(store.accountName).foregroundStyle(.secondary) }
                    }
                    Spacer()
                    TimelineView(.periodic(from: .now, by: 60)) { t in Text(t.date, style: .time).font(.subheadline.monospacedDigit()) }
                }
                card
                VStack(alignment: .leading, spacing: 12) {
                    Text("Streak message").font(.headline)
                    TextField("Write a message", text: $store.message, axis: .vertical)
                        .lineLimit(2...5).focused($writing).disabled(store.randomize || store.running)
                        .padding(12).background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 16))
                        .onChange(of: store.message) { _, _ in store.saveOptions() }
                    Toggle("Randomize messages", isOn: $store.randomize).onChange(of: store.randomize) { _, _ in store.saveOptions() }
                }.padding(18).background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 24))
                if store.importing { ProgressView("Checking streaks…") }
                if !store.progress.isEmpty { Text(store.progress).font(.footnote).foregroundStyle(.secondary) }
                if store.running { Button("Stop after this chat", role: .destructive) { store.stop = true } }
                else {
                    Button {
                        writing = false
                        if dailyCount == 0 { tab = 1 }
                        else if due.isEmpty { showRuns = true }
                        else { confirm = true }
                    } label: {
                        Text(action).font(.headline).frame(maxWidth: .infinity, alignment: .center).padding(.vertical, 9)
                    }.streakButton().disabled(!due.isEmpty && !store.randomize && store.message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    if !due.isEmpty { Button("Choose recipients") { selection = true } }
                }
                NavigationLink { ShortcutGuide() } label: { Label("Daily automation", systemImage: "clock") }
            }.padding(20)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(isPresented: $showRuns) { HistoryView() }
        .sheet(isPresented: $selection) { RecipientPicker() }
        .confirmationDialog("Send to \(due.count) chats?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Send now") { Task { await store.run() } }
        } message: { Text(store.randomize ? "Each chat will receive a random streak message." : store.message) }
    }
}

struct RecipientPicker: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State private var ids = Set<String>()
    @State private var confirm = false
    var body: some View {
        NavigationStack {
            List(store.due.filter { !$0.isGroup }) { f in
                Button {
                    if !ids.insert(f.id).inserted { ids.remove(f.id) }
                } label: {
                    HStack {
                        Image(systemName: ids.contains(f.id) ? "checkmark.circle.fill" : "circle")
                        FriendLabel(friend: f).foregroundStyle(.primary)
                        Spacer()
                        if f.sentToday { Text("Sent today").font(.caption).foregroundStyle(.secondary) }
                    }
                }
            }
            .navigationTitle("Choose chats").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send (\(ids.count))") { confirm = true }.disabled(ids.isEmpty || store.running)
                }
            }
            .confirmationDialog("Send to \(ids.count) selected chats?", isPresented: $confirm, titleVisibility: .visible) {
                Button("Send now") { let chosen = ids; dismiss(); Task { await store.run(only: chosen) } }
            } message: { Text("Active chats are skipped.") }
        }
    }
}
