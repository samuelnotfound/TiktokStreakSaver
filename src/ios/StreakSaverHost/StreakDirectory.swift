import Foundation
import WidgetKit

struct StreakDirectory: Decodable {
    struct Account: Decodable {
        let id, username, name, avatar: String
    }
    struct Entry: Decodable {
        let id, username, name: String
        let remaining: Int?
        let avatar, reason: String?
        let days: Int
        let active, end, until: Int64
    }
    let account: Account?
    let available: Bool
    let friends: [Entry]
    let skipped: Int
    let missing: [Entry]
}

extension StreakStore {
    func remove(_ friend: FriendConfig) {
        if !friend.isGroup {
            let key = friend.tikTokID ?? "handle_" + friend.username.lowercased()
            SharedSettings.shared.setBool("excluded_streak_" + key, true)
        }
        friends.removeAll { $0.id == friend.id }
        saveFriends()
    }

    // Coalesce foreground refresh, sign-in and Shortcuts without blocking the UI.
    func importStreaks(force: Bool = false) async {
        if let current = importTask { await current.value; return }
        guard !running, signedIn, let session = LoginSession.cookies,
              force || Date() >= nextImport else { return }
        importTask = Task {
            importing = true
            defer { importing = false; importTask = nil }
            let client = NativeSender(cookies: session)
            let directory = await client.directory()
            guard signedIn, LoginSession.cookies == session else { return }
            nextImport = Date().addingTimeInterval(300)
            if let account = directory?.account {
                await AccountProfile.update(username: account.username, nickname: account.name,
                                            avatar: account.avatar, session: session)
                guard signedIn, LoginSession.cookies == session else { return }
                accountName = AccountProfile.name
                displayName = AccountProfile.displayName
                photo = AccountProfile.photo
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
                } else if !SharedSettings.shared.getBool("excluded_streak_" + item.id) {
                    let reason = item.reason == "username" ? "Username unavailable. Try importing again." : "Conflicting account details."
                    unresolved.append("\(item.days) days · \(reason)")
                }
            }
            let count = merge(directory.friends, skipped: &skipped)
            if skipped == 0 && unresolved.isEmpty { nextImport = Date().addingTimeInterval(6 * 3600) }
            importStatus = count == 0 ? "No new streaks" : "Added \(count) \(count == 1 ? "friend" : "friends")"
            if skipped > 0 { unresolved.append("\(skipped) conflicting or invalid account records. Check saved usernames.") }
        }
        await importTask?.value
    }

    private func merge(_ entries: [StreakDirectory.Entry], skipped: inout Int) -> Int {
        let settings = SharedSettings.shared
        var updated = friends
        var count = 0
        for item in entries {
            guard item.end > Int64(Date().timeIntervalSince1970) else { continue }
            let matches = updated.indices.filter { i in
                let friend = updated[i]
                return !friend.isGroup && (friend.tikTokID == item.id ||
                    friend.username.lowercased() == item.username.lowercased())
            }
            if matches.count > 1 { skipped += 1; continue }
            if let index = matches.first {
                let old = updated[index]
                if let id = old.tikTokID, id != item.id { skipped += 1; continue }
                if old.tikTokID != nil && old.username.lowercased() != item.username.lowercased() {
                    notice = "@\(old.username) changed their username to @\(item.username)."
                }
                updated[index].tikTokID = item.id
                updated[index].username = item.username
                if old.displayName.isEmpty { updated[index].displayName = item.name }
                if let image = item.avatar, !image.isEmpty { updated[index].avatar = image }
                updated[index].activity = ChatSnapshot(importing: item, previous: old.activity)
            } else {
                guard !settings.getBool("excluded_streak_" + item.id),
                      !settings.getBool("excluded_streak_handle_" + item.username.lowercased()) else { continue }
                var friend = FriendConfig(group: false)
                friend.avatar = item.avatar
                friend.tikTokID = item.id
                friend.username = item.username
                friend.displayName = item.name
                friend.activity = ChatSnapshot(importing: item, previous: nil)
                friend.isEnabled = true
                updated.append(friend)
                count += 1
            }
        }
        if !entries.isEmpty {
            friends = updated
            saveFriends()
            WidgetCenter.shared.reloadAllTimelines()
        }
        return count
    }
}

// Discovery supplies the flame and deadlines, not a check of today's messages.
private extension ChatSnapshot {
    init(importing item: StreakDirectory.Entry, previous: ChatSnapshot?) {
        let epoch = Date(timeIntervalSince1970: 0)
        mine = previous?.mine ?? epoch
        theirs = previous?.theirs ?? epoch
        last = previous?.last ?? epoch
        checked = previous?.checked ?? epoch
        remaining = item.remaining
        days = item.days
        activeBefore = Date(timeIntervalSince1970: TimeInterval(item.active))
        ended = Date(timeIntervalSince1970: TimeInterval(item.end))
        restoreUntil = Date(timeIntervalSince1970: TimeInterval(item.until))
    }
}
