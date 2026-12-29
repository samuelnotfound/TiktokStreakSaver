import SwiftUI
import WidgetKit

extension FriendConfig: Identifiable {
    var target: String { isGroup ? displayName : "@\(username)" }
}

final class FriendPhoto {
    let image: UIImage
    let id: String
    let url: URL?
    let revision: Int
    init(image: UIImage, id: String, url: URL?, revision: Int) {
        self.image = image
        self.id = id
        self.url = url
        self.revision = revision
    }
}

@MainActor
final class StreakStore: ObservableObject {
    static let shared = StreakStore()
    private let settings = SharedSettings.shared
    @Published var accountName = AccountProfile.name
    @Published var displayName = AccountProfile.displayName
    @Published var checking = false
    @Published var skipHistory = SharedSettings.shared.getBool("skip_message_history")
    @Published var showEveningResults = false
    @Published var eveningResult: StreakRunResult?
    var nextProfileCheck: [String: Date] = [:]
    @Published var foregroundCheck: String?
    @Published private(set) var pulling = false
    private var pullWaiter: CheckedContinuation<Void, Never>?
    private var pullTask: Task<Void, Never>?

    // Keep the native refresh control attached to the real operation. Pulling again
    // after choosing Background rejoins the same work instead of queueing another scan.
    func refreshFromPull() async {
        guard signedIn, !pulling, loadingLabel == nil else { return }
        await withCheckedContinuation { waiter in
            pullWaiter = waiter
            pulling = true
            if pullTask == nil {
                pullTask = Task {
                    defer { pullTask = nil; finishPull() }
                    await checkActivity(refreshMessages: true, silent: true)
                }
            }
        }
    }

    func finishPull() {
        guard let waiter = pullWaiter else { return }
        pullWaiter = nil
        pulling = false
        waiter.resume()
    }

    var firstLoad = true
    @Published private var startingRun = false
    var loadingLabel: String? {
        guard signedIn else { return nil }
        if running {
            if let restoreProgress { return restoreProgress }
            if stop { return "Stopping after the current request…" }
            return progress.isEmpty ? "Checking conversations…" : progress
        }
        if startingRun { return "Checking conversations…" }
        return foregroundCheck
    }
    var activityTask: Task<Void, Never>?
    var activityDay = Calendar.current.startOfDay(for: Date())
    @Published var restoreProgress: String?
    @Published var readIssues: [String: String] = [:]
    @Published var unresolved: [String] = []
    @Published var autoRestore = SharedSettings.shared.getBool("auto_restore", default: true)
    @Published var remind = SharedSettings.shared.getBool("evening_remind", default: true)
    @Published var quietGroups = SharedSettings.shared.getBool("quiet_groups", default: true)
    @Published var importing = false
    @Published var importStatus = ""
    var importTask: Task<Void, Never>?
    var nextImport = Date.distantPast
    var photoTask: Task<Void, Never>?
    @Published var photo = AccountProfile.photo
    // Only reuse a photo for the same TikTok ID within this login.
    let friendPhotos: NSCache<NSString, FriendPhoto> = {
        let cache = NSCache<NSString, FriendPhoto>()
        cache.totalCostLimit = 8 * 1024 * 1024
        return cache
    }()
    let photoFiles = PhotoFiles(root: .applicationSupportDirectory)
    let photoQueue = DispatchQueue(label: "StreakSaver.photos", qos: .userInitiated)

    func savedPhoto(_ id: String) async -> UIImage? {
        await withCheckedContinuation { result in
            photoQueue.async { [photoFiles] in
                let image = photoFiles.read(id).flatMap { UIImage(data: $0) }
                result.resume(returning: image)
            }
        }
    }

    func forgetPhoto(_ id: String) {
        friendPhotos.removeObject(forKey: id as NSString)
        photoQueue.async { [photoFiles] in photoFiles.remove(id) }
    }

