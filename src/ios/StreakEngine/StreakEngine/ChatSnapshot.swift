import Foundation

// Only live streaks show a flame. Fading takes precedence over the day tier.
func flameRGB(days: Int, fading: Bool) -> Int {
    if fading { return 0x8b8f96 }
    switch days {
    case 300...: return 0x2f9bff
    case 200...: return 0xa45cff
    case 100...: return 0xff3d8b
    case 30...: return 0xff4b2b
    default: return 0xff9500
    }
}

func nextActivityDay(after date: Date, calendar: Calendar = .current) -> Date {
    calendar.dateInterval(of: .day, for: date)?.end ?? date.addingTimeInterval(60)
}

func restoreOutcome(_ status: String) -> String {
    switch status {
    case "ok": return "Streak restored"
    case "ineligible": return "TikTok says this streak isn’t eligible for a restore."
    case "login": return "Log in to TikTok again."
    case "network", "account", "incomplete": return "Couldn’t verify this streak. No restore was requested."
    default: return "Restore not confirmed. Check the chat in TikTok before trying again."
    }
}

extension Date {
    var activityTime: String {
        let time = formatted(date: .omitted, time: .shortened)
        if Calendar.current.isDateInToday(self) { return time }
        return formatted(.dateTime.month().day()) + " · " + time
    }
}

extension FriendConfig {
    mutating func discardInvalidDM(after status: String) -> Bool {
        guard activity?.savedDM != nil,
              ["rejected", "membership", "account", "mismatch", "ambiguous", "missing"].contains(status) else { return false }
        activity?.savedDM = nil
        return true
    }

    func matchStatus(peer: String, name: String, friends: [FriendConfig]) -> String {
        if isGroup { return "ok" }
        guard let number = Int64(peer), number > 0, String(number) == peer, !name.isEmpty,
              tikTokID.map({ $0 == peer }) ?? (username.lowercased() == name.lowercased()) else { return "mismatch" }
        let duplicate = friends.contains { $0.id != id && !$0.isGroup &&
            ($0.tikTokID == peer || $0.username.lowercased() == name.lowercased()) }
        return duplicate ? "duplicate" : "ok"
    }

    mutating func changeTarget(_ name: String) -> Bool {
        guard tikTokID == nil else { return false }
        let changed = isGroup ? displayName != name : username.lowercased() != name.lowercased()
        username = name
        guard changed else { return false }
        activity = nil
        lastMessageSent = nil
        avatar = nil
        successCount = 0
        failureCount = 0
        consecutiveFailures = 0
        return true
    }

