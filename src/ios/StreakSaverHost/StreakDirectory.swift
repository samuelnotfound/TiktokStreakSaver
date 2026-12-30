import Combine
import UIKit
import WidgetKit

extension StreakStore {
    func remove(_ selected: FriendConfig) {
        guard !running, let friend = friends.first(where: { $0.id == selected.id }) else { return }
        if !friend.isGroup {
            if let id = friend.tikTokID { forgetPhoto(id) }
            let key = friend.tikTokID ?? "handle_" + friend.username.lowercased()
            SharedSettings.shared.setBool("excluded_streak_" + key, true)
        }
        nextProfileCheck.removeValue(forKey: friend.id)
        nextProfileCheck.removeValue(forKey: friend.id + ":expired")
        readIssues.removeValue(forKey: friend.id)
        friends.removeAll { $0.id == friend.id }
        saveFriends()
        WidgetCenter.shared.reloadAllTimelines()
    }

    // A directory page can have a valid account ID but no display information.
    func completeProfile(_ row: FriendConfig, replaceExpired: Bool = false) async {
        // A recent name lookup must not postpone the first retry of an expired photo.
        let key = replaceExpired ? row.id + ":expired" : row.id
        guard !row.isGroup, !row.username.isEmpty, signedIn,
              replaceExpired || row.displayName.isEmpty || AccountProfile.photoURL(row.avatar ?? "") == nil,
              (nextProfileCheck[key] ?? .distantPast) <= Date(),
              let session = LoginSession.cookies else { return }
        nextProfileCheck[key] = Date().addingTimeInterval(300)
        guard let profile = await NativeSender(cookies: session).profile(row.username, fallback: false),
              !Task.isCancelled, !running, signedIn, LoginSession.cookies == session,
              let index = friends.firstIndex(where: { $0.id == row.id && $0.username == row.username }),
              friends[index].matchStatus(peer: profile.id, name: profile.username, friends: friends) == "ok" else { return }
        var current = friends[index]
        current.tikTokID = profile.id
        if current.displayName.isEmpty { current.displayName = profile.name }
        if (replaceExpired && current.avatar == row.avatar || AccountProfile.photoURL(current.avatar ?? "") == nil),
           AccountProfile.photoURL(profile.avatar) != nil { current.avatar = profile.avatar }
        friends[index] = current
        saveFriends()
    }

    // Coalesce foreground refresh, sign-in and Shortcuts without blocking the UI.
    func importStreaks(force: Bool = false, includeRemoved: Bool = false, using existing: NativeSender? = nil) async {
        if let current = importTask {
            await current.value
            if !includeRemoved { return }
        }
        guard !running, signedIn, let session = LoginSession.cookies,
              force || Date() >= nextImport else { return }
        importTask = Task {
            importing = true
            defer { importing = false; importTask = nil }
            let client = existing ?? NativeSender(cookies: session)
            checkStage("Finding streaks on TikTok…")
            let directory = await client.directory()
            guard signedIn, LoginSession.cookies == session else { return }
            nextImport = Date().addingTimeInterval(300)
            if let account = directory?.account {
                AccountProfile.update(id: account.id, username: account.username,
                                      nickname: account.name, session: session)
                accountName = AccountProfile.name
                displayName = AccountProfile.displayName
                photo = AccountProfile.photo
                photoTask?.cancel()
                photoTask = Task {
                    let loaded = await AccountProfile.updatePhoto(avatar: account.avatar, id: account.id, session: session)
                    if !loaded, !Task.isCancelled, signedIn, LoginSession.cookies == session,
                       let fresh = await NativeSender(cookies: session).profile(account.username, fallback: false),
                       fresh.id == account.id {
                        _ = await AccountProfile.updatePhoto(avatar: fresh.avatar, id: account.id, session: session)
                    }
                    guard !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
                    photo = AccountProfile.photo
                }
            }
            guard let directory, directory.available else {
                preloadFriendPhotos()
                importStatus = "Couldn’t check your streaks. Your saved friends are unchanged."
                return
            }
            unresolved = []
            var skipped = directory.skipped - directory.missing.count
            for item in directory.missing {
                if item.reason == "username", let i = friends.firstIndex(where: { !$0.isGroup && $0.tikTokID == item.id }) {
                    let old = friends[i].activity
                    friends[i].activity = ChatSnapshot(importing: item, previous: old)
                    saveFriends()
                } else if includeRemoved || !SharedSettings.shared.getBool("excluded_streak_" + item.id) {
                    let reason = item.reason == "username" ? "Username unavailable. Try importing again." : "Conflicting account details."
                    unresolved.append("\(item.days) days · \(reason)")
                }
            }
            let settings = SharedSettings.shared
            var updated = friends
            _ = directory.merge(into: &updated, skipped: &skipped, includeRemoved: includeRemoved,
                                        excluded: { settings.getBool($0) }, clear: { settings.setBool($0, false) },
                                        renamed: { notice = $0 })
            if !directory.friends.isEmpty {
                friends = updated
                saveFriends()
                WidgetCenter.shared.reloadAllTimelines()
            }
            if force { nextProfileCheck.removeAll(); photoRevision += 1 }
            if skipped == 0 && unresolved.isEmpty && !directory.missingPhoto(in: friends) {
                nextImport = Date().addingTimeInterval(6 * 3600)
            }
            // Images should neither block the first chat check nor keep the spinner up.
            preloadFriendPhotos(directory)
            importStatus = ""
            if skipped > 0 { unresolved.append("\(skipped) conflicting or invalid account records. Check saved usernames.") }
        }
        await importTask?.value
    }

