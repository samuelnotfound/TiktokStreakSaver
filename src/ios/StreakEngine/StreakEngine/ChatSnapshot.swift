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
            return tikTokID == peer && !peer.isEmpty && !snapshot.dayChecked && !snapshot.bothWroteToday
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
        (lastMessageSent.map { Calendar.current.isDateInToday($0) } ?? false) ||
            (isGroup && activity?.activeToday == true)
    }
    // Re-evaluated after fetching streaks for both manual and scheduled sends.
    var inRecipientPicker: Bool {
        isEnabled && !isGroup && !sentToday && activity?.wroteToday != true && (!live || fading)
    }
}

enum RefreshScope: Equatable {
    case automatic, streaks, importStreaks, sentToday, activity(String)

    func needsHistory(_ friend: FriendConfig) -> Bool {
        if self == .sentToday { return friend.live && friend.activity?.verifiedToday != true }
        return activityID == friend.id
    }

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
    var canRestore: Bool {
        isEnabled && !isGroup && tikTokID != nil &&
            activity?.restoreDeadline != nil && (activity?.remaining ?? 0) > 0
    }

    func needsSendCheck(autoRestore: Bool) -> Bool {
        inRecipientPicker || (autoRestore && canRestore)
    }

    var friendSection: FriendSection {
        guard isEnabled else { return .disabled }
        guard live else { return .other }
        return fading ? .fading : .active
    }
}

struct DailyProgress {
    let streaks: Int
    let active: Int
    let sent: Int
    var waiting: Int { streaks - active }
    let pending: [FriendConfig]
    var unverified: Int { pending.count }

    var pendingActivity: String? {
        guard unverified > 0 else { return nil }
        return unverified == 1 ? "1 chat hasn’t updated yet" : "\(unverified) chats haven’t updated yet"
    }

    init(_ friends: [FriendConfig], issues: [String: String] = [:]) {
        let live = friends.filter(\.live)
        streaks = live.count
        active = live.filter { !$0.fading }.count
        sent = live.filter { $0.activity?.verifiedToday == true }.count
        pending = live.filter { friend in
            guard friend.isEnabled, friend.fading, let a = friend.activity else { return false }
            return !a.bothWroteToday &&
                (issues[friend.id] != nil || !a.dayChecked)
        }
    }
}

struct ChatSnapshot: Codable {
    var savedDM: String?
    var restored: Date?
    var verifiedMine: Date?
    var accepted: Date?
    var completeDay: Bool?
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
        guard (11...14).contains(fields.count), fields[0] == "ok",
              fields.count < 13 || ["0", "1"].contains(fields[12]) else { return nil }
        accepted = previous?.accepted
        restored = previous?.restored
        if fields.count == 14 {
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
        if completeDay == true, fields.count == 14, let restored, previous?.verifiedMine == restored,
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