    @Published var photoRevision = 0
    @Published var friends = SharedSettings.shared.getFriends()
    @Published var history = SharedSettings.shared.getRunHistory()
    @Published var signedIn = LoginSession.cookies != nil && !SharedSettings.shared.getBool(SharedConstants.authRequiredKey) {
        didSet {
            if !signedIn {
                firstLoad = true
                finishPull()
                photoTask?.cancel()
                nextProfileCheck.removeAll()
                photoRevision += 1
                friendPhotos.removeAllObjects()
                photoQueue.async { [photoFiles] in photoFiles.clear() }
            }
        }
    }
    @Published var message = SharedSettings.shared.getMessageText()
    @Published var randomize = SharedSettings.shared.getRandomizeMessages()
    @Published var skipFailures = SharedSettings.shared.getSkipUnreachable()
    @Published var priority = SharedSettings.shared.getString(SharedConstants.chatPriorityKey, default: SharedConstants.chatPriorityMixed)
    @Published var running = false
    @Published var progress = ""
    @Published var notice: String?
    @Published var stop = false
    var sendWarning: String {
        let warning = skipHistory
            ? "The app will send without checking whether you’ve already messaged these friends in TikTok today."
            : "Known sends are skipped. If only part of the chat loads, a message may be repeated."
        return warning + (autoRestore ? " Eligible streaks may use a restore." : "")
    }
    var enabled: [FriendConfig] { friends.filter(\.isEnabled) }
    var due: [FriendConfig] { enabled.filter { !$0.sentToday } }
    var pickerFriends: [FriendConfig] { friends.filter(\.inRecipientPicker) }

    func saveFriends() {
        if !settings.saveFriends(friends) { notice = "Couldn’t save Friends on this device." }
        WidgetCenter.shared.reloadTimelines(ofKind: "StreakSaverWidget")
    }

    func saveOptions() {
        settings.setBool("skip_message_history", skipHistory)
        settings.setBool("auto_restore", autoRestore)
        settings.setBool("evening_remind", remind)
        settings.setBool("quiet_groups", quietGroups)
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
        signedIn = LoginSession.cookies != nil && !settings.getBool(SharedConstants.authRequiredKey)
        photo = AccountProfile.photo
        accountName = AccountProfile.name
        displayName = AccountProfile.displayName
        WidgetCenter.shared.reloadAllTimelines()
        if !running && PendingStreakRun.consume() { Task { await run() } }
        else if signedIn { Task { await checkActivity() } }
        else { nextImport = .distantPast; importStatus = ""; unresolved = [] }
    }