    // Import also runs from Home, where no friend rows exist to start image downloads.
    func preloadFriendPhotos(_ directory: StreakDirectory? = nil) {
        let targets = directory?.photoTargets(in: friends) ?? friends.filter { !$0.isGroup }
        photoPreload?.cancel()
        photoPreload = Task { await loadImportedPhotos(targets) }
    }

    private func loadImportedPhotos(_ targets: [FriendConfig]) async {
        guard !targets.isEmpty else { return }
        let revision = photoRevision
        await withTaskGroup(of: Void.self) { group in
            for (index, row) in targets.enumerated() {
                if index >= 4 { _ = await group.next() }
                guard signedIn, revision == photoRevision, !Task.isCancelled else {
                    group.cancelAll()
                    return
                }
                group.addTask { await self.loadFriendPhoto(row) }
            }
        }
    }

    // An on-screen row can join a preload or start fetching immediately.
    func loadFriendPhoto(_ row: FriendConfig) async {
        guard !row.isGroup, signedIn, !Task.isCancelled else { return }
        let key = [row.id, row.tikTokID ?? "", row.username, row.avatar ?? "", String(photoRevision)]
        if let task = photoLoads[key] {
            await task.value
            return
        }
        let task = Task { await fetchFriendPhoto(row) }
        photoLoads[key] = task
        await task.value
        photoLoads[key] = nil
    }

    private func fetchFriendPhoto(_ row: FriendConfig) async {
        guard signedIn, !Task.isCancelled else { return }
        let revision = photoRevision
        if row.tikTokID == nil {
            await completeProfile(row)
        }
        guard let friend = friends.first(where: { $0.id == row.id }),
              revision == photoRevision else { return }
        guard !friend.isGroup, let id = friend.tikTokID, !id.isEmpty else { return }
        let key = id as NSString
        @MainActor func stillCurrent() -> Bool {
            !Task.isCancelled && self.signedIn && revision == self.photoRevision &&
            self.friends.contains { $0.id == friend.id && $0.tikTokID == id && $0.avatar == friend.avatar }
        }
        if self.friendPhotos.object(forKey: key) == nil, let image = await self.savedPhoto(id) {
            guard stillCurrent() else { return }
            if self.friendPhotos.object(forKey: key) == nil {
                let saved = FriendPhoto(image: image, id: id, url: nil, revision: revision)
                self.friendPhotos.setObject(saved, forKey: key, cost: Int(image.size.width * image.size.height) * 4)
                photoUpdates.send(saved)
            }
        }
        guard stillCurrent() else { return }
        if AccountProfile.photoURL(friend.avatar ?? "") == nil {
            await completeProfile(friend)
        } else if friend.displayName.isEmpty {
            // The profile name can arrive separately from an already usable photo URL.
            Task { await completeProfile(friend) }
        }
        guard let current = friends.first(where: { $0.id == friend.id && $0.tikTokID == id }),
              let url = AccountProfile.photoURL(current.avatar ?? ""), !Task.isCancelled,
              revision == photoRevision, signedIn else { return }
        if let cached = self.friendPhotos.object(forKey: key), cached.url == url, cached.revision == revision {
            return
        }
        let request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        for attempt in 0...1 {
            if attempt == 1 { try? await Task.sleep(for: .milliseconds(500)) }
            guard !Task.isCancelled, self.signedIn else { return }
            guard let (bytes, response) = try? await Self.images.data(for: request),
                  (response as? HTTPURLResponse)?.statusCode == 200,
                  bytes.count < 4_194_304, let photo = UIImage(data: bytes) else { continue }
            guard !Task.isCancelled, self.signedIn else { return }
            let thumbnail = photo.preparingThumbnail(of: CGSize(width: 144, height: 144)) ?? photo
            guard revision == photoRevision,
                  friends.contains(where: { $0.id == friend.id && $0.tikTokID == id && $0.avatar == current.avatar }) else { return }
            let files = self.photoFiles
            self.photoQueue.async {
                if let bytes = thumbnail.jpegData(compressionQuality: 0.88) { files.write(id, data: bytes) }
            }
            let fresh = FriendPhoto(image: thumbnail, id: id, url: url, revision: revision)
            self.friendPhotos.setObject(fresh, forKey: key, cost: Int(thumbnail.size.width * thumbnail.size.height) * 4)
            photoUpdates.send(fresh)
            return
        }
        if !Task.isCancelled, self.signedIn, revision == photoRevision {
            // A signed CDN link can expire while the account ID stays valid.
            await completeProfile(current, replaceExpired: true)
            if let fresh = friends.first(where: { $0.id == current.id && $0.tikTokID == id }),
               fresh.avatar != current.avatar, signedIn, revision == photoRevision {
                await loadFriendPhoto(fresh)
                return
            }
            self.nextImport = min(self.nextImport, Date().addingTimeInterval(300))
        }
    }

    private static let images: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpShouldSetCookies = false
        c.httpCookieStorage = nil
        c.timeoutIntervalForRequest = 6
        c.timeoutIntervalForResource = 8
        c.httpMaximumConnectionsPerHost = 4
        return URLSession(configuration: c)
    }()
}