    var restoredToday: Date? {
        guard !isGroup, let date = activity?.restored, Calendar.current.isDateInToday(date) else { return nil }
        return date
    }
    var todayAction: String? {
        guard !isGroup else { return nil }
        if activity?.verifiedToday == true {
            return restoredToday == nil ? "Message sent today" : "Sent and restored today"
        }
        if let accepted = activity?.accepted, Calendar.current.isDateInToday(accepted) {
            return restoredToday == nil ? "Accepted by TikTok today" : "Accepted by TikTok and restored today"
        }
        return restoredToday == nil ? nil : "Streak restored today"
    }
    var activeStreak: Bool { live && !fading }
    var yesterdayLabel: String? {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: Date())
        guard !isGroup, friendSection == .other, let a = activity, a.historyDay == today,
              let start = calendar.date(byAdding: .day, value: -1, to: today),
              let times = a.beforeToday, times.count == 3,
              times[0] > 0, times[0] < Int64(start.timeIntervalSince1970),
              times.allSatisfy({ $0 >= 0 && $0 < Int64(today.timeIntervalSince1970) }) else { return nil }
        let mine = times[1] >= Int64(start.timeIntervalSince1970)
        let theirs = times[2] >= Int64(start.timeIntervalSince1970)
        if mine && !theirs { return "Failed to reply yesterday" }
        if theirs && !mine { return "You didn’t reply yesterday" }
        return nil
    }

    var todayLabel: String? {
        guard !isGroup, isEnabled, !activeStreak else { return nil }
        let accepted = activity?.accepted.map { Calendar.current.isDateInToday($0) } ?? false
        let sent = activity?.verifiedToday == true || accepted
        if restoredToday != nil { return sent ? "Sent · Restored" : "Restored" }
        return sent ? "Sent" : nil
    }
    mutating func applyActivity(_ snapshot: ChatSnapshot) {
        if snapshot.wroteToday { lastMessageSent = snapshot.mine }
        else if snapshot.dayChecked, let event = snapshot.restored,
                lastMessageSent == event, activity?.verifiedMine == event {
            lastMessageSent = nil
        }
        activity = snapshot
    }

    var listName: String {
        if !displayName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return displayName }
        return isGroup ? username : (username.isEmpty ? "TikTok friend" : "@\(username)")
    }
    var photoInitial: String {
        let initial = listName.trimmingCharacters(in: .whitespacesAndNewlines)
            .drop(while: { $0 == "@" }).prefix(1).uppercased()
        return initial.isEmpty ? "?" : initial
    }
    var restoreLabel: String? {
        guard !isGroup, let left = activity?.remaining, left >= 0 else { return nil }
        return left == 1 ? "1 restore left" : "\(left) restores left"
    }
    var detailStatus: String {
        if let activity { return activity.subtitle(group: isGroup, sentToday: sentToday) }
        return !isGroup && sentToday ? "Waiting for a reply" : ""
    }
    var lastOutgoing: Date? {
        let last = max(lastMessageSent ?? .distantPast, activity?.mine ?? .distantPast)
        return last.timeIntervalSince1970 > 0 ? last : nil
    }
    var replyToday: Date? {
        guard !isGroup, let a = activity, a.restoreDeadline == nil,
              Calendar.current.isDateInToday(a.theirs) else { return nil }
        return a.theirs
    }
    func retryActivity(after status: String, peer: String = "", snapshot: ChatSnapshot? = nil) -> Bool {
        guard !isGroup else { return false }
        if status == "ok", let snapshot {
            return tikTokID == peer && !peer.isEmpty && !snapshot.dayChecked && !snapshot.wroteToday
        }
        if status == "account" { return tikTokID != nil }
        return ["inbox", "unavailable", "network", "partial", "incomplete"].contains(status)
    }
    var live: Bool {
        guard !isGroup, let a = activity else { return false }
        return a.days >= 3 && a.ended > Date()
    }
    var fading: Bool { live && (activity?.activeBefore ?? .distantFuture) <= Date() }
    var sentToday: Bool {
        lastMessageSent.map { Calendar.current.isDateInToday($0) } ?? false
    }
    // Re-evaluated after fetching streaks for both manual and scheduled sends.
    var inRecipientPicker: Bool {
        isEnabled && restoredToday == nil && !activeStreak &&
            !sentToday && activity?.wroteToday != true && activity?.verifiedToday != true &&
            activity?.accepted.map { Calendar.current.isDateInToday($0) } != true
    }
}

enum RefreshScope: Equatable {
    case automatic, streaks, importStreaks, activity(String)

    var activityID: String? {
        if case let .activity(id) = self { return id }
        return nil
    }
}

enum FriendSection: String, CaseIterable {
    case active = "Active streaks"
    case fading = "Fading streaks"
    case other = "Other chats"
    case disabled = "Disabled"
}

extension FriendConfig {
    var restorable: Bool {
        !isGroup && tikTokID != nil && activity?.restoreDeadline != nil && (activity?.remaining ?? 0) > 0
    }

    var canRestore: Bool { isEnabled && restoredToday == nil && restorable }

    func needsSendCheck(autoRestore: Bool) -> Bool {
        inRecipientPicker || (autoRestore && canRestore)
    }

    var friendSection: FriendSection {
        guard isEnabled else { return .disabled }
        guard live else { return .other }
        return fading ? .fading : .active
    }
}

