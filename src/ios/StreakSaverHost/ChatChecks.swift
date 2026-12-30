import Combine
import Foundation
import WidgetKit

extension StreakStore {
    // An in-flight check or restore calls this again when it finishes.
    func checkDayChange() {
        guard signedIn, activityDay != Calendar.current.startOfDay(for: Date()) else { return }
        objectWillChange.send()
        guard !running, !checking else { return }
        Task { await checkActivity() }
    }

    func checkActivity(_ scope: RefreshScope = .automatic, silent: Bool = false) async {
        let force = scope == .importStreaks
        guard signedIn, !running else { return }
        let foreground = !silent && (force || firstLoad || scope == .sentToday)
        if foreground {
            guard foregroundCheck == nil else { return }
            firstLoad = false
            foregroundCheck = force ? "Importing streaks…" : "Updating streaks…"
        }
        defer { if foreground { foregroundCheck = nil } }
        while let current = activityTask {
            guard scope != .automatic else { return }
            let coversPull = pulling && scope == .streaks && checkingAll && Calendar.current.isDateInToday(activityDay)
            await current.value
            if coversPull || Task.isCancelled { return }
        }
        guard signedIn, !running, !checking else { return }
        let today = Calendar.current.startOfDay(for: Date())
        let newDay = today != activityDay
        activityDay = today
        if newDay { progress = "" }
        checking = true
        checkingAll = scope.activityID == nil
        let task = Task {
            await readActivity(scope)
            activityTask = nil
            checkingAll = false
            checking = false
            checkDayChange()
        }
        activityTask = task
        await task.value
    }

    func updateCounts(_ counts: [StreakDirectory.Entry]) {
        guard !counts.isEmpty else { return }
        var updated = friends
        StreakDirectory.refreshCounts(counts, in: &updated)
        friends = updated
        saveFriends()
    }

    private func readActivity(_ scope: RefreshScope) async {
        guard let session = LoginSession.cookies else { return }
        let client = NativeSender(cookies: session)
        // Discovery and counts use the same Rust snapshot. Include newly imported IDs.
        if scope == .automatic || scope == .importStreaks {
            let force = scope == .importStreaks
            await importStreaks(force: force, includeRemoved: force, using: client)
        }
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
        let pins = friends.filter { !$0.isGroup && (scope.activityID == nil || scope.activityID == $0.id) }.compactMap { $0.tikTokID }
        checkStage("Checking streaks…")
        let counts = await client.counts(pins)
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
        updateCounts(counts)
        let targets = friends.filter { scope.needsHistory($0) }
        for (index, friend) in targets.enumerated() {
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session,
                  Calendar.current.isDateInToday(activityDay) else { return }
            checkStage("Checking sent messages · \(index + 1) of \(targets.count)")
            await readChat(friend, client: client, session: session)
        }
        if scope == .sentToday, !Task.isCancelled, signedIn, LoginSession.cookies == session,
           Calendar.current.isDateInToday(activityDay) {
            let incomplete = friends.filter { scope.needsHistory($0) &&
                ($0.activity?.dayChecked != true || readIssues[$0.id] != nil) }.count
            progress = incomplete == 0 ? "Messages checked at " + Date().activityTime
                : "Couldn’t verify \(incomplete) " + (incomplete == 1 ? "chat" : "chats")
        }
    }

