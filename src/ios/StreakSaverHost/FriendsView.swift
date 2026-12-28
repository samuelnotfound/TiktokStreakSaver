import SwiftUI

struct FriendLabel: View {
    @EnvironmentObject private var store: StreakStore
    let friend: FriendConfig
    @State private var loaded: FriendPhoto?
    private var image: UIImage? {
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return nil }
        // SwiftUI recreates rows on tab changes. Read the cache in the first frame.
        if let loaded, loaded.id == id { return loaded.image }
        return store.friendPhotos.object(forKey: id as NSString)?.image
    }
    var body: some View {
        HStack(spacing: 12) {
            let name = friend.displayName.isEmpty ? friend.username : friend.displayName
            ZStack {
                Circle().fill(Color.streak.opacity(0.12))
                if let image { Image(uiImage: image).resizable().scaledToFill() }
                else if friend.isGroup { Image(systemName: "person.2.fill").foregroundStyle(Color.streak) }
                else { Text(name.prefix(1).uppercased()).font(.headline).foregroundStyle(Color.streak) }
            }.frame(width: 44, height: 44).clipShape(Circle())
                .task(id: [friend.id, friend.tikTokID ?? "", friend.avatar ?? "", String(store.photoRevision)]) {
                    await loadPhoto()
                }
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(friend.displayName.isEmpty ? friend.target : friend.displayName).font(.headline).lineLimit(1)
                    if friend.live, let a = friend.activity {
                        Image(systemName: "flame.fill").foregroundStyle(friend.fading ? Color.gray : Color.orange)
                        Text(String(a.days)).font(.subheadline.bold()).monospacedDigit()
                    }
                }
                if !friend.isGroup && !friend.displayName.isEmpty { Text(friend.target).font(.subheadline).foregroundStyle(.secondary) }
                if let activity = friend.activity {
                    let status = activity.subtitle(group: friend.isGroup, sentToday: friend.sentToday)
                    if !status.isEmpty {
                        Text(status).font(.caption).foregroundStyle(.secondary)
                    } else if let issue = store.readIssues[friend.id] {
                        Text(issue).font(.caption).foregroundStyle(.secondary)
                    }
                    if !friend.isGroup, let left = activity.remaining { Text("\(left) restores left").font(.caption).foregroundStyle(.secondary) }
                } else if !friend.isGroup && friend.sentToday {
                    Text("Waiting for a reply").font(.caption).foregroundStyle(.secondary)
                } else if let issue = store.readIssues[friend.id] {
                    Text(issue).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
    }
    @MainActor private func loadPhoto() async {
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return }
        let key = id as NSString
        guard let url = AccountProfile.photoURL(friend.avatar ?? "") else { return }
        let revision = store.photoRevision
        if let cached = store.friendPhotos.object(forKey: key), cached.url == url, cached.revision == revision {
            loaded = cached
            return
        }
        let request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        for attempt in 0...1 {
            if attempt == 1 { try? await Task.sleep(for: .milliseconds(500)) }
            guard !Task.isCancelled, store.signedIn else { return }
            guard let (bytes, response) = try? await Self.images.data(for: request),
                  (response as? HTTPURLResponse)?.statusCode == 200,
                  bytes.count < 4_194_304, let photo = UIImage(data: bytes) else { continue }
            guard !Task.isCancelled, store.signedIn else { return }
            let thumbnail = photo.preparingThumbnail(of: CGSize(width: 144, height: 144)) ?? photo
            guard revision == store.photoRevision else { return }
            let fresh = FriendPhoto(image: thumbnail, id: id, url: url, revision: revision)
            store.friendPhotos.setObject(fresh, forKey: key, cost: Int(thumbnail.size.width * thumbnail.size.height) * 4)
            loaded = fresh
            return
        }
        if !Task.isCancelled, store.signedIn {
            store.nextImport = min(store.nextImport, Date().addingTimeInterval(300))
        }
    }

    private static let images: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpShouldSetCookies = false
        c.httpCookieStorage = nil
        c.timeoutIntervalForRequest = 8
        return URLSession(configuration: c)
    }()
}