extension FriendConfig {
    var target: String { isGroup ? displayName : "@\(username)" }

    func holdKeys(peer: String?) -> [String] {
        var keys = ["pending_send_" + id]
        if isGroup { keys.append("pending_group_" + displayName.lowercased()) }
        else if let peer, !peer.isEmpty { keys.append("pending_peer_" + peer) }
        return keys
    }
}

// History is newest first. A later success or uncertain attempt supersedes a failure.
func retryableIDs(_ friends: [FriendConfig], history: [StreakRunResult],
                  held: (FriendConfig) -> Bool) -> Set<String> {
    var latest: [String: FriendMessageResult] = [:]
    for run in history {
        for row in run.friendResults where latest[row.friendId] == nil { latest[row.friendId] = row }
    }
    var ids = Set<String>()
    for friend in friends where friend.inRecipientPicker {
        guard let result = latest[friend.id], result.username == friend.target,
              Calendar.current.isDateInToday(result.timestamp), !result.success,
              result.outcome == .notSent || result.outcome == .rejected,
              !held(friend) else { continue }
        ids.insert(friend.id)
    }
    return ids
}

func failureNotice(_ results: [FriendMessageResult], restoreFailures: [String], fallback: String?) -> String? {
    let issues = restoreFailures + results.filter { !$0.success }.map { "\($0.username) · \($0.detail)" }
    return issues.isEmpty ? fallback : issues.joined(separator: "\n")
}

// A skip describes a chat already covered. It never expands a manual selection.
struct RunSummary {
    var active = 0
    var alreadySent = 0
    var restored = 0
    var alreadyRestored = 0
    var restoreIssues = 0
    var networkFailure = false

    init(_ friends: [FriendConfig] = [], queued: Set<String> = [], selection: Set<String>? = nil) {
        for friend in friends where !queued.contains(friend.id) && (selection?.contains(friend.id) ?? true) {
            recordSkip(friend)
        }
    }

    var covered: Int { active + alreadySent + restored + alreadyRestored }

    mutating func recordSkip(_ friend: FriendConfig) {
        guard friend.isEnabled else { return }
        if friend.activeStreak { active += 1 }
        else if friend.restoredToday != nil { alreadyRestored += 1 }
        else if !friend.inRecipientPicker { alreadySent += 1 }
    }

    func text(_ outcomes: [DeliveryOutcome], stopped: (Int, Int)? = nil, login: Bool = false) -> String {
        let sent = outcomes.filter { $0 == .confirmed }.count
        let accepted = outcomes.filter { $0 == .accepted }.count
        let failed = outcomes.filter { $0 == .notSent || $0 == .rejected }.count
        let uncertain = outcomes.filter { $0 == .unconfirmed }.count
        let held = outcomes.filter { $0 == .held }.count
        var lines: [String] = []
        if login {
            lines.append("Log in to TikTok again to continue.")
        } else if let (checked, total) = stopped {
            let noun = total == 1 ? "chat" : "chats"
            lines.append("Run stopped. \(checked) of \(total) \(noun) checked.")
        } else if networkFailure {
            lines.append("Couldn’t reach TikTok.")
        }
        if active > 0 {
            let noun = active == 1 ? "streak" : "streaks"
            if active == covered && outcomes.isEmpty && lines.isEmpty && restoreIssues == 0 {
                lines.append("🔥 \(active) \(noun) active. Nothing to send.")
            } else {
                lines.append("🔥 \(active) active \(noun) skipped")
            }
        }
        if sent > 0 { lines.append("✓ \(sent) " + (sent == 1 ? "message sent" : "messages sent")) }
        if restored > 0 { lines.append("↻ \(restored) " + (restored == 1 ? "streak restored" : "streaks restored")) }
        if alreadySent > 0 { lines.append("↗ \(alreadySent) already messaged today") }
        if alreadyRestored > 0 { lines.append("↻ \(alreadyRestored) already restored today") }
        if accepted > 0 { lines.append("\(accepted) accepted by TikTok") }
        if failed > 0 { lines.append("\(failed) failed") }
        if uncertain > 0 { lines.append("\(uncertain) " + (uncertain == 1 ? "send unconfirmed" : "sends unconfirmed")) }
        if held > 0 { lines.append("\(held) on hold after an unconfirmed send") }
        if restoreIssues > 0 {
            lines.append("\(restoreIssues) " + (restoreIssues == 1 ? "restore not confirmed" : "restores not confirmed"))
        }
        return lines.isEmpty ? "No chats to check." : lines.joined(separator: "\n")
    }
}

