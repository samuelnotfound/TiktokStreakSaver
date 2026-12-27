import SwiftUI
import AppIntents

extension Color {
    static let streak = Color(red: 254/255, green: 44/255, blue: 85/255)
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
            TabView(selection: $tab) {
                NavigationStack { TodayView(login: $login, tab: $tab) }
                    .tabItem { Label("Home", systemImage: "flame.fill") }.tag(0)
                NavigationStack { FriendsView() }
                    .tabItem { Label("Friends", systemImage: "person.2.fill") }.tag(1)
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
    @State private var options = false
    @State private var shortcut = false
    @State private var selection = false
    @State private var confirm = false

    var body: some View {
        List {
            DayScene(complete: !store.enabled.isEmpty && store.due.isEmpty)
                .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
            VStack(spacing: 14) {
                Text(headline).font(.system(.title2, design: .rounded).bold())
                HStack {
                    Button { options = true } label: {
                        Label(store.randomize ? "Random" : store.message, systemImage: "message")
                            .lineLimit(1).truncationMode(.tail)
                    }
                    Button { shortcut = true } label: { Label("Schedule", systemImage: "clock") }
                }.buttonStyle(.bordered).buttonBorderShape(.capsule)
            }.frame(maxWidth: .infinity).listRowBackground(Color.clear)
            ProgressCalendar(history: store.history).listRowBackground(Color.clear)
            Section {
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
                        else if directDue == 0 { tab = 2 }
                        else { confirm = true }
                    } label: {
                        Label(action, systemImage: "paperplane.fill").font(.headline)
                            .frame(maxWidth: .infinity).padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                    .listRowBackground(Color.clear).listRowInsets(EdgeInsets())
                }
            }
            if store.signedIn && !store.enabled.isEmpty && directDue > 0 {
                Button("Choose recipients") { selection = true }.disabled(store.running)
            }
            Section("Message") {
                NavigationLink { OptionsView() } label: {
                    Text(store.randomize ? "Random streak message" : store.message).lineLimit(3)
                }
                NavigationLink { ShortcutGuide() } label: { Label("Daily automation", systemImage: "clock") }
            }
            if directDue > 0 {
                Section("Due today") {
                    ForEach(store.due) { FriendLabel(friend: $0) }
                }
            }
        }
        .navigationDestination(isPresented: $options) { OptionsView() }
        .navigationDestination(isPresented: $shortcut) { ShortcutGuide() }
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await store.run(inspect: true) }
        .toolbar { ToolbarItem(placement: .principal) { Text("Streak Saver").font(.headline) } }
        .sheet(isPresented: $selection) { RecipientPicker() }
        .confirmationDialog("Send to \(directDue) chats?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Send now") { Task { await store.run() } }
        } message: { Text(store.randomize ? "Each chat will receive a random streak message." : store.message) }
    }

    private var headline: String {
        if store.enabled.isEmpty { return "Ready for your first streak?" }
        if store.due.isEmpty { return "Everyone is covered!" }
        return store.due.count == 1 ? "1 chat left today" : "\(store.due.count) chats left today"
    }

    private var directDue: Int { store.due.filter { !$0.isGroup }.count }

    private var action: String {
        if !store.signedIn { return "Sign in to TikTok" }
        if store.enabled.isEmpty { return "Add a streak" }
        return directDue == 0 ? "See who got it" : "Send to \(directDue) chats"
    }
}

struct RecipientPicker: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State private var ids = Set<String>()
    @State private var confirm = false
    var body: some View {
        NavigationStack {
            List(store.enabled.filter { !$0.isGroup }) { f in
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