struct FriendsView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var editing: FriendConfig?
    @State private var removing: FriendConfig?
    @State private var restoring: FriendConfig?
    private var summary: String {
        let values = Set(store.friends.filter { !$0.isGroup }.compactMap { $0.activity?.remaining })
        if values.count == 1 { return "\(values.first!) restores left" }
        return ""
    }
    var body: some View {
        List {
            if !store.importStatus.isEmpty || !store.unresolved.isEmpty {
                Section {
                    if !store.importStatus.isEmpty { Text(store.importStatus).font(.footnote).foregroundStyle(.secondary) }
                    if !store.unresolved.isEmpty {
                        DisclosureGroup("\(store.unresolved.count) to check") {
                            ForEach(store.unresolved.indices,id: \.self) { i in Text(store.unresolved[i]).font(.footnote) }
                        }
                    }
                }
            }
            if store.friends.isEmpty && !store.importing {
                ContentUnavailableView("Add a chat", systemImage: "person.badge.plus", description: Text("Tap + to add a friend or group, or import from TikTok."))
            }
            Section {
                ForEach(store.friends) { f in
                    VStack(alignment: .leading) {
                        HStack {
                            Button { editing = f } label: { FriendLabel(friend: f).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle()) }
                                .buttonStyle(.plain)
                            Toggle("Enabled", isOn: Binding(get: { f.isEnabled }, set: { value in
                                guard let i = store.friends.firstIndex(where: { $0.id == f.id }) else { return }
                                store.friends[i].isEnabled = value
                                store.saveFriends()
                            })).labelsHidden()
                        }
                        if !f.isGroup && f.activity?.restoreDeadline != nil && (f.activity?.remaining ?? 0) > 0 && f.tikTokID != nil {
                            Button("Restore streak") { restoring = f }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                        }
                    }.disabled(store.running)
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        // The destructive action belongs to the confirmation, not the swipe.
                        Button { removing = f } label: { Label("Delete", systemImage: "trash") }
                            .tint(.red).disabled(store.running || store.importing)
                    }
                }
            } header: {
                if !summary.isEmpty { Text(summary).font(.subheadline.bold()).textCase(nil) }
            }
        }
        .navigationTitle("Friends")
        .onDisappear { removing = nil }
        .task {
            while !Task.isCancelled {
                await store.checkActivity()
                do { try await Task.sleep(for: .seconds(90)) } catch { return }
            }
        }
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if store.importing || store.checking { ProgressView() }
                Menu {
                    Button("Add friend", systemImage: "person.badge.plus") { editing = FriendConfig(group: false) }
                    Button("Add group", systemImage: "person.2") { editing = FriendConfig(group: true) }
                    Button("Import from TikTok", systemImage: "arrow.down.circle") {
                        Task { await store.checkActivity(force: true) }
                    }.disabled(store.importing || store.checking)
                } label: { Label("Add chat", systemImage: "plus") }.disabled(store.running)
            }
        }
        .sheet(item: $editing) { EditFriend(friend: $0) }
        .alert("Remove \(removing?.target ?? "chat")?", isPresented: Binding(
            get: { removing != nil },
            set: { if !$0 { removing = nil } }
        ), presenting: removing) { friend in
            Button("Cancel", role: .cancel) {}
            Button("Remove", role: .destructive) {
                withAnimation { store.remove(friend) }
            }
        } message: { _ in
            Text("Scheduled messages will stop. Your TikTok chat stays intact.")
        }
        .confirmationDialog("Use one restore for \(restoring?.target ?? "")?", isPresented: Binding(get: { restoring != nil }, set: { if !$0 { restoring = nil } }), titleVisibility: .visible, presenting: restoring) { friend in
            Button("Use restore") { Task { await store.restore(friend) } }
        }
    }
}

private struct EditFriend: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State var friend: FriendConfig
    private var addingFriend: Bool {
        !friend.isGroup && !store.friends.contains { $0.id == friend.id }
    }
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
                    if !addingFriend {
                        TextField(friend.isGroup ? "Exact group name" : "Display name (optional)", text: $friend.displayName)
                        Toggle("Include in daily runs", isOn: $friend.isEnabled)
                    }
                } footer: {
                    Text(friend.isGroup ? "Use the exact name shown in your TikTok inbox." :
                         (friend.tikTokID == nil ? "Enter a unique TikTok username from an existing conversation." :
                         "This friend is linked by account ID. A username change will follow the same account."))
                }
                if let last = friend.lastMessageSent {
                    LabeledContent("Last message") { Text(last, format: .dateTime.month().day().hour().minute()) }
                }
            }
            .navigationTitle(addingFriend ? "Add friend" : (friend.isGroup ? "Group" : "Friend"))
            .navigationBarTitleDisplayMode(.inline)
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