    private func readChat(_ f: FriendConfig, client: NativeSender, session: String) async {
        var match = await client.prepare(f, for: .activity)
        // Try a fresh inbox once before publishing a transient lookup failure.
        // Keep the pinned friend ID and drop only the saved chat address.
        if f.retryActivity(after: match.status, peer: match.id, snapshot: match.activity) {
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
            let retryReader = NativeSender(cookies: session)
            var lookup = f
            if let partial = match.activity { lookup.activity = partial }
            lookup.activity?.savedDM = nil
            let retry = await retryReader.prepare(lookup, for: .activity)
            if match.status != "ok" || !["network", "unavailable", "partial", "incomplete", "inbox"].contains(retry.status) {
                match = retry
            }
        }
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session,
              Calendar.current.isDateInToday(activityDay) else { return }
        if match.status == "login" { signedIn = false; SharedSettings.shared.setBool(SharedConstants.authRequiredKey, true); return }
        guard let i = friends.firstIndex(where: { $0.id == f.id && $0.username == f.username && (!$0.isGroup || $0.displayName == f.displayName) && $0.tikTokID == f.tikTokID }) else { return }
        guard match.status == "ok", let snapshot = match.activity else {
            readIssues[f.id] = activityFailure(match.status)
            if friends[i].discardInvalidDM(after: match.status) { saveFriends() }
            return
        }
        if !f.isGroup {
            let status = f.matchStatus(peer: match.id, name: match.name, friends: friends)
            guard status == "ok" else {
                readIssues[f.id] = failureMessage(status)
                return
            }
            if snapshot.savedDM != nil { friends[i].tikTokID = match.id }
        }
        readIssues.removeValue(forKey: f.id)
        friends[i].applyActivity(snapshot)
        saveFriends()
    }

    func attemptRestore(_ f: FriendConfig, snapshot: ChatSnapshot, client: NativeSender) async -> (message: String, restored: Bool) {
        guard !f.isGroup, let peer = f.tikTokID, let id = Int64(peer),
              snapshot.restoreDeadline != nil, (snapshot.remaining ?? 0) > 0 else { return ("Not eligible", false) }
        let key = "restore_" + peer
        let end = Int64(snapshot.ended.timeIntervalSince1970)
        if SharedSettings.shared.getString(key) == String(end) { return ("Already attempted. Check TikTok.", false) }
        SharedSettings.shared.setString(key, String(end))
        let session = LoginSession.cookies
        let status = await client.restore(peer: id, end: end)
        if status == "ok", signedIn, session != nil, LoginSession.cookies == session,
           let index = friends.firstIndex(where: { $0.id == f.id && $0.tikTokID == peer }) {
            if friends[index].activity == nil { friends[index].activity = snapshot }
            friends[index].activity?.restored = Date()
            saveFriends()
        }
        if ["ineligible","network","login","account","incomplete"].contains(status) { SharedSettings.shared.setString(key,"") }
        return (restoreOutcome(status), status == "ok")
    }

    func restore(_ friend: FriendConfig) async -> String {
        guard !running, !checking, !importing else { return "A check is in progress. Please try again when it finishes." }
        guard signedIn, let session = LoginSession.cookies else { return "Log in to TikTok again." }
        running = true
        restoreProgress = "Checking eligibility with TikTok…"
        defer { restoreProgress = nil; running = false; checkDayChange() }
        let client = NativeSender(cookies: session)
        let match = await client.prepare(friend, for: .restore)
        guard match.status == "ok", friend.tikTokID == match.id, let snapshot = match.activity,
              snapshot.ended == friend.activity?.ended, LoginSession.cookies == session else {
            return "Couldn’t verify this streak. No restore was requested."
        }
        restoreProgress = "Requesting the restore and waiting for TikTok to confirm…"
        let (result, _) = await attemptRestore(friend, snapshot: snapshot, client: client)
        guard signedIn, LoginSession.cookies == session else { return result }
        restoreProgress = "Updating the streak and remaining restores…"
        let target = friends.first(where: { $0.id == friend.id }) ?? friend
        let updated = await client.prepare(target, for: .restore)
        if signedIn, LoginSession.cookies == session, updated.status == "ok", updated.id == match.id,
           let fresh = updated.activity, let i = friends.firstIndex(where: { $0.id == friend.id && $0.tikTokID == match.id }) {
            friends[i].applyActivity(fresh)
            readIssues.removeValue(forKey: friend.id)
            saveFriends()
        }
        return result
    }
}
