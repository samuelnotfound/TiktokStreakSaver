import SwiftUI

struct FriendLabel: View {
    let friend: FriendConfig
    var body: some View {
        HStack(spacing: 12) {
            let name = friend.displayName.isEmpty ? friend.username : friend.displayName
            let index = Int(name.utf8.first ?? 0) % 6
            let colors: [Color] = [.orange, .mint, .purple, .blue, .yellow, .pink]
            Text(name.prefix(1).uppercased()).font(.headline)
                .frame(width: 40, height: 40).background(colors[index].opacity(0.24), in: Circle())
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(friend.displayName.isEmpty ? friend.target : friend.displayName)
                        .font(.headline).lineLimit(1)
                    if let snapshot = friend.activity, snapshot.days >= 3 {
                        Image(systemName: "flame.fill")
                            .foregroundStyle(snapshot.activeBefore > Date() ? Color.orange : Color.secondary)
                        Text(String(snapshot.days)).font(.subheadline.bold()).monospacedDigit()
                    }
                }
                if let activity = friend.activity {
                    Text(activity.subtitle(group: friend.isGroup)).font(.caption).foregroundStyle(.secondary)
                }
                if !friend.isGroup && !friend.displayName.isEmpty {
                    Text(friend.target).font(.subheadline).foregroundStyle(.secondary)
                }
            }
        }
    }
}

struct FriendsView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var groups = false
    @State private var query = ""
    @State private var editing: FriendConfig?
    @State private var removing: FriendConfig?
    private var matches: [FriendConfig] {
        store.friends.filter { $0.isGroup == groups && (query.isEmpty ||
            $0.target.localizedCaseInsensitiveContains(query) ||
            $0.displayName.localizedCaseInsensitiveContains(query)) }
    }
    var body: some View {
        List {
            DayScene(complete: !store.enabled.isEmpty && store.due.isEmpty, compact: true)
                .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
            Picker("Chat type", selection: $groups) {
                Text("Friends").tag(false)
                Text("Groups").tag(true)
            }.pickerStyle(.segmented).listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if !groups && store.signedIn && query.isEmpty {
                Section {
                    Button { Task { await store.importStreaks(force: true) } } label: {
                        HStack {
                            Label(store.importing ? "Finding streaks…" : "Import from TikTok", systemImage: "arrow.triangle.2.circlepath")
                            Spacer()
                            if store.importing { ProgressView() }
                        }
                    }.disabled(store.running || store.importing)
                    if !store.importStatus.isEmpty { Text(store.importStatus).font(.footnote).foregroundStyle(.secondary) }
                } footer: {
                    Text("New streaks are added automatically. Scheduled runs skip friends you already messaged today.")
                }
            }
            if matches.isEmpty && !store.importing {
                ContentUnavailableView(query.isEmpty ? (groups ? "Add a group" : "Add a friend") : "No matches",
                    systemImage: query.isEmpty ? "person.badge.plus" : "magnifyingglass",
                    description: Text(query.isEmpty ? "Tap + to add an existing TikTok chat." : "Try another name."))
                    .listRowBackground(Color.clear)
            }
            ForEach(matches) { f in
                HStack {
                    Button { editing = f } label: { FriendLabel(friend: f) }
                        .buttonStyle(.plain)
                    Spacer()
                    Toggle("Enabled", isOn: Binding(get: { f.isEnabled }, set: { value in
                        guard let i = store.friends.firstIndex(where: { $0.id == f.id }) else { return }
                        store.friends[i].isEnabled = value
                        store.saveFriends()
                    })).labelsHidden()
                }
                .disabled(store.running)
                .swipeActions {
                    Button("Remove", role: .destructive) { removing = f }.disabled(store.running)
                }
            }
        }
        .searchable(text: $query, prompt: "Search chats")
        .navigationTitle("Friends")
        .refreshable { await store.run(inspect: true) }
        .toolbar {
            Button { editing = FriendConfig(group: groups) } label: {
                Label("Add chat", systemImage: "plus")
            }.disabled(store.running)
        }
        .sheet(item: $editing) { EditFriend(friend: $0) }
        .confirmationDialog("Remove \(removing?.target ?? "") from Streak Saver?",
            isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
            titleVisibility: .visible, presenting: removing) { f in
            Button("Remove", role: .destructive) {
                store.remove(f)
            }
        }
    }
}

private struct EditFriend: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State var friend: FriendConfig
    private var name: String {
        friend.username.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "@"))
    }
    private var display: String { friend.displayName.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var valid: Bool {
        let group = friend.isGroup
        if group ? display.isEmpty : name.range(of: "^[a-zA-Z0-9_.]{1,64}$", options: .regularExpression) == nil { return false }
        return !store.friends.contains { $0.id != friend.id && $0.isGroup == group &&
            (group ? $0.displayName == display : $0.username.lowercased() == name.lowercased()) }
    }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if !friend.isGroup {
                        TextField("Username", text: $friend.username)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .disabled(friend.tikTokID != nil)
                    }
                    TextField(friend.isGroup ? "Exact group name" : "Display name (optional)", text: $friend.displayName)
                    Toggle("Include in daily runs", isOn: $friend.isEnabled)
                } footer: {
                    Text(friend.isGroup ? "Use the exact name shown in your TikTok inbox." :
                         (friend.tikTokID == nil ? "Enter a unique TikTok username from an existing conversation." :
                         "This friend is linked by account ID. A username change will follow the same account."))
                }
                if let last = friend.lastMessageSent {
                    LabeledContent("Last message") { Text(last, format: .dateTime.month().day().hour().minute()) }
                }
            }
            .navigationTitle(friend.isGroup ? "Group" : "Friend").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        var value = friend
                        value.username = friend.isGroup ? display : name
                        value.displayName = display
                        if let i = store.friends.firstIndex(where: { $0.id == friend.id }) {
                            store.friends[i] = value
                        } else { store.friends.append(value) }
                        store.saveFriends()
                        dismiss()
                    }.disabled(!valid || store.running)
                }
            }
        }
        .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
    }
}
