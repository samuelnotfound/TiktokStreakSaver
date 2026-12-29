import SwiftUI

struct FriendLabel: View {
    @EnvironmentObject private var store: StreakStore
    let friend: FriendConfig
    var showUsername = false
    @State private var loaded: FriendPhoto?
    private var image: UIImage? {
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return nil }
        // SwiftUI recreates rows on tab changes. Read the cache in the first frame.
        if let loaded, loaded.id == id { return loaded.image }
        return store.friendPhotos.object(forKey: id as NSString)?.image
    }
    var body: some View {
        HStack(spacing: 12) {
            let name = showUsername && friend.displayName.isEmpty ? friend.target : friend.listName
            ZStack {
                Circle().fill(Color.streak.opacity(0.12))
                if let image { Image(uiImage: image).resizable().scaledToFill() }
                else if friend.isGroup { Image(systemName: "person.2.fill").foregroundStyle(Color.streak) }
                else { Text(name.prefix(1).uppercased()).font(.headline).foregroundStyle(Color.streak) }
            }.frame(width: 44, height: 44).clipShape(Circle())
                .task(id: [friend.id, friend.tikTokID ?? "", friend.avatar ?? "", friend.username, String(store.photoRevision)]) {
                    await loadPhoto()
                }
                .task(id: [friend.id, friend.username, String(store.photoRevision)]) {
                    await store.completeProfile(friend)
                }
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(name).font(.headline).lineLimit(1)
                    if let action = friend.todayAction {
                        Image(systemName: "checkmark.circle.fill").font(.subheadline)
                            .foregroundStyle(.green).fixedSize().accessibilityLabel(Text(action))
                    }
                }
                if showUsername {
                    if !friend.isGroup && !friend.displayName.isEmpty {
                        Text(friend.target).font(.subheadline).foregroundStyle(.secondary)
                    }
                } else if let label = friend.restoreLabel {
                    Text(label).font(.subheadline).foregroundStyle(.secondary)
                }
            }
            if friend.live, let a = friend.activity {
                if !showUsername { Spacer(minLength: 4) }
                HStack(spacing: 3) {
                    let rgb = flameRGB(days: a.days, fading: friend.fading)
                    Image(systemName: "flame.fill")
                        .foregroundStyle(Color(red: Double(rgb >> 16) / 255,
                                               green: Double((rgb >> 8) & 255) / 255,
                                               blue: Double(rgb & 255) / 255))
                        .accessibilityLabel(friend.fading ? "Fading streak" : "Active streak")
                    Text(String(a.days)).font(.subheadline.bold()).monospacedDigit()
                }.fixedSize()
            }
        }
    }
    @MainActor private func loadPhoto() async {
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return }
        let key = id as NSString
        let revision = store.photoRevision
        @MainActor func stillCurrent() -> Bool {
            !Task.isCancelled && store.signedIn && revision == store.photoRevision &&
            store.friends.contains { $0.id == friend.id && $0.tikTokID == id && $0.avatar == friend.avatar }
        }
        if store.friendPhotos.object(forKey: key) == nil, let image = await store.savedPhoto(id) {
            guard stillCurrent() else { return }
            if store.friendPhotos.object(forKey: key) == nil {
                let saved = FriendPhoto(image: image, id: id, url: nil, revision: revision)
                store.friendPhotos.setObject(saved, forKey: key, cost: Int(image.size.width * image.size.height) * 4)
                loaded = saved
            }
        }
        guard stillCurrent(), let url = AccountProfile.photoURL(friend.avatar ?? "") else { return }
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
            guard stillCurrent() else { return }
            let files = store.photoFiles
            store.photoQueue.async {
                if let bytes = thumbnail.jpegData(compressionQuality: 0.88) { files.write(id, data: bytes) }
            }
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
    @State private var reviewImport = false
    var body: some View {
        List {
            if store.friends.isEmpty && !store.importing {
                ContentUnavailableView("Add a chat", systemImage: "person.badge.plus", description: Text("Tap + to add a friend or group, or import from TikTok."))
            }
            Section {
                ForEach(store.friends) { f in
                    Button { editing = f } label: {
                        FriendLabel(friend: f)
                            .foregroundStyle(f.isEnabled ? Color.primary : Color.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Show activity and edit chat")
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        // The destructive action belongs to the confirmation, not the swipe.
                        Button { removing = f } label: { Label("Delete", systemImage: "trash") }
                            .tint(.red).disabled(store.running || store.importing)
                    }
                }
            }
        }
        .navigationTitle("Friends")
        .refreshable { await store.refreshFromPull() }
        .onDisappear { removing = nil }
        .task {
            while !Task.isCancelled {
                await store.checkActivity()
                do { try await Task.sleep(for: .seconds(90)) } catch { return }
            }
        }
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu {
                    Button("Add friend", systemImage: "person.badge.plus") { editing = FriendConfig(group: false) }
                    Button("Add group", systemImage: "person.2") { editing = FriendConfig(group: true) }
                    Button("Import from TikTok", systemImage: "arrow.down.circle") {
                        Task { await store.checkActivity(force: true) }
                    }.disabled(store.importing || store.checking)
                    if !store.importStatus.isEmpty || !store.unresolved.isEmpty {
                        Button("Review missing streaks", systemImage: "info.circle") { reviewImport = true }
                    }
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
        .alert("Streaks to check", isPresented: $reviewImport) {
            Button("Done", role: .cancel) {}
        } message: {
            Text(([store.importStatus] + store.unresolved).filter { !$0.isEmpty }.joined(separator: "\n"))
        }
    }
}

private struct EditFriend: View {
    @EnvironmentObject private var store: StreakStore
    @Environment(\.dismiss) private var dismiss
    @State var friend: FriendConfig
    @State private var restoring = false
    @State private var lookingUp = false
    @State private var lookupError: String?
    @State private var canSaveWithoutProfile = false
    @State private var restoreResult: String?
    private var saved: FriendConfig? { store.friends.first { $0.id == friend.id } }
    private var addingFriend: Bool { !friend.isGroup && saved == nil }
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
    @MainActor private func save(lookup: Bool = true) async {
        guard valid, !store.running, !lookingUp else { return }
        let adding = addingFriend
        var profile: NativeSender.Profile?
        canSaveWithoutProfile = false
        if adding && lookup {
            guard let session = LoginSession.cookies else { lookupError = "Sign in to TikTok again."; return }
            lookingUp = true
            profile = await NativeSender(cookies: session).profile(name, fallback: true)
            lookingUp = false
            guard !Task.isCancelled, store.signedIn, LoginSession.cookies == session else { return }
            guard !store.running, valid else { lookupError = "The list changed. Check Friends before adding this username."; return }
            guard let profile else {
                canSaveWithoutProfile = true
                lookupError = "TikTok didn’t return a matching profile. Try again or save the username for later verification."
                return
            }
            if store.friends.contains(where: { !$0.isGroup && $0.tikTokID == profile.id }) {
                lookupError = "This account is already in Friends."
                return
            }
        }
        var value = saved ?? friend
        let changed = value.changeTarget(friend.isGroup ? display : name)
        if changed { store.readIssues.removeValue(forKey: value.id) }
        value.displayName = changed && !friend.isGroup && display == saved?.displayName ? "" : display
        value.isEnabled = friend.isEnabled
        if let profile {
            value.tikTokID = profile.id
            value.displayName = profile.name
            value.avatar = profile.avatar
        }
        if let i = store.friends.firstIndex(where: { $0.id == friend.id }) {
            store.friends[i] = value
        } else { store.friends.append(value) }
        store.saveFriends()
        dismiss()
        if adding {
            await store.checkActivity(refreshMessages: true, only: [value.id], silent: true)
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if !friend.isGroup {
                        if let saved, saved.tikTokID != nil {
                            LabeledContent("Username", value: saved.target)
                                .textSelection(.enabled)
                        } else {
                            TextField("Username", text: $friend.username)
                                .textInputAutocapitalization(.never).autocorrectionDisabled()
                        }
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
                if lookingUp {
                    HStack(spacing: 10) { ProgressView(); Text("Looking up @\(name)…") }
                }
                if let saved, (!store.skipHistory && (!saved.detailStatus.isEmpty || store.readIssues[saved.id] != nil)) || saved.lastOutgoing != nil || saved.restoredToday != nil || saved.activity?.restoreDeadline != nil {
                    Section("Activity") {
                        let issue = store.skipHistory ? nil : store.readIssues[saved.id]
                        let status = store.skipHistory ? "" : saved.detailStatus
                        if !store.skipHistory, let reply = saved.replyToday {
                            LabeledContent("Last from them", value: reply.activityTime)
                        } else if !status.isEmpty && (issue == nil || saved.sentToday || saved.activity?.activeToday == true || saved.activity?.restoreDeadline != nil) {
                            Text(status)
                        }
                        if let date = saved.restoredToday {
                            LabeledContent("Streak restored", value: date.activityTime)
                        }
                        if let last = saved.lastOutgoing {
                            LabeledContent("Last from you", value: last.activityTime)
                        }
                        if let issue { Text(issue).font(.footnote).foregroundStyle(.secondary) }
                        if !saved.isGroup, saved.activity?.restoreDeadline != nil,
                           (saved.activity?.remaining ?? 0) > 0, saved.tikTokID != nil {
                            Button("Restore streak") { restoring = true }
                                .disabled(store.running || store.checking || store.importing)
                                .alert("Use one restore for \(saved.target)?", isPresented: $restoring) {
                                    Button("Cancel", role: .cancel) {}
                                    Button("Use restore") {
                                        Task { restoreResult = await store.restore(saved) }
                                    }
                                } message: {
                                    Text("This uses one of your limited TikTok restores.")
                                }
                        }
                    }
                }
            }
            .navigationTitle(saved?.listName ?? (friend.isGroup ? "Add group" : "Add friend"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { Task { await save() } }
                        .disabled(!valid || store.running || lookingUp)
                }
            }
        }
        .disabled(store.restoreProgress != nil || lookingUp)
        .interactiveDismissDisabled(store.restoreProgress != nil || lookingUp)
        .alert("Add friend", isPresented: Binding(get: { lookupError != nil }, set: { if !$0 { lookupError = nil } })) {
            Button("Cancel", role: .cancel) {}
            if canSaveWithoutProfile {
                Button("Add by username") { Task { await save(lookup: false) } }
            }
        } message: { Text(lookupError ?? "") }
        .overlay {
            if let stage = store.restoreProgress {
                ZStack {
                    Color.black.opacity(0.2).ignoresSafeArea()
                    VStack(spacing: 12) {
                        ProgressView().controlSize(.large).tint(.streak)
                        Text("Restoring streak with \(friend.target)").font(.headline)
                        Text(stage).font(.subheadline).foregroundStyle(.secondary)
                    }
                    .multilineTextAlignment(.center)
                    .padding(24).frame(maxWidth: 340)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 24))
                    .padding().accessibilityElement(children: .combine)
                }
            }
        }
        .alert("Streak with \(friend.target)", isPresented: Binding(
            get: { restoreResult != nil }, set: { if !$0 { restoreResult = nil } }
        )) { Button("Done", role: .cancel) {} } message: { Text(restoreResult ?? "") }
        .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
    }
}
