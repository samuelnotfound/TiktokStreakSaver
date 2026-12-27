import SwiftUI
import WidgetKit

extension FriendConfig: Identifiable {
    var target: String { isGroup ? displayName : "@\(username)" }
    var sentToday: Bool { lastMessageSent.map { Calendar.current.isDateInToday($0) } ?? false }
}

@MainActor
final class StreakStore: ObservableObject {
    static let shared = StreakStore()
    private let settings = SharedSettings.shared
    @Published var friends = SharedSettings.shared.getFriends()
    @Published var history = SharedSettings.shared.getRunHistory()
    @Published var signedIn = LoginSession.cookies != nil && !SharedSettings.shared.getBool(SharedConstants.authRequiredKey)
    @Published var message = SharedSettings.shared.getMessageText()
    @Published var randomize = SharedSettings.shared.getRandomizeMessages()
    @Published var skipFailures = SharedSettings.shared.getSkipUnreachable()
    @Published var priority = SharedSettings.shared.getString(SharedConstants.chatPriorityKey, default: SharedConstants.chatPriorityMixed)
    @Published var running = false
    @Published var progress = ""
    @Published var notice: String?
    @Published var stop = false
    var enabled: [FriendConfig] { friends.filter(\.isEnabled) }
    var due: [FriendConfig] { enabled.filter { !$0.sentToday } }

    func saveFriends() {
        settings.saveFriends(friends)
    }

    func saveOptions() {
        settings.setString(SharedConstants.messageTextKey, message)
        settings.setBool(SharedConstants.randomizeMessagesKey, randomize)
        settings.setBool(SharedConstants.skipUnreachableKey, skipFailures)
        settings.setString(SharedConstants.chatPriorityKey, priority)
        do {
            try message.write(to: settings.containerURL.appendingPathComponent(SharedConstants.messageTextFileName), atomically: true, encoding: .utf8)
            try String(randomize).write(to: settings.containerURL.appendingPathComponent(SharedConstants.randomizeMessagesFlagFileName), atomically: true, encoding: .utf8)
        } catch { notice = "Could not save message settings." }
    }

    func refresh() {
        WidgetCenter.shared.reloadAllTimelines()
        if !running && PendingStreakRun.consume() { Task { await run() } }
    }

    func run(only: Set<String>? = nil) async {
        guard !running else { return }
        var queue = only.map { ids in enabled.filter { ids.contains($0.id) } } ?? due
        guard !queue.isEmpty else {
            progress = "No messages due today."
            return
        }
        guard signedIn, let cookies = LoginSession.cookies else {
            signedIn = false
            notice = failureMessage("login")
            return
        }
        if priority != SharedConstants.chatPriorityMixed {
            let groups = priority == SharedConstants.chatPriorityGroupsFirst
            queue.sort { $0.isGroup != $1.isGroup && $0.isGroup == groups }
        }
        running = true
        stop = false
        defer { running = false; WidgetCenter.shared.reloadAllTimelines() }
        let start = Date()
        let client = NativeSender(cookies: cookies)
        var pool = settings.builtInMessages().shuffled()
        var results: [FriendMessageResult] = []
        for var f in queue {
            guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
            progress = "\(results.count + 1) of \(queue.count) · \(f.target)"
            let key = "pending_send_" + f.id
            let held = settings.getString(key)
            let pending = Double(held).map { Calendar.current.isDateInToday(Date(timeIntervalSince1970: $0)) } ?? false
            var status = "unconfirmed"
            if !pending || only != nil {
                let match = await client.prepare(f)
                guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                status = match.status
                if status == "ok" && !f.isGroup {
                    let valid = f.tikTokID.map { $0 == match.id } ?? (f.username.lowercased() == match.name.lowercased())
                    let duplicate = friends.contains { $0.id != f.id && !$0.isGroup && ($0.tikTokID == match.id || $0.username.lowercased() == match.name.lowercased()) }
                    if !valid || match.id.isEmpty { status = "account" }
                    else if duplicate { status = "duplicate" }
                }
                if status == "ok" {
                    if pool.isEmpty { pool = settings.builtInMessages().shuffled() }
                    let text = randomize ? (pool.popLast() ?? message) : message
                    settings.setString(key, String(Date().timeIntervalSince1970))
                    status = await client.send(text)
                    if status == "ok" && !f.isGroup {
                        if match.name.lowercased() != f.username.lowercased() {
                            notice = "@\(f.username) changed their username to @\(match.name)."
                            f.username = match.name
                        }
                        f.tikTokID = match.id
                    }
                }
            }
            let ok = status == "ok"
            if ok {
                f.lastMessageSent = Date()
                f.successCount += 1
                f.consecutiveFailures = 0
            } else {
                f.failureCount += 1
                f.consecutiveFailures += 1
            }
            if let index = friends.firstIndex(where: { $0.id == f.id }) {
                friends[index] = f
                saveFriends()
            }
            if ok || (status == "rejected" && !pending) { settings.setString(key, "") }
            results.append(FriendMessageResult(friendId: f.id, username: f.target, success: ok,
                                               errorMessage: ok ? nil : failureMessage(status), timestamp: Date()))
            if status == "login" {
                settings.setBool(SharedConstants.authRequiredKey, true)
                signedIn = false
                break
            }
            if !ok && !skipFailures { break }
        }
        let count = results.filter(\.success).count
        progress = "\(count) of \(queue.count) messages confirmed"
        let success = count == queue.count
        let result = StreakRunResult(runTime: start, duration: String(format: "%.1fs", Date().timeIntervalSince(start)),
            success: success, errorMessage: success ? nil : (stop ? "Stopped" : progress), friendResults: results)
        settings.addRunResult(result)
        settings.setLastRun(Date())
        history = settings.getRunHistory()
        StreakNotifications.notify(title: "Streak Saver", body: progress, isAlert: !success)
    }
}
