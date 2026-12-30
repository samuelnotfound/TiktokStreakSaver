import SwiftUI

struct FriendLabel: View {
    @EnvironmentObject private var store: StreakStore
    let friend: FriendConfig
    var showUsername = false
    @State private var displayedPhoto: FriendPhoto?
    private var image: UIImage? {
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return nil }
        if let displayedPhoto, displayedPhoto.id == id { return displayedPhoto.image }
        // Use the memory cache on the first frame after changing tabs.
        return store.friendPhotos.object(forKey: id as NSString)?.image
    }
    var body: some View {
        HStack(spacing: 12) {
            let name = showUsername && friend.displayName.isEmpty ? friend.target : friend.listName
            ZStack {
                Circle().fill(Color.streak.opacity(0.12))
                if let image { Image(uiImage: image).resizable().scaledToFill() }
                else if friend.isGroup { Image(systemName: "person.2.fill").foregroundStyle(Color.streak) }
                else { Text(friend.photoInitial).font(.headline).foregroundStyle(Color.streak) }
            }.frame(width: 44, height: 44).clipShape(Circle())
                .onReceive(store.photoUpdates) { photo in
                    if photo.id == friend.tikTokID && photo.revision == store.photoRevision {
                        displayedPhoto = photo
                    }
                }
                .task(id: [friend.id, friend.tikTokID ?? "", friend.avatar ?? "", friend.username,
                           String(store.photoRevision)]) {
                    await store.loadFriendPhoto(friend)
                    guard !Task.isCancelled, let id = friend.tikTokID,
                          let photo = store.friendPhotos.object(forKey: id as NSString) else { return }
                    displayedPhoto = photo
                }
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(name).font(.headline).lineLimit(1)
                    if !friend.isEnabled {
                        Image(systemName: "exclamationmark.circle.fill").font(.subheadline)
                            .foregroundStyle(.yellow).fixedSize().accessibilityLabel("Disabled for runs")
                    }
                }
                if showUsername {
                    if !friend.isGroup && !friend.displayName.isEmpty {
                        Text(friend.target).font(.subheadline).foregroundStyle(.secondary)
                    }
                } else {
                    let labels = [friend.todayLabel, friend.restoreLabel].compactMap { $0 }
                    if !labels.isEmpty {
                        Text(labels.joined(separator: " · ")).font(.footnote).foregroundStyle(.secondary)
                    }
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
}

struct FriendsView: View {
    @EnvironmentObject private var store: StreakStore
    @State private var editing: FriendConfig?
    @State private var pendingRemoval: String?
    @State private var removing: FriendConfig?
    @State private var reviewImport = false
    var body: some View {
        let sections = Dictionary(grouping: store.friends, by: \.friendSection)
        List {
            if store.friends.isEmpty {
                ContentUnavailableView("Add a chat", systemImage: "person.badge.plus", description: Text("Tap + to add a friend or group, or import from TikTok."))
                    .opacity(store.importing ? 0 : 1)
                    .background(RefreshCaption(status: store.pullStatus, bottomGap: 14))
            }
            ForEach(FriendSection.allCases, id: \.self) { section in
                if let rows = sections[section] {
                    Section {
                        ForEach(rows) { f in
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
                                Button { pendingRemoval = f.id } label: { Label("Delete", systemImage: "trash") }
                                    .tint(.red).disabled(store.running || store.importing)
                            }
                        }
                    } header: {
                        Text(section.rawValue).textCase(nil)
                            .background(RefreshCaption(status: store.pullStatus, bottomGap: 14))
                    }
                }
            }
        }
        .navigationTitle("Friends")
        .refreshable { await store.refreshFromPull() }
        // Let the native swipe retract before presenting an alert above the list.
        .task(id: pendingRemoval) {
            guard let id = pendingRemoval else { return }
            if !UIAccessibility.isReduceMotionEnabled {
                do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
            }
            guard !Task.isCancelled, pendingRemoval == id else { return }
            pendingRemoval = nil
            if !store.running && !store.importing {
                removing = store.friends.first { $0.id == id }
            }
        }
        .onDisappear { pendingRemoval = nil; removing = nil }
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
                store.remove(friend)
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
    @State private var readingActivity = false
    @State private var lookingUp = false
    @State private var lookupError: String?
    @State private var canSaveWithoutProfile = false
    @State private var restoreResult: String?
    private var saved: FriendConfig? { store.friends.first { $0.id == friend.id } }
    private func onDemand(_ value: FriendConfig) -> Bool {
        !store.skipHistory && !value.activeStreak && (!value.isEnabled || value.isGroup)
    }
    private func hasActivity(_ value: FriendConfig) -> Bool {
        if value.restoredToday != nil { return true }
        guard !value.activeStreak else { return false }
        return onDemand(value) || value.lastOutgoing != nil || value.activity?.restoreDeadline != nil ||
            (!store.skipHistory && (!value.detailStatus.isEmpty || store.readIssues[value.id] != nil))
    }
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
                if let saved, hasActivity(saved) {
                    Section("Activity") {
                        let showHistory = !store.skipHistory && !saved.activeStreak
                        let issue = showHistory ? store.readIssues[saved.id] : nil
                        let status = showHistory ? saved.detailStatus : ""
                        if showHistory, let reply = saved.replyToday {
                            LabeledContent("Last from them", value: reply.activityTime)
                        } else if !status.isEmpty && (issue == nil || saved.sentToday || saved.activity?.activeToday == true || saved.activity?.restoreDeadline != nil) {
                            Text(status)
                        }
                        if let date = saved.restoredToday {
                            LabeledContent("Streak restored", value: date.activityTime)
                        }
                        if !saved.activeStreak, let last = saved.lastOutgoing {
                            LabeledContent("Last from you", value: last.activityTime)
                        }
                        if let issue { Text(issue).font(.footnote).foregroundStyle(.secondary) }
                        if onDemand(saved) {
                            Button(readingActivity ? "Checking activity…" : "Refresh activity") {
                                readingActivity = true
                                Task {
                                    defer { readingActivity = false }
                                    await store.checkActivity(refreshMessages: true, only: [saved.id], silent: true)
                                }
                            }.disabled(readingActivity || store.checking || store.running || store.importing)
                        }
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