struct ShortcutReport: Codable {
    let started: Date
    var result: String?
    let issue: String?

    static func availability(bundleID: String, widgetIDs: [String], supported: Bool, enabled: Bool) -> String? {
        if widgetIDs.isEmpty {
            return "The widget extension is missing. Keep app extensions when signing the IPA."
        }
        if bundleID.isEmpty || !widgetIDs.contains(where: { $0.hasPrefix(bundleID + ".") }) {
            return "The widget and app identifiers don’t match. Sign both together."
        }
        if !supported { return "This installation is missing Live Activity support." }
        if !enabled { return "Turn on Live Activities for Streak Saver in iPhone Settings." }
        return nil
    }

    var message: String {
        let summary = result ?? "The Shortcut started but didn’t record a result. Check Last run before retrying."
        guard let issue else { return summary }
        return summary + "\n" + issue
    }

    static let key = "last_shortcut_status"
    static func load() -> Self? {
        guard let data = UserDefaults.standard.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(Self.self, from: data)
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) { UserDefaults.standard.set(data, forKey: Self.key) }
    }
}

// Only the foreground screen receives chat names. The Lock Screen gets counts.
struct SendProgress {
    enum Result {
        case sent, accepted, skipped, active, restored, alreadyRestored, uncertain, failed

        init(_ outcome: DeliveryOutcome) {
            switch outcome {
            case .confirmed: self = .sent
            case .accepted: self = .accepted
            case .held, .unconfirmed: self = .uncertain
            case .notSent, .rejected: self = .failed
            }
        }
        var label: String {
            switch self {
            case .sent: "Sent"
            case .accepted: "Accepted by TikTok"
            case .skipped: "Already messaged today"
            case .active: "Active streak"
            case .restored: "Streak restored"
            case .alreadyRestored: "Already restored today"
            case .uncertain: "Check TikTok"
            case .failed: "Not sent"
            }
        }
    }
    let names: [String]
    var results: [Result] = []
    var stage = "Checking today’s messages…"
    var checked: Int { results.count }
    var total: Int { names.count }
    var percent: Int { total > 0 ? checked * 100 / total : 0 }
    func caption(at index: Int) -> String {
        if index < checked { return results[index].label }
        return index == checked ? stage : "Queued"
    }
}

struct DailyProgress {
    let streaks: Int
    let active: Int
    var waiting: Int { streaks - active }

    init(_ friends: [FriendConfig]) {
        streaks = friends.filter { $0.live || $0.restorable }.count
        active = friends.filter(\.activeStreak).count
    }
}

struct ChatSnapshot: Codable {
    var savedDM: String?
    var restored: Date?
    var verifiedMine: Date?
    var accepted: Date?
    var completeDay: Bool?
    var beforeToday: [Int64]?
    var historyDay: Date?
    var mine: Date
    let theirs: Date
    var last: Date
    let days: Int
    let activeBefore: Date
    let ended: Date
    let restoreUntil: Date
    var remaining: Int?
    let checked: Date

