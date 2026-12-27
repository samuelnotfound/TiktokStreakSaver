import SwiftUI
import AppIntents

extension Color {
    static let streak = Color(red: 254/255, green: 44/255, blue: 85/255)
}

@main
struct StreakSaverApp: App {
    @StateObject private var store = StreakStore.shared
    @Environment(\.scenePhase) private var phase
    @State private var login = false
    @State private var tab = 0

    var body: some Scene {
        WindowGroup {
            TabView(selection: $tab) {
                NavigationStack { TodayView(login: $login, tab: $tab) }
                    .tabItem { Label("Today", systemImage: "flame.fill") }.tag(0)
                NavigationStack { FriendsView() }
                    .tabItem { Label("Streaks", systemImage: "person.2.fill") }.tag(1)
                NavigationStack { HistoryView() }
                    .tabItem { Label("History", systemImage: "clock.arrow.circlepath") }.tag(2)
                NavigationStack { SettingsView(login: $login) }
                    .tabItem { Label("Settings", systemImage: "gearshape.fill") }.tag(3)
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
        }
    }
}

struct TodayView: View {
    @EnvironmentObject private var store: StreakStore
    @Binding var login: Bool
    @Binding var tab: Int
    @State private var selection = false
    @State private var confirm = false

    var body: some View {
        List {
            Section {
                HStack(spacing: 24) {
                    let total = store.enabled.count
                    let sent = total - store.due.count
                    ZStack {
                        Circle().stroke(Color.streak.opacity(0.13), lineWidth: 9)
                        Circle().trim(from: 0, to: CGFloat(sent) / CGFloat(max(1, total)))
                            .stroke(Color.streak, style: StrokeStyle(lineWidth: 9, lineCap: .round))
                            .rotationEffect(.degrees(-90))
                        Image(systemName: "flame.fill").font(.largeTitle).foregroundStyle(Color.streak)
                    }
                    .frame(width: 86, height: 86).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Sent today").foregroundStyle(.secondary)
                        Text("\(sent) of \(total)").font(.system(.largeTitle, design: .rounded).bold())
                            .monospacedDigit().contentTransition(.numericText())
                        Text("\(store.due.count) remaining").font(.subheadline)
                    }
                }.padding(.vertical, 12)
                if let last = store.history.first {
                    LabeledContent("Last run") { Text(last.runTime, format: .dateTime.month().day().hour().minute()) }
                }
                if !store.progress.isEmpty {
                    HStack {
                        if store.running { ProgressView() }
                        Text(store.progress).font(.callout)
                    }
                }
            }
            Section {
                if store.running {
                    Button("Stop after this message", role: .destructive) { store.stop = true }.disabled(store.stop)
                } else {
                    Button {
                        if !store.signedIn { login = true }
                        else if store.enabled.isEmpty { tab = 1 }
                        else if store.due.isEmpty { selection = true }
                        else { confirm = true }
                    } label: {
                        Label(action, systemImage: "paperplane.fill").font(.headline)
                            .frame(maxWidth: .infinity).padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                    .listRowBackground(Color.clear).listRowInsets(EdgeInsets())
                }
            }
            if store.signedIn && !store.enabled.isEmpty && !store.due.isEmpty {
                Button("Choose recipients") { selection = true }.disabled(store.running)
            }
            Section("Message") {
                NavigationLink { OptionsView() } label: {
                    Text(store.randomize ? "Random streak message" : store.message).lineLimit(3)
                }
                NavigationLink { ShortcutGuide() } label: { Label("Daily automation", systemImage: "clock") }
            }
            if !store.due.isEmpty {
                Section("Due today") {
                    ForEach(store.due) { FriendLabel(friend: $0) }
                }
            }
        }
        .navigationTitle("Today")
        .toolbar { ToolbarItem(placement: .principal) { Text("Streak Saver").font(.headline) } }
        .sheet(isPresented: $selection) { RecipientPicker() }
        .confirmationDialog("Send to \(store.due.count) chats?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Send now") { Task { await store.run() } }
        } message: { Text(store.randomize ? "Each chat will receive a random streak message." : store.message) }
    }

    private var action: String {
        if !store.signedIn { return "Sign in to TikTok" }
        if store.enabled.isEmpty { return "Add a streak" }
        return store.due.isEmpty ? "Choose recipients" : "Send to \(store.due.count) chats"
    }
}

struct RecipientPicker: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State private var ids = Set<String>()
    @State private var confirm = false
    var body: some View {
        NavigationStack {
            List(store.enabled) { f in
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
            } message: { Text("This includes selected chats that already received a message today. Check TikTok first if a previous send was unconfirmed.") }
        }
    }
}
