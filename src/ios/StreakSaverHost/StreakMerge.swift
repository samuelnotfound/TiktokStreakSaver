import Foundation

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

extension StreakDirectory {
    func photoTargets(in saved: [FriendConfig]) -> [FriendConfig] {
        // Import can omit saved contacts. Warm those too, behind the newly imported rows.
        let ids = Set(friends.map(\.id))
        let rows = saved.filter { !$0.isGroup && ($0.tikTokID != nil || !$0.username.isEmpty) }
        return rows.filter { ids.contains($0.tikTokID ?? "") } +
            rows.filter { !ids.contains($0.tikTokID ?? "") }
    }

    func missingPhoto(in saved: [FriendConfig]) -> Bool {
        let ids = Set(saved.filter { !$0.isGroup }.compactMap { $0.tikTokID })
        return friends.contains { ids.contains($0.id) && ($0.avatar ?? "").isEmpty }
    }

    @discardableResult
    static func refreshCounts(_ entries: [Entry], in friends: inout [FriendConfig]) -> Set<String> {
        var refreshed = Set<String>()
        let byID = Dictionary(grouping: entries, by: { $0.id })
        for i in friends.indices where !friends[i].isGroup {
            guard let id = friends[i].tikTokID, let rows = byID[id], rows.count == 1 else { continue }
            let row = rows[0]
            guard row.days >= 0, row.end >= 0, row.active >= 0 else { continue }
            friends[i].activity = ChatSnapshot(importing: row, previous: friends[i].activity)
            refreshed.insert(friends[i].id)
        }
        return refreshed
    }

    func merge(into friends: inout [FriendConfig], skipped: inout Int, includeRemoved: Bool,
               excluded: (String) -> Bool, clear: (String) -> Void, renamed: (String) -> Void) -> Int {
        var updated = friends
        var count = 0
        for item in self.friends {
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
                    renamed("@\(old.username) changed their username to @\(item.username).")
                }
                updated[index].tikTokID = item.id
                updated[index].username = item.username
                if old.displayName.isEmpty { updated[index].displayName = item.name }
                if let image = item.avatar, !image.isEmpty { updated[index].avatar = image }
                updated[index].activity = ChatSnapshot(importing: item, previous: old.activity)
            } else {
                let keys = ["excluded_streak_" + item.id, "excluded_streak_handle_" + item.username.lowercased()]
                if includeRemoved {
                    for key in keys where excluded(key) { clear(key) }
                } else if keys.contains(where: { excluded($0) }) { continue }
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
        friends = updated
        return count
    }
}

// Discovery supplies the flame and deadlines, not a check of today's messages.
extension ChatSnapshot {
    init(importing item: StreakDirectory.Entry, previous: ChatSnapshot?) {
        savedDM = previous?.savedDM
        accepted = previous?.accepted
        restored = previous?.restored
        verifiedMine = previous?.verifiedMine
        completeDay = previous?.completeDay
        beforeToday = previous?.beforeToday
        historyDay = previous?.historyDay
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