    init?(_ fields: [String], previous: ChatSnapshot? = nil, historyRead: Bool = true) {
        guard (11...15).contains(fields.count), fields[0] == "ok",
              fields.count < 13 || ["0", "1"].contains(fields[12]) else { return nil }
        accepted = previous?.accepted
        restored = previous?.restored
        beforeToday = previous?.beforeToday
        historyDay = previous?.historyDay
        if historyRead, fields.count == 15, fields[12] == "1" {
            let pieces = fields[14].components(separatedBy: ",")
            let times = pieces.compactMap { Int64($0) }
            if pieces.count == 3 && times.count == 3 {
                beforeToday = times
                historyDay = Calendar.current.startOfDay(for: Date())
            }
        }
        let hasRestore = fields.count == 14 || (fields.count == 15 && !fields[13].isEmpty)
        if hasRestore {
            guard let seconds = Int64(fields[13]), seconds > 0 else { return nil }
            let event = Date(timeIntervalSince1970: TimeInterval(seconds))
            restored = max(restored ?? .distantPast, event)
        }
        savedDM = fields.count >= 12 && !fields[11].isEmpty ? fields[11] : previous?.savedDM
        completeDay = historyRead ? (fields.count >= 13 && fields[12] == "1") : previous?.completeDay
        let values = fields[3..<11].compactMap { Int64($0) }
        guard values.count == 8 else { return nil }
        func date(_ index: Int) -> Date { Date(timeIntervalSince1970: TimeInterval(values[index])) }
        verifiedMine = max(date(0), previous?.verifiedMine ?? .distantPast)
        mine = max(date(0), previous?.mine ?? .distantPast)
        // Repair an old cached notice only with a complete read and the exact event time.
        if completeDay == true, hasRestore, let restored, previous?.verifiedMine == restored,
           !Calendar.current.isDateInToday(date(0)) {
            verifiedMine = date(0)
            if mine == restored { mine = date(0) }
        }
        theirs = max(date(1), previous?.theirs ?? .distantPast)
        last = max(date(2), previous?.last ?? .distantPast)
        // A chat read can succeed while the streak service is unavailable.
        if let old = previous, values[3] < 0 || (values[3] == 0 && old.ended > Date()) {
            days = old.days
            activeBefore = old.activeBefore
            ended = old.ended
            restoreUntil = old.restoreUntil
            remaining = nil
        } else {
            days = Int(values[3])
            activeBefore = date(4)
            ended = date(5)
            restoreUntil = date(6)
            remaining = values[7] >= 0 ? Int(values[7]) : nil
        }
        checked = historyRead ? Date() : (previous?.checked ?? Date(timeIntervalSince1970: 0))
    }
    var wroteToday: Bool { Calendar.current.isDateInToday(mine) }
    var activeToday: Bool { Calendar.current.isDateInToday(last) }
    var verifiedToday: Bool { verifiedMine.map { Calendar.current.isDateInToday($0) } ?? false }
    var bothWroteToday: Bool { verifiedToday && Calendar.current.isDateInToday(theirs) }
    var dayChecked: Bool { completeDay == true && Calendar.current.isDateInToday(checked) }
    var waiting: Bool { verifiedToday && dayChecked && !Calendar.current.isDateInToday(theirs) }
    var restoreDeadline: Date? {
        days >= 3 && ended.timeIntervalSince1970 > 0 && ended <= Date() && restoreUntil > Date() ? restoreUntil : nil
    }
    func subtitle(group: Bool, sentToday: Bool = false) -> String {
        if !group, let deadline = restoreDeadline {
            return "Restore by " + deadline.activityTime
        }
        if group {
            if activeToday || sentToday { return "Active today" }
        } else {
            if Calendar.current.isDateInToday(theirs) {
                return "Last from them · " + theirs.activityTime
            }
            if sentToday || wroteToday { return "Waiting for a reply" }
        }
        guard checked.timeIntervalSince1970 > 0 else { return "" }
        if !Calendar.current.isDateInToday(checked) {
            return "Last checked " + checked.activityTime
        }
        if !group && !dayChecked { return "Activity hasn’t updated yet" }
        return group ? "Quiet at last check" : "No messages today"
    }
}
