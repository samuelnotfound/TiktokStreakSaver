import Foundation
import WidgetKit

extension StreakStore {
    func remove(_ selected: FriendConfig) {
        guard !running, let friend = friends.first(where: { $0.id == selected.id }) else { return }
        if !friend.isGroup {
            let key = friend.tikTokID ?? "handle_" + friend.username.lowercased()
            SharedSettings.shared.setBool("excluded_streak_" + key, true)
        }
        readIssues.removeValue(forKey: friend.id)
        friends.removeAll { $0.id == friend.id }
        saveFriends()
        WidgetCenter.shared.reloadAllTimelines()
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
                    await AccountProfile.updatePhoto(avatar: account.avatar, id: account.id, session: session)
                    guard !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
                    photo = AccountProfile.photo
                }
            }
            guard let directory, directory.available else {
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
            if force { photoRevision += 1 }
            if skipped == 0 && unresolved.isEmpty && !directory.missingPhoto(in: friends) {
                nextImport = Date().addingTimeInterval(6 * 3600)
            }
            importStatus = ""
            if skipped > 0 { unresolved.append("\(skipped) conflicting or invalid account records. Check saved usernames.") }
        }
        await importTask?.value
    }
}
