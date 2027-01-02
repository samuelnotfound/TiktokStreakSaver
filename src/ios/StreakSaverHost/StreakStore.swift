import SwiftUI
import Combine
import WidgetKit

extension FriendConfig: Identifiable {}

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
    var nextProfileCheck: [String: Date] = [:]
    @Published var foregroundCheck: String?
    @Published private(set) var pullStatus: String?
    var pulling: Bool { pullStatus != nil }

    // The native control owns the only spinner and stops when this async call returns.
    func refreshFromPull() async {
        guard signedIn, !pulling, !sending, loadingLabel == nil else { return }
        pullStatus = "Checking streaks…"
        defer { pullStatus = nil }
        await checkActivity(.streaks, silent: true)
    }

    func checkStage(_ text: String) {
        if pulling { pullStatus = text }
        else if foregroundCheck != nil { foregroundCheck = text }
    }

    var firstLoad = true
    @Published private(set) var sending = false
    @Published private(set) var lastShortcut = ShortcutReport.load()
    var loadingLabel: String? {
        guard signedIn else { return nil }
        if sending { return nil }
        if let restoreProgress { return restoreProgress }
        return foregroundCheck
    }
    var activityTask: Task<Void, Never>?
    var checkingAll = false
    var activityDay = Calendar.current.startOfDay(for: Date())
    @Published var restoreProgress: String?
    @Published var readIssues: [String: String] = [:]
    @Published var unresolved: [String] = []
    @Published var autoRestore = SharedSettings.shared.getBool("auto_restore", default: true)
    @Published var importing = false
    @Published var importStatus = ""
    var importTask: Task<Void, Never>?
    var nextImport = (UserDefaults.standard.object(forKey: "next_streak_import") as? Date) ?? .distantPast {
        didSet { UserDefaults.standard.set(nextImport, forKey: "next_streak_import") }
    }
    var photoTask: Task<Void, Never>?
    @Published var photo = AccountProfile.photo
    // Only reuse a photo for the same TikTok ID within this login.
    let photoUpdates = PassthroughSubject<FriendPhoto, Never>()
    var photoPreload: Task<Void, Never>?
    var photoLoads: [[String]: Task<Void, Never>] = [:]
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
                nextImport = .distantPast
                lastShortcut = nil
                UserDefaults.standard.removeObject(forKey: ShortcutReport.key)
                firstLoad = true
                pullStatus = nil
                photoTask?.cancel()
                photoPreload?.cancel()
                for task in photoLoads.values { task.cancel() }
                photoLoads.removeAll()
                nextProfileCheck.removeAll()
                photoRevision += 1
                friendPhotos.removeAllObjects()
                photoQueue.async { [photoFiles] in photoFiles.clear() }
            }
        }
    }
    @Published var message = SharedSettings.shared.getMessageText()
    @Published var randomize = SharedSettings.shared.getRandomizeMessages()
    @Published var priority = SharedSettings.shared.getString(SharedConstants.chatPriorityKey, default: SharedConstants.chatPriorityMixed)
    @Published var running = false
    @Published var sendProgress: SendProgress?
    @Published var progress = ""
    @Published var notice: String?
    @Published var stop = false
    @Published var stopAfterChat = false
    var enabled: [FriendConfig] { friends.filter(\.isEnabled) }
    var pickerFriends: [FriendConfig] { friends.filter { $0.needsSendCheck(autoRestore: autoRestore) } }

    private func hasPendingSend(_ holds: [String]) -> Bool {
        holds.contains { key in
            guard let time = Double(settings.getString(key)) else { return false }
            return Calendar.current.isDateInToday(Date(timeIntervalSince1970: time))
        }
    }

    var failedIDs: Set<String> {
        retryableIDs(friends, history: history) { hasPendingSend($0.holdKeys(peer: $0.tikTokID)) }
    }

    func saveFriends() {
        if !settings.saveFriends(friends) { notice = "Couldn’t save Friends on this device." }
        WidgetCenter.shared.reloadTimelines(ofKind: "StreakSaverWidget")
    }

    func saveOptions() {
        settings.setBool("auto_restore", autoRestore)
        settings.setString(SharedConstants.messageTextKey, message)
        settings.setBool(SharedConstants.randomizeMessagesKey, randomize)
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
        if sending { return }
        if !running && PendingStreakRun.consume() { Task { await run() } }
        else if signedIn { Task { await checkActivity() } }
        else { nextImport = .distantPast; importStatus = ""; unresolved = [] }
    }

    @discardableResult
    func run(only: Set<String>? = nil, scheduled: Bool = false, includeSkipped: Bool = false) async -> String {
        guard !running, !sending else { return "A run is already in progress." }
        sending = true
        stop = false
        stopAfterChat = false
        progress = "Checking streaks…"
        defer { sending = false }
        let live = scheduled ? LiveSend() : nil
        if let live {
            lastShortcut = ShortcutReport(started: .now, issue: live.issue)
            lastShortcut?.save()
        }
        await execute(only: only, scheduled: scheduled, includeSkipped: includeSkipped, live: live)
        guard let live else { return progress }
        let summary: String
        switch live.finalPhase {
        case .complete, .attention: summary = progress
        case .idle: summary = enabled.isEmpty ? "No chats enabled. Review Friends." : "All set for today."
        case .login: summary = "Open Streak Saver and sign in to TikTok again."
        default: summary = "Run interrupted. Check Last run before retrying."
        }
        lastShortcut = ShortcutReport(started: lastShortcut?.started ?? .now, result: summary, issue: live.issue)
        lastShortcut?.save()
        await live.end()
        return lastShortcut?.message ?? summary
    }

    private func execute(only: Set<String>?, scheduled: Bool, includeSkipped: Bool, live: LiveSend?) async {
        guard signedIn, let cookies = LoginSession.cookies else {
            signedIn = false
            live?.finalPhase = .login
            notice = RunSummary().text([], login: true)
            return
        }
        // A fresh streak snapshot may narrow a manual selection, never expand it.
        let selected: Set<String>? = scheduled ? nil : (only ?? Set(pickerFriends.map(\.id)))
        let client = NativeSender(cookies: cookies)
        if scheduled {
            if friends.isEmpty || Date() >= nextImport { progress = "Finding streaks on TikTok…" }
            await importStreaks(force: friends.isEmpty, using: client)
        }
        else if let current = importTask { await current.value }
        guard !running, !stop, !Task.isCancelled, signedIn, LoginSession.cookies == cookies else {
            progress = "Run stopped"
            if !signedIn || LoginSession.cookies == nil { live?.finalPhase = .login }
            return
        }
        activityTask?.cancel()
        running = true
        progress = "Checking streaks…"
        defer { running = false; checkDayChange(); WidgetCenter.shared.reloadAllTimelines() }
        let start = Date()
        defer { sendProgress = nil }
        let pins = friends.filter { $0.isEnabled && !$0.isGroup && (selected?.contains($0.id) ?? true) }
            .compactMap { $0.tikTokID }
        let counts = await client.counts(pins)
        guard !stop, !Task.isCancelled, signedIn, LoginSession.cookies == cookies else {
            progress = "Run stopped"
            return
        }
        updateCounts(counts)
        let queue = friends.filter {
            (selected?.contains($0.id) ?? true) && $0.needsSendCheck(autoRestore: autoRestore)
        }
        let selection: Set<String>? = (includeSkipped || only == nil || scheduled) ? nil : selected
        var report = RunSummary(friends, queued: Set(queue.map(\.id)), selection: selection)
        let skippedBeforeRun = report.covered
        guard !queue.isEmpty || skippedBeforeRun > 0 else {
            progress = friends.isEmpty ? importStatus : ""
            live?.finalPhase = progress.isEmpty ? .idle : .attention
            return
        }
        var pool = settings.builtInMessages().shuffled()
        var results: [FriendMessageResult] = []
        var reminders: [String] = []
        var restoreFailures: [String] = []
        var checked = 0
        if !queue.isEmpty { sendProgress = SendProgress(names: queue.map(\.target)) }
        for var f in queue {
            await live?.update(checked: sendProgress?.checked ?? 0, total: queue.count)
            if stopAfterChat { stop = true }
            guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
            progress = "\(checked + 1) of \(queue.count) · \(f.target)"
            sendProgress?.stage = "Checking today’s messages…"
            var rowResult: SendProgress.Result?
            defer {
                if let rowResult { sendProgress?.results.append(rowResult) }
            }
            var holds = f.holdKeys(peer: f.tikTokID)
            var submitted = false
            var pending = false
            var status = "unconfirmed"
            do {
                let restoringFirst = autoRestore && f.canRestore
                var match = await client.prepare(f, for: restoringFirst ? .restore : .send)
                guard !stop, !Task.isCancelled, LoginSession.cookies == cookies else { break }
                status = match.status
                if status == "ok" {
                    status = f.matchStatus(peer: match.id, name: match.name, friends: friends)
                }
                checked += 1
                var needsMessageCheck = restoringFirst
                if status == "ok", autoRestore, !f.isGroup, f.restoredToday == nil, f.tikTokID == match.id,
                   let snapshot = match.activity, snapshot.restoreDeadline != nil, (snapshot.remaining ?? 0) > 0 {
                    progress = "Restoring streak with \(f.target)…"
                    sendProgress?.stage = "Restoring streak…"
                    let (outcome, restored) = await attemptRestore(f, snapshot: snapshot, client: client)
                    reminders.append("\(f.target) · \(outcome)")
                    progress = "\(f.target) · \(outcome)"
                    guard !stop, !Task.isCancelled, LoginSession.cookies == cookies,
                          let current = friends.first(where: { $0.id == f.id && $0.tikTokID == match.id }) else { break }
                    if restored {
                        rowResult = .restored
                        report.restored += 1
                        let latest = await client.counts([match.id])
                        guard signedIn, LoginSession.cookies == cookies else { break }
                        updateCounts(latest)
                        continue
                    }
                    restoreFailures.append("\(f.target) · \(outcome)")
                    report.restoreIssues += 1
                    f = current
                    needsMessageCheck = true
                }
                if status == "ok", needsMessageCheck {
                    guard f.inRecipientPicker else {
                        rowResult = f.activeStreak ? .active : (f.restoredToday == nil ? .skipped : .alreadyRestored)
                        report.recordSkip(f)
                        continue
                    }
                    sendProgress?.stage = "Checking today’s messages…"
                    match = await client.prepare(f, for: .send)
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
                    holds = f.holdKeys(peer: match.id)
                    pending = hasPendingSend(holds)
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
                    if !f.inRecipientPicker {
                        rowResult = f.activeStreak ? .active : (f.restoredToday == nil ? .skipped : .alreadyRestored)
                        report.recordSkip(f)
                        continue
                    }
                    if pending { status = "unconfirmed" }
                }
                if status == "ok" {
                    if pool.isEmpty { pool = settings.builtInMessages().shuffled() }
                    let text = randomize ? (pool.popLast() ?? message) : message
                    guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { notice = "Write a message first."; break }
                    let attempted = String(Date().timeIntervalSince1970)
                    holds.forEach { settings.setString($0, attempted) }
                    submitted = true
                    sendProgress?.stage = "Sending and confirming…"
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
            if status == "network" && !submitted { report.networkFailure = true }
            let outcome = DeliveryOutcome(status: status, submitted: submitted)
            rowResult = SendProgress.Result(outcome)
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
        }
        let finished = results.count + report.covered - skippedBeforeRun
        let interrupted = stop || Task.isCancelled || finished < queue.count
        let success = results.allSatisfy(\.success) && report.restoreIssues == 0 && !interrupted && signedIn
        let summary = report.text(results.compactMap(\.outcome),
                                  stopped: interrupted ? (finished, queue.count) : nil, login: !signedIn)
        progress = summary
        let result = StreakRunResult(runTime: start, duration: String(format: "%.1fs", Date().timeIntervalSince(start)),
            success: success, errorMessage: success ? nil : summary, friendResults: results,
            headline: summary, notes: reminders.isEmpty ? nil : reminders)
        if !settings.addRunResult(result) { notice = "Couldn’t save this run on this device." }
        settings.setLastRun(Date())
        history = settings.getRunHistory()
        await live?.update(checked: finished, total: queue.count)
        if !signedIn { live?.finalPhase = .login }
        else if interrupted { live?.finalPhase = .interrupted }
        else if !success { live?.finalPhase = .attention }
        else { live?.finalPhase = queue.isEmpty ? .idle : .complete }
        if let notification = failureNotice(results, restoreFailures: restoreFailures,
                                            fallback: success || stop ? nil : summary) {
            StreakNotifications.notify(title: "Streak Saver", body: notification, isAlert: true)
        }
    }
}
