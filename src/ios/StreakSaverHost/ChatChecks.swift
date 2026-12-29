import Foundation
import WidgetKit

extension StreakStore {
    func checkActivity(force: Bool = false, refreshMessages: Bool = false, only: Set<String>? = nil) async {
        guard signedIn, !running, !checking else { return }
        checking = true
        defer { checking = false }
        guard let session = LoginSession.cookies else { return }
        let client = NativeSender(cookies: session)
        let pins = friends.filter { !$0.isGroup }.compactMap { $0.tikTokID }
        let counts = await client.counts(pins)
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
        if !counts.isEmpty {
            var updated = friends
            StreakDirectory.refreshCounts(counts, in: &updated)
            friends = updated
            saveFriends()
        }
        if only == nil { await importStreaks(force: force, includeRemoved: force, using: client) }
        var retryReader: NativeSender?
        for f in friends where only?.contains(f.id) ?? true {
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
            if !force, !refreshMessages, readIssues[f.id] == nil, let a = f.activity,
               f.isGroup || a.dayChecked || a.bothWroteToday,
               Calendar.current.isDateInToday(a.checked), Date().timeIntervalSince(a.checked) < 90 { continue }
            var match = await client.prepare(f, readOnly: true)
            // Try a fresh inbox once before publishing a transient lookup failure.
            // Keep the pinned friend ID and drop only the saved chat address.
            if f.retryActivity(after: match.status, peer: match.id, snapshot: match.activity) {
                guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
                if retryReader == nil { retryReader = NativeSender(cookies: session) }
                var lookup = f
                if let partial = match.activity { lookup.activity = partial }
                lookup.activity?.savedDM = nil
                if let retryReader {
                    let retry = await retryReader.prepare(lookup, readOnly: true)
                    if match.status != "ok" || !["network", "unavailable", "partial", "incomplete", "inbox"].contains(retry.status) {
                        match = retry
                    }
                }
            }
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
            if match.status == "login" { signedIn = false; SharedSettings.shared.setBool(SharedConstants.authRequiredKey, true); return }
            guard let i = friends.firstIndex(where: { $0.id == f.id && $0.username == f.username && $0.displayName == f.displayName && $0.tikTokID == f.tikTokID }) else { continue }
            guard match.status == "ok", let snapshot = match.activity else {
                readIssues[f.id] = activityFailure(match.status)
                if friends[i].discardInvalidDM(after: match.status) { saveFriends() }
                continue
            }
            if !f.isGroup {
                let matches = f.tikTokID.map { $0 == match.id } ?? (f.username.lowercased() == match.name.lowercased())
                guard matches, let peer = Int64(match.id), peer > 0 else {
                    readIssues[f.id] = failureMessage("mismatch")
                    continue
                }
                guard !friends.contains(where: { $0.id != f.id && !$0.isGroup &&
                    ($0.tikTokID == match.id || $0.username.lowercased() == match.name.lowercased()) }) else {
                    readIssues[f.id] = failureMessage("duplicate")
                    continue
                }
                if snapshot.savedDM != nil { friends[i].tikTokID = match.id }
            }
            readIssues.removeValue(forKey: f.id)
            friends[i].activity = snapshot
            if snapshot.wroteToday { friends[i].lastMessageSent = snapshot.mine }
            saveFriends()
        }
        WidgetCenter.shared.reloadAllTimelines()
    }

    func attemptRestore(_ f: FriendConfig, snapshot: ChatSnapshot, client: NativeSender) async -> String {
        guard !f.isGroup, let peer = f.tikTokID, let id = Int64(peer),
              snapshot.restoreDeadline != nil, (snapshot.remaining ?? 0) > 0 else { return "Not eligible" }
        let key = "restore_" + peer
        let end = Int64(snapshot.ended.timeIntervalSince1970)
        if SharedSettings.shared.getString(key) == String(end) { return "Already attempted. Check TikTok." }
        SharedSettings.shared.setString(key, String(end))
        let status = await client.restore(peer: id, end: end)
        if ["ineligible","network","login","account"].contains(status) { SharedSettings.shared.setString(key,"") }
        return status == "ok" ? "Streak restored" : "Restore not confirmed. Check TikTok."
    }

    func restore(_ friend: FriendConfig) async {
        guard !running, let session = LoginSession.cookies else { return }
        running = true
        defer { running = false }
        let client = NativeSender(cookies: session)
        let match = await client.prepare(friend)
        guard match.status == "ok", friend.tikTokID == match.id, let snapshot = match.activity,
              snapshot.ended == friend.activity?.ended, LoginSession.cookies == session else { notice = "Check this streak in TikTok."; return }
        notice = await attemptRestore(friend, snapshot: snapshot, client: client)
        if let fresh = await client.prepare(friend).activity, let i = friends.firstIndex(where: { $0.id == friend.id }) {
            friends[i].activity = fresh
            readIssues.removeValue(forKey: friend.id)
            saveFriends()
        }
    }
}