    func run(only: Set<String>? = nil, evening: Bool = false, inspect: Bool = false, scheduled: Bool = false) async {
        guard !running, !startingRun else { return }
        if skipHistory && (evening || inspect) {
            if inspect { await checkActivity(force: false, refreshMessages: true) }
            else { progress = "Evening checks are off while message history is skipped." }
            return
        }
        startingRun = true
        defer { startingRun = false }
        let manual = !scheduled && !inspect && !evening
        let selected: Set<String>? = manual ? (only ?? Set(pickerFriends.map(\.id))) : nil
        if inspect || scheduled { await importStreaks(force: inspect) }
        else if let current = importTask { await current.value }
        guard !running else { return }
        var queue = selected.map { ids in pickerFriends.filter { ids.contains($0.id) } } ?? (evening || inspect ? enabled : (scheduled && autoRestore ? enabled : due).filter { !$0.isGroup })
        if evening && !quietGroups { queue.removeAll { $0.isGroup } }
        guard !queue.isEmpty else {
            progress = evening ? "No enabled chats to check." : "No messages due today."
            if evening && !scheduled { notice = progress }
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
        activityTask?.cancel()
        running = true
        progress = "Checking conversations…"
        stop = false
        defer { running = false; checkDayChange(); WidgetCenter.shared.reloadAllTimelines() }
        let start = Date()
        let client = NativeSender(cookies: cookies)
        var retryReader: NativeSender?
        var pool = settings.builtInMessages().shuffled()
        var results: [FriendMessageResult] = []
        var reminders: [String] = []
        var checked = 0
        var failedChecks = 0
        for var f in queue {
            guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
            progress = "\(checked + 1) of \(queue.count) · \(f.target)"
            let key = "pending_send_" + f.id
            var holds = [key]
            var submitted = false
            var pending = false
            var status = "unconfirmed"
            do {
                let readOnly = inspect || (evening && !f.isGroup)
                let allowPartial = !inspect && !evening && !f.isGroup
                var match = await client.prepare(f, readOnly: readOnly, allowPartial: allowPartial, skipHistory: skipHistory)
                if readOnly && f.retryActivity(after: match.status, peer: match.id, snapshot: match.activity) {
                    guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                    if retryReader == nil {
                        let fresh = NativeSender(cookies: cookies)
                        if let id = f.tikTokID { _ = await fresh.counts([id]) }
                        retryReader = fresh
                    }
                    guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                    if let retryReader {
                        var lookup = f
                        if let partial = match.activity { lookup.activity = partial }
                        lookup.activity?.savedDM = nil
                        let retry = await retryReader.prepare(lookup, readOnly: true)
                        if match.status != "ok" || !["network", "unavailable", "partial", "incomplete", "inbox"].contains(retry.status) {
                            match = retry
                        }
                    }
                }
                guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                status = match.status
                if status == "ok" {
                    status = f.matchStatus(peer: match.id, name: match.name, friends: friends)
                }
                checked += 1
                if status == "ok", !inspect, !evening, autoRestore, !f.isGroup, f.tikTokID == match.id,
                   let snapshot = match.activity, snapshot.restoreDeadline != nil, (snapshot.remaining ?? 0) > 0 {
                    progress = "Restoring streak with \(f.target)…"
                    let outcome = await attemptRestore(f, snapshot: snapshot, client: client)
                    reminders.append("\(f.target) · \(outcome)")
                    progress = "\(f.target) · \(outcome)"
                    guard !stop, !Task.isCancelled, LoginSession.cookies == cookies,
                          let current = friends.first(where: { $0.id == f.id && $0.tikTokID == match.id }) else { break }
                    f = current
                    match = await client.prepare(f, allowPartial: allowPartial, skipHistory: skipHistory)
                    guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                    status = match.status == "ok" ? f.matchStatus(peer: match.id, name: match.name, friends: friends) : match.status
                }
                if f.discardInvalidDM(after: status),
                   let i = friends.firstIndex(where: { $0.id == f.id && $0.tikTokID == f.tikTokID }) {
                    friends[i].activity?.savedDM = nil
                    saveFriends()
                }
                if status == "ok", let snapshot = match.activity {
                    // The row ID changes after deleting and re-importing a friend.
                    holds.append(f.isGroup ? "pending_group_" + f.displayName.lowercased() : "pending_peer_" + match.id)
                    pending = holds.contains { hold in
                        guard let time = Double(settings.getString(hold)) else { return false }
                        return Calendar.current.isDateInToday(Date(timeIntervalSince1970: time))
                    }
                    f.applyActivity(snapshot)
                    if !f.isGroup && snapshot.savedDM != nil { f.tikTokID = match.id }
                    readIssues.removeValue(forKey: f.id)
                    if snapshot.wroteToday {
                        holds.forEach { settings.setString($0, "") }
                    }
                    if let i = friends.firstIndex(where: { $0.id == f.id }) {
                        friends[i] = f
                        saveFriends()
                    }
                    if !f.isGroup && evening {
                        if let deadline = snapshot.restoreDeadline {
                            reminders.append("\(f.target) · Restore by \(deadline.formatted(date: .abbreviated, time: .shortened))")
                        } else if remind && snapshot.waiting { reminders.append("\(f.target) has not replied") }
                    }
                    if inspect || (f.isGroup ? (!evening || snapshot.activeToday || f.sentToday) : (evening || snapshot.wroteToday || f.sentToday)) { continue }
                    if pending { status = "unconfirmed" }
                }
                if inspect || (evening && !f.isGroup) {
                    failedChecks += 1
                    if status == "login" { signedIn = false; settings.setBool(SharedConstants.authRequiredKey, true) }
                    let reason = activityFailure(status)
                    readIssues[f.id] = reason
                    reminders.append("\(f.target) · \(reason)")
                    if status == "login" || !skipFailures { break }
                    continue
                }
                if status == "ok" {
                    if pool.isEmpty { pool = settings.builtInMessages().shuffled() }
                    let text = randomize ? (pool.popLast() ?? message) : message
                    guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { notice = "Write a message first."; break }
                    let attempted = String(Date().timeIntervalSince1970)
                    holds.forEach { settings.setString($0, attempted) }
                    submitted = true
                    status = await client.send(text)
                    if ["ok", "accepted"].contains(status) && !f.isGroup {
                        if match.name.lowercased() != f.username.lowercased() {
                            notice = "@\(f.username) changed their username to @\(match.name)."
                            f.username = match.name
                        }
                        f.tikTokID = match.id
                    }
                }
            }
            let outcome = DeliveryOutcome(status: status, submitted: submitted)
            let ok = outcome == .confirmed || outcome == .accepted
            if ok {
                let confirmed = Date()
                f.lastMessageSent = confirmed
                f.activity?.mine = confirmed
                if outcome == .accepted { f.activity?.accepted = confirmed }
                else { f.activity?.verifiedMine = confirmed }
                f.activity?.last = confirmed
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
            if ok || (submitted && status == "rejected" && !pending) { holds.forEach { settings.setString($0, "") } }
            results.append(FriendMessageResult(friendId: f.id, username: f.target, success: ok,
                                               errorMessage: ok ? nil : failureMessage(status), timestamp: Date(), outcome: outcome))
            if status == "login" {
                settings.setBool(SharedConstants.authRequiredKey, true)
                signedIn = false
                break
            }
            if !ok && !skipFailures { break }
        }
        if inspect {
            progress = "Checked \(checked - failedChecks) of \(queue.count) chats."
            return
        }
        let count = results.filter(\.success).count
        let success = count == results.count && checked == queue.count && !stop && failedChecks == 0
        let checkSummary = failedChecks == 0 && checked == queue.count
            ? "Checked \(checked) " + (checked == 1 ? "chat" : "chats")
            : "Checked \(checked - failedChecks) of \(queue.count) chats"
        progress = results.isEmpty ? checkSummary : DeliveryOutcome.summary(results.compactMap(\.outcome))
        if !results.isEmpty && (checked < queue.count || failedChecks > 0) {
            progress += " · " + checkSummary
        }
        if !results.isEmpty && results.allSatisfy({ $0.errorMessage == failureMessage("inbox") }) {
            progress += ". " + failureMessage("inbox")
        }
        if stop { progress = "Run stopped" }
        let summary = evening ? "Evening check · " + progress : progress
        progress = summary
        let result = StreakRunResult(runTime: start, duration: String(format: "%.1fs", Date().timeIntervalSince(start)),
            success: success, errorMessage: success ? nil : summary, friendResults: results,
            headline: summary, notes: reminders.isEmpty ? nil : reminders)
        if evening && !scheduled {
            eveningResult = result
            showEveningResults = true
        }
        if !settings.addRunResult(result) { notice = "Couldn’t save this run on this device." }
        settings.setLastRun(Date())
        history = settings.getRunHistory()
        let notification = ([summary] + reminders).joined(separator: "\n")
        StreakNotifications.notify(title: "Streak Saver", body: notification, isAlert: !success)
    }
}
