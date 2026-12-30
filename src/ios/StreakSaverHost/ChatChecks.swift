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

    func checkActivity(force: Bool = false, refreshMessages: Bool = false, only: Set<String>? = nil, silent: Bool = false) async {
        guard signedIn, !running else { return }
        let foreground = !silent && (force || refreshMessages || firstLoad)
        if foreground {
            guard foregroundCheck == nil else { return }
            firstLoad = false
            foregroundCheck = force ? "Importing streaks…" : "Updating streaks…"
        }
        defer { if foreground { foregroundCheck = nil } }
        if let current = activityTask {
            guard refreshMessages || force else { return }
            let coversPull = pulling && !force && only == nil && checkingAll && Calendar.current.isDateInToday(activityDay)
            await current.value
            if coversPull { return }
            if let next = activityTask {
                await next.value
                if !force { return }
            }
        }
        guard signedIn, !running, !checking else { return }
        let today = Calendar.current.startOfDay(for: Date())
        let newDay = today != activityDay
        activityDay = today
        if newDay { progress = "" }
        checking = true
        checkingAll = only == nil || newDay
        let task = Task {
            await readActivity(force: force, refreshMessages: refreshMessages || newDay, only: only, newDay: newDay)
            activityTask = nil
            checkingAll = false
            checking = false
            checkDayChange()
        }
        activityTask = task
        await task.value
    }

    private func readActivity(force: Bool, refreshMessages: Bool, only: Set<String>?, newDay: Bool) async {
        let scope = newDay ? nil : only
        guard let session = LoginSession.cookies else { return }
        let client = NativeSender(cookies: session)
        // Discovery and counts use the same Rust snapshot. Include newly imported IDs.
        if scope == nil { await importStreaks(force: force, includeRemoved: force, using: client) }
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
        let pins = friends.filter { !$0.isGroup && (scope?.contains($0.id) ?? true) }.compactMap { $0.tikTokID }
        checkStage("Checking streaks…")
        let counts = await client.counts(pins)
        guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session else { return }
        var refreshed = Set<String>()
        if !counts.isEmpty {
            var updated = friends
            refreshed = StreakDirectory.refreshCounts(counts, in: &updated)
            friends = updated
            saveFriends()
        }
        guard !skipHistory else { return }
        var retryReader: NativeSender?
        let targets = friends.filter { f in
            guard scope?.contains(f.id) ?? true,
                  f.needsActivityRead(refreshed: refreshed, targeted: only?.contains(f.id) == true) else { return false }
            if !force, !refreshMessages, only == nil, readIssues[f.id] == nil, let a = f.activity,
               a.dayChecked || a.bothWroteToday,
               Calendar.current.isDateInToday(a.checked), Date().timeIntervalSince(a.checked) < 90 { return false }
            return true
        }
        // Publish changed rows as they arrive, but persist the list and update the widget once.
        var changed = false
        defer {
            if changed && signedIn && LoginSession.cookies == session { saveFriends() }
        }
        for (index, f) in targets.enumerated() {
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session,
                  Calendar.current.isDateInToday(activityDay) else { return }
            checkStage("Checking messages · \(index + 1) of \(targets.count)")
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
            guard !running, !Task.isCancelled, signedIn, LoginSession.cookies == session,
                  Calendar.current.isDateInToday(activityDay) else { return }
            if match.status == "login" { signedIn = false; SharedSettings.shared.setBool(SharedConstants.authRequiredKey, true); return }
            guard let i = friends.firstIndex(where: { $0.id == f.id && $0.username == f.username && $0.displayName == f.displayName && $0.tikTokID == f.tikTokID }) else { continue }
            guard match.status == "ok", let snapshot = match.activity else {
                readIssues[f.id] = activityFailure(match.status)
                if friends[i].discardInvalidDM(after: match.status) { changed = true }
                continue
            }
            if !f.isGroup {
                let status = f.matchStatus(peer: match.id, name: match.name, friends: friends)
                guard status == "ok" else {
                    readIssues[f.id] = failureMessage(status)
                    continue
                }
                if snapshot.savedDM != nil { friends[i].tikTokID = match.id }
            }
            readIssues.removeValue(forKey: f.id)
            friends[i].applyActivity(snapshot)
            changed = true
        }
    }

    func attemptRestore(_ f: FriendConfig, snapshot: ChatSnapshot, client: NativeSender) async -> String {
        guard !f.isGroup, let peer = f.tikTokID, let id = Int64(peer),
              snapshot.restoreDeadline != nil, (snapshot.remaining ?? 0) > 0 else { return "Not eligible" }
        let key = "restore_" + peer
        let end = Int64(snapshot.ended.timeIntervalSince1970)
        if SharedSettings.shared.getString(key) == String(end) { return "Already attempted. Check TikTok." }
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
        return restoreOutcome(status)
    }

    func restore(_ friend: FriendConfig) async -> String {
        guard !running, !checking, !importing else { return "A check is in progress. Please try again when it finishes." }
        guard signedIn, let session = LoginSession.cookies else { return "Log in to TikTok again." }
        running = true
        restoreProgress = "Checking eligibility with TikTok…"
        defer { restoreProgress = nil; running = false; checkDayChange() }
        let client = NativeSender(cookies: session)
        let match = await client.prepare(friend, skipHistory: skipHistory)
        guard match.status == "ok", friend.tikTokID == match.id, let snapshot = match.activity,
              snapshot.ended == friend.activity?.ended, LoginSession.cookies == session else {
            return "Couldn’t verify this streak. No restore was requested."
        }
        restoreProgress = "Requesting the restore and waiting for TikTok to confirm…"
        let result = await attemptRestore(friend, snapshot: snapshot, client: client)
        guard signedIn, LoginSession.cookies == session else { return result }
        restoreProgress = "Updating the streak and remaining restores…"
        let target = friends.first(where: { $0.id == friend.id }) ?? friend
        let updated = await client.prepare(target, readOnly: true, skipHistory: skipHistory)
        if signedIn, LoginSession.cookies == session, updated.status == "ok", updated.id == match.id,
           let fresh = updated.activity, let i = friends.firstIndex(where: { $0.id == friend.id && $0.tikTokID == match.id }) {
            friends[i].applyActivity(fresh)
            readIssues.removeValue(forKey: friend.id)
            saveFriends()
        }
        return result
    }
}
