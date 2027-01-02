import Foundation

do {
    func issue(_ ids: [String], supported: Bool = true, enabled: Bool = true) -> String? {
        ShortcutReport.availability(bundleID: "app.test", widgetIDs: ids, supported: supported, enabled: enabled)
    }
    let widget = ["app.test.widget"]
    precondition(issue(widget) == nil)
    precondition(issue([])?.contains("extension is missing") == true)
    precondition(issue(["app.test2.widget"])?.contains("identifiers") == true)
    precondition(issue(widget, supported: false)?.contains("missing Live Activity support") == true)
    precondition(issue(widget, enabled: false)?.contains("iPhone Settings") == true)
    var report = ShortcutReport(started: Date(), issue: issue([]))
    precondition(report.message.contains("didn’t record a result"))
    report.result = "All set for today."
    let saved = try JSONEncoder().encode(report)
    let reopened = try JSONDecoder().decode(ShortcutReport.self, from: saved)
    precondition(reopened.message.hasPrefix("All set for today.\n") && reopened.message.contains("extension"))
    precondition(ShortcutReport(started: Date(), result: "Done", issue: nil).message == "Done")
}

do {
    var run = SendProgress(names: ["a", "b", "c"])
    precondition(run.caption(at: 1) == "Queued" && run.percent == 0)
    run.results.append(.skipped)
    run.stage = "Restoring streak…"
    precondition(run.caption(at: 0) == "Already messaged today" && run.caption(at: 1) == run.stage)
    run.results.append(.restored)
    run.results.append(SendProgress.Result(.unconfirmed))
    precondition(run.checked == 3 && run.percent == 100 && run.caption(at: 2) == "Check TikTok")
    precondition(SendProgress.Result(.held) == .uncertain && SendProgress.Result(.confirmed) == .sent)
}

for (days, rgb) in [(3, 0xff9500), (29, 0xff9500), (30, 0xff4b2b), (99, 0xff4b2b),
                    (100, 0xff3d8b), (199, 0xff3d8b), (200, 0xa45cff), (299, 0xa45cff),
                    (300, 0x2f9bff), (1000, 0x2f9bff)] {
    precondition(flameRGB(days: days, fading: false) == rgb)
    precondition(flameRGB(days: days, fading: true) == 0x8b8f96)
}
print("Flame color tiers and fading overrides passed.")

do {
    let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let first = PhotoFiles(root: root)
    let picture = Data([42, 63])
    first.write("12", data: picture)
    let restarted = PhotoFiles(root: root)
    precondition(restarted.read("12") == picture && restarted.read("13") == nil)
    restarted.write("12", data: Data())
    restarted.write("12", data: Data(count: 262145))
    precondition(restarted.read("12") == picture)
    restarted.write("../outside", data: picture)
    precondition(!FileManager.default.fileExists(atPath: root.appendingPathComponent("outside.jpg").path))
    restarted.write("12", data: Data([5]))
    precondition(restarted.read("12") == Data([5]))
    restarted.write("13", data: picture)
    restarted.remove("12")
    precondition(restarted.read("12") == nil && restarted.read("13") == picture)
    restarted.clear()
    precondition(PhotoFiles(root: root).read("13") == nil)
    print("Photo persistence, replacements, ID isolation, removal and sign-out passed.")
}

var localDay = Calendar(identifier: .gregorian)
localDay.timeZone = TimeZone(identifier: "America/New_York")!
for (month, day, hours) in [(3, 8, 23), (11, 1, 25)] {
    let start = localDay.date(from: DateComponents(year: 2026, month: month, day: day))!
    let end = nextActivityDay(after: start, calendar: localDay)
    precondition(end.timeIntervalSince(start) == Double(hours * 3600))
    precondition(nextActivityDay(after: end.addingTimeInterval(-0.5), calendar: localDay) == end)
}
precondition(restoreOutcome("ok") == "Streak restored")
precondition(restoreOutcome("ineligible").contains("eligible"))
precondition(restoreOutcome("network").contains("No restore was requested"))
precondition(restoreOutcome("unconfirmed").contains("not confirmed"))
print("Refresh follows local midnight on 23- and 25-hour days. Restore results distinguish uncertain attempts.")

func entry(_ id: String, _ handle: String, end: Int64 = 4_000_000_000) -> StreakDirectory.Entry {
    .init(id: id, username: handle, name: "A friend", remaining: 2, avatar: nil, reason: nil,
          days: 18, active: 3_999_000_000, end: end, until: end + 3600)
}

let data = StreakDirectory(account: nil, available: true,
                           friends: [entry("12", "river"), entry("13", "avery"), entry("14", "old", end: 1)],
                           skipped: 0, missing: [])
var saved: [FriendConfig] = []
var excluded = Set(["excluded_streak_12", "excluded_streak_handle_avery", "excluded_streak_14"])
var skipped = 0
func importChats(_ manual: Bool) -> Int {
    data.merge(into: &saved, skipped: &skipped, includeRemoved: manual, excluded: { excluded.contains($0) },
               clear: { excluded.remove($0) }, renamed: { _ in })
}
precondition(importChats(false) == 0 && saved.isEmpty)
precondition(importChats(true) == 2 && saved.count == 2)
precondition(excluded == Set(["excluded_streak_14"]))
precondition(data.photoTargets(in: saved).map(\.id) == saved.map(\.id))
let fullList = StreakDirectory(account: nil, available: true,
    friends: (101...112).map { entry(String($0), "friend\($0)") }, skipped: 0, missing: [])
var newRows = [FriendConfig]()
var ignoredRows = 0
_ = fullList.merge(into: &newRows, skipped: &ignoredRows, includeRemoved: true, excluded: { _ in false },
                   clear: { _ in }, renamed: { _ in })
precondition(fullList.photoTargets(in: newRows).count == 12)
precondition(fullList.photoTargets(in: []).isEmpty)
let omittedFriend = saved[0]
let warm = fullList.photoTargets(in: [omittedFriend, FriendConfig(group: true)] + newRows)
precondition(warm.count == 13 && warm.last?.id == omittedFriend.id)
precondition(warm.prefix(12).map(\.id) == newRows.map(\.id))
saved[0].isEnabled = false
saved[0].displayName = "Favorite"
let legacyFields = ["ok", "12", "river", "0", "0", "0", "18", "0", "0", "0", "-1"]
precondition(ChatSnapshot(legacyFields)?.savedDM == nil)
saved[0].activity = ChatSnapshot(legacyFields + ["verified-chat"])
let encodedFriend = try JSONEncoder().encode(saved[0])
let restoredFriend = try JSONDecoder().decode(FriendConfig.self, from: encodedFriend)
precondition(restoredFriend.activity?.savedDM == "verified-chat")
precondition(importChats(true) == 0 && saved.count == 2)
precondition(saved[0].activity?.savedDM == "verified-chat")
precondition(!saved[0].discardInvalidDM(after: "network"))
precondition(saved[0].discardInvalidDM(after: "rejected"))
precondition(saved[0].activity?.savedDM == nil)
precondition(!saved[0].isEnabled && saved[0].displayName == "Favorite")
saved.removeAll()
excluded.insert("excluded_streak_12")
excluded.insert("excluded_streak_13")
precondition(importChats(false) == 0 && importChats(true) == 2)
saved[1].tikTokID = "77"
precondition(importChats(true) == 0 && skipped == 1 && saved[1].tikTokID == "77")
print("Manual re-import, automatic exclusions, expiry, duplicate and identity checks passed.")

let imported = ChatSnapshot(importing: data.friends[0], previous: nil)
var detail = FriendConfig(group: false)
detail.username = "hidden_handle"
precondition(detail.listName == "@hidden_handle" && detail.restoreLabel == nil)
detail.displayName = "Sunny"
detail.activity = imported
precondition(detail.listName == "Sunny" && detail.restoreLabel == "2 restores left")
detail.activity?.remaining = 1
precondition(detail.restoreLabel == "1 restore left")
detail.activity?.remaining = 0
precondition(detail.restoreLabel == "0 restores left")
detail.lastMessageSent = Date()
precondition(detail.detailStatus == "Waiting for a reply")
detail.isGroup = true
precondition(detail.restoreLabel == nil)
precondition(imported.subtitle(group: false).isEmpty)
precondition(imported.subtitle(group: false, sentToday: true) == "Waiting for a reply")
var yellow = FriendConfig(group: false)
yellow.activity = imported
precondition(yellow.live && !yellow.fading && !yellow.sentToday && !yellow.inRecipientPicker)
let plain = FriendConfig(group: false)
var gray = FriendConfig(group: false)
gray.activity = ChatSnapshot(["ok", "13", "avery", "0", "0", "0", "18", "1", "4000000000", "0", "-1"])
precondition(gray.fading && gray.inRecipientPicker)
var disabled = FriendConfig(group: false)
disabled.isEnabled = false
var sent = FriendConfig(group: false)
sent.lastMessageSent = Date()
let choices = [plain, yellow, gray, disabled, FriendConfig(group: true), sent]
precondition(choices.filter(\.inRecipientPicker).map(\.id) == [plain.id, gray.id, choices[4].id])
precondition(choices.map(\.friendSection) == [.other, .active, .fading, .disabled, .other, .other])
var paused = gray
paused.isEnabled = false
precondition(paused.friendSection == .disabled && !paused.inRecipientPicker)
paused.activity = imported
precondition(paused.friendSection == .disabled)
paused.isEnabled = true
precondition(paused.friendSection == .active)
gray.activity = imported
precondition(!gray.inRecipientPicker && !gray.sentToday)
print("Choose chats excludes yellow streaks even with an incomplete inbox.")
let now = String(Int64(Date().timeIntervalSince1970))
let fields = ["ok", "12", "river", now, "0", now, "-1", "0", "0", "0", "-1"]
let waiting = ChatSnapshot(fields, previous: imported)!
let numericFriend = try JSONDecoder().decode(FriendConfig.self, from: Data(#"{"TikTokId":9007199254740993}"#.utf8))
precondition(numericFriend.tikTokID == "9007199254740993")
var badge = FriendConfig(group: false)
badge.username = "river"
badge.lastMessageSent = Date()
precondition(badge.todayAction == nil)
badge.applyActivity(waiting)
precondition(badge.todayAction == "Message sent today")
let eventFields = legacyFields + ["verified-chat", "1", now]
let event = ChatSnapshot(eventFields, previous: waiting)!
badge.applyActivity(event)
precondition(!badge.sentToday && badge.todayAction == "Streak restored today")
precondition(ChatSnapshot(legacyFields + ["verified-chat", "1", "invalid"]) == nil)
badge.activity = ChatSnapshot(importing: entry("12", "river"), previous: event)
precondition(badge.restoredToday != nil)
badge.applyActivity(ChatSnapshot(fields, previous: badge.activity)!)
precondition(badge.todayAction == "Sent and restored today")
var yesterday = badge
yesterday.activity?.restored = .distantPast
yesterday.activity?.verifiedMine = .distantPast
precondition(yesterday.todayAction == nil)
precondition(badge.matchStatus(peer: "12", name: "RIVER", friends: [badge]) == "ok")
precondition(badge.matchStatus(peer: "0", name: "river", friends: [badge]) == "mismatch")
precondition(badge.matchStatus(peer: "12", name: "river", friends: saved) == "duplicate")
badge.avatar = "old"
precondition(!badge.changeTarget("RIVER") && badge.restoredToday != nil)
precondition(badge.changeTarget("second") && badge.activity == nil && badge.lastMessageSent == nil && badge.avatar == nil)
badge.tikTokID = "12"
precondition(!badge.changeTarget("other") && badge.username == "second")
precondition(badge.matchStatus(peer: "13", name: "second", friends: [badge]) == "mismatch")
print("A send and a restore have independent daily checks. Editing an unlinked target resets its activity.")
precondition(waiting.subtitle(group: false) == "Waiting for a reply")
precondition(waiting.days == imported.days && waiting.remaining == nil)
precondition(waiting.subtitle(group: true) == "Active today")
let localStart = Calendar.current.startOfDay(for: Date())
let priorDay = Int64(Calendar.current.date(byAdding: .day, value: -1, to: localStart)!.timeIntervalSince1970)
var missedDay = FriendConfig(group: false)
func priorHistory(_ values: String, complete: String = "1") -> ChatSnapshot? {
    ChatSnapshot(["ok", "13", "user", "0", "0", "0", "-1", "0", "0", "0", "-1", "chat", complete, "", values])
}
missedDay.activity = priorHistory("1,\(priorDay),1")
precondition(missedDay.yesterdayLabel == "Failed to reply yesterday")
missedDay.activity = priorHistory("1,1,\(priorDay)")
precondition(missedDay.yesterdayLabel == "You didn’t reply yesterday")
missedDay.activity = priorHistory("1,\(priorDay),\(priorDay)")
precondition(missedDay.yesterdayLabel == nil)
missedDay.activity = priorHistory("\(priorDay),\(priorDay),0")
precondition(missedDay.yesterdayLabel == nil)
missedDay.activity = priorHistory("1,1,\(priorDay)", complete: "0")
precondition(missedDay.yesterdayLabel == nil)
var groupChat = FriendConfig(group: true)
let groupNow = String(Int(Date().timeIntervalSince1970))
groupChat.activity = ChatSnapshot(["ok", "", "", "0", groupNow, groupNow, "-1", "0", "0", "0", "-1"])
precondition(groupChat.activity?.activeToday == true && groupChat.inRecipientPicker && !groupChat.canRestore)
groupChat.activity?.mine = Date()
precondition(!groupChat.inRecipientPicker && RunSummary([groupChat]).alreadySent == 1)
groupChat.activity = nil
groupChat.lastMessageSent = Date()
precondition(!groupChat.needsSendCheck(autoRestore: true))
groupChat.isEnabled = false
groupChat.lastMessageSent = nil
precondition(!groupChat.inRecipientPicker)
print("Only my outgoing messages skip an enabled group.")
var answered = fields
answered[4] = now
var progressFriends = (1...12).map { n -> FriendConfig in
    var f = FriendConfig(group: false)
    let dm = n <= 6 ? answered : fields
    f.activity = ChatSnapshot(dm + ["verified", "1"], previous: imported)
    return f
}
let daily = DailyProgress(progressFriends)
precondition(daily.streaks == 12 && daily.waiting == 0)
precondition(daily.active == 12)
for scope in [RefreshScope.automatic, .importStreaks, .streaks] {
    precondition(scope.activityID == nil)
}
let explicitActivity = RefreshScope.activity(progressFriends[0].id)
precondition(progressFriends.filter { $0.id == explicitActivity.activityID }.count == 1)
precondition(choices.filter { $0.needsSendCheck(autoRestore: true) }.map(\.id) == [plain.id, gray.id, choices[4].id])
precondition(progressFriends.allSatisfy { $0.todayLabel == nil })
var statusRow = choices[2]
statusRow.activity?.verifiedMine = Date()
precondition(statusRow.todayLabel == "Sent")
statusRow.activity?.restored = Date()
precondition(statusRow.todayLabel == "Sent · Restored")
statusRow.activity?.verifiedMine = nil
precondition(statusRow.todayLabel == "Restored")
statusRow.isEnabled = false
precondition(statusRow.todayLabel == nil)
var restoreOnly = FriendConfig(group: false)
restoreOnly.lastMessageSent = Date()
restoreOnly.tikTokID = "13"
restoreOnly.activity = ChatSnapshot(["ok", "13", "avery", "0", "0", "0", "18", "1", "2", "4000000000", "1"])
precondition(restoreOnly.canRestore && !restoreOnly.inRecipientPicker)
precondition(restoreOnly.needsSendCheck(autoRestore: true) && !restoreOnly.needsSendCheck(autoRestore: false))
var oneFading = progressFriends
oneFading[0].activity = choices[2].activity
precondition(oneFading.filter { $0.needsSendCheck(autoRestore: true) }.map(\.id) == [oneFading[0].id])
oneFading[0].activity?.mine = Date()
precondition(!oneFading[0].needsSendCheck(autoRestore: true))
print("12 refreshed friends, zero history reads. Only a fading friend without an outgoing message needs a send check.")
// The restored friend still owes a reply. Home only counts the eleven gray flames.
var afterMidnight = progressFriends
afterMidnight[0].activity = progressFriends[6].activity
precondition(afterMidnight[0].activity?.waiting == true)
for i in 1..<afterMidnight.count {
    afterMidnight[i].activity = ChatSnapshot(["ok", String(i), "test", "0", "0", "0", "18", "1", "4000000000", "0", "1", "", "1"])
}
let summary = DailyProgress(afterMidnight)
precondition(summary.streaks == 12 && summary.active == 1 && summary.waiting == 11)
afterMidnight[1].activity = imported
precondition(DailyProgress(afterMidnight).waiting == 10)
progressFriends[6].activity?.completeDay = false
progressFriends[8].activity?.verifiedMine = nil
progressFriends[8].lastMessageSent = Date()
progressFriends[9].activity?.verifiedMine = .distantPast
progressFriends[10].isGroup = true
progressFriends[11].activity = nil
let partialDay = DailyProgress(progressFriends)
precondition(partialDay.streaks == 10 && partialDay.active == 10 && partialDay.waiting == 0)
precondition(DailyProgress([restoreOnly]).streaks == 1 && DailyProgress([restoreOnly]).waiting == 1)
var activityFriend = FriendConfig(group: false)
activityFriend.activity = ChatSnapshot(answered)
activityFriend.lastMessageSent = .distantPast
let shownTime = Date(timeIntervalSince1970: TimeInterval(now)!).formatted(date: .omitted, time: .shortened)
precondition(activityFriend.replyToday?.activityTime == shownTime)
precondition(activityFriend.lastOutgoing?.activityTime == shownTime)
precondition(Calendar.current.date(byAdding: .day, value: -1, to: Date())!.activityTime.contains(" · "))
precondition(!activityFriend.retryActivity(after: "account"))
activityFriend.tikTokID = "12"
precondition(activityFriend.retryActivity(after: "account"))
precondition(!activityFriend.retryActivity(after: "ok", peer: "12", snapshot: waiting))
precondition(!activityFriend.retryActivity(after: "ok", peer: "13", snapshot: waiting))
precondition(!activityFriend.retryActivity(after: "ok", peer: "12", snapshot: activityFriend.activity))
let freshRead = ChatSnapshot(answered + ["", "1"], previous: waiting)!
precondition(!activityFriend.retryActivity(after: "ok", peer: "12", snapshot: freshRead))
precondition(freshRead.bothWroteToday && freshRead.dayChecked)
var fadingChats = (1...5).map { index -> FriendConfig in
    var f = FriendConfig(group: false)
    f.activity = ChatSnapshot(["ok", String(index), "test", now, "0", now, "9", "1", "4000000000", "0", "1", "", index <= 3 ? "1" : "0"])
    return f
}
precondition(fadingChats.allSatisfy(\.fading))
let beforeRetry = DailyProgress(fadingChats)
precondition(beforeRetry.active == 0)
precondition(beforeRetry.waiting == 5)
precondition(fadingChats.allSatisfy { !$0.needsSendCheck(autoRestore: true) })
var restoredGray = gray
restoredGray.activity?.restored = Date()
precondition(!restoredGray.needsSendCheck(autoRestore: true))
fadingChats[3].activity = freshRead
fadingChats[4].activity?.completeDay = true
let afterRetry = DailyProgress(fadingChats)
precondition(afterRetry.waiting == 4)
print("Home counts gray flames independently of messages and pending checks.")
for code in ["login", "membership", "mismatch", "rejected", "duplicate", "ambiguous"] {
    precondition(!activityFriend.retryActivity(after: code))
}
activityFriend.isGroup = true
precondition(!activityFriend.retryActivity(after: "account") && activityFriend.replyToday == nil)
print("Activity times match and read retries respect identity and membership.")
print("Waiting includes every gray streak, even with an incomplete chat check.")
precondition(ChatSnapshot(answered)!.subtitle(group: false) == "Last from them · " + shownTime)
var friendWroteFirst = answered
friendWroteFirst[3] = "0"
precondition(ChatSnapshot(friendWroteFirst)!.subtitle(group: false) == "Last from them · " + shownTime)
print("Waiting, incoming messages, group and missing streak data checks passed.")

var incomplete = fields
incomplete[6] = "0"
precondition(ChatSnapshot(incomplete, previous: imported)!.days == imported.days)
precondition(ChatSnapshot(incomplete, previous: imported)!.remaining == nil)

let oldName = saved[0].username
saved[0].activity = waiting
let changed = StreakDirectory.Entry(id: "12", username: "", name: "", remaining: 1,
    avatar: nil, reason: nil, days: 44, active: 3_999_000_000, end: 4_000_000_000, until: 4_000_003_600)
let refreshedIDs = StreakDirectory.refreshCounts([changed], in: &saved)
precondition(refreshedIDs == [saved[0].id])
precondition(StreakDirectory.refreshCounts([changed, changed], in: &saved).isEmpty)
precondition(saved[0].activity?.days == 44 && saved[0].username == oldName)
precondition(saved[0].activity?.mine == waiting.mine && saved[1].activity?.days == 18)
print("Saved streaks refresh independently of profile and inbox lookups.")

let photoEntry = StreakDirectory.Entry(id: "12", username: "river", name: "River", remaining: 1,
    avatar: "https://example.test/new", reason: nil, days: 44, active: 3_999_000_000, end: 4_000_000_000, until: 4_000_003_600)
let photos = StreakDirectory(account: nil, available: true, friends: [photoEntry], skipped: 0, missing: [])
let previousID = saved[0].id
saved.removeAll()
excluded.insert("excluded_streak_12")
precondition(!data.missingPhoto(in: saved))
precondition(importChats(true) == 2 && saved[0].id != previousID)
precondition(data.missingPhoto(in: saved))
func refreshPhoto() {
    _ = photos.merge(into: &saved, skipped: &skipped, includeRemoved: false,
                     excluded: { _ in false }, clear: { _ in }, renamed: { _ in })
}
refreshPhoto()
precondition(!photos.missingPhoto(in: saved) && saved[0].avatar == photoEntry.avatar)
precondition(importChats(true) == 0 && saved[0].avatar == photoEntry.avatar)
print("Re-import retries missing photos and keeps a verified photo on partial results.")

let blocked = DeliveryOutcome(status: "inbox", submitted: false)
precondition(DeliveryOutcome.summary(Array(repeating: blocked, count: 4)) == "4 not sent")
precondition(DeliveryOutcome(status: "unconfirmed", submitted: true) == .unconfirmed)
precondition(DeliveryOutcome(status: "unconfirmed", submitted: false) == .held)
precondition(DeliveryOutcome(status: "ok", submitted: true) == .confirmed)
precondition(DeliveryOutcome(status: "rejected", submitted: true) == .rejected)
func retryFixture(_ friend: FriendConfig, _ outcome: DeliveryOutcome, at date: Date = Date()) -> StreakRunResult {
    let sent = outcome == .confirmed || outcome == .accepted
    let detail = FriendMessageResult(friendId: friend.id, username: friend.target, success: sent,
                                    errorMessage: sent ? nil : "Check failed", timestamp: date, outcome: outcome)
    return StreakRunResult(runTime: date, success: sent, friendResults: [detail])
}
let lastFailed = retryFixture(plain, .notSent)
let lastGroup = retryFixture(choices[4], .rejected)
let retryList = [lastGroup, lastFailed, retryFixture(disabled, .notSent), retryFixture(sent, .rejected)]
precondition(retryableIDs(choices, history: retryList, held: { _ in false }) == [plain.id, choices[4].id])
precondition(retryableIDs(choices, history: retryList, held: { $0.isGroup }) == [plain.id])
precondition(retryableIDs(choices, history: [retryFixture(plain, .notSent, at: .distantPast)], held: { _ in false }).isEmpty)
for outcome in [DeliveryOutcome.confirmed, .accepted, .held, .unconfirmed] {
    let retry = [retryFixture(plain, outcome), lastFailed]
    precondition(retryableIDs(choices, history: retry, held: { _ in false }).isEmpty)
}
let successful = retryFixture(sent, .confirmed)
precondition(failureNotice(successful.friendResults, restoreFailures: [], fallback: nil) == nil)
precondition(failureNotice(lastFailed.friendResults, restoreFailures: [], fallback: nil)?.contains(plain.target) == true)
print("Retry failed excludes covered, unconfirmed, held and out-of-date attempts.")
var onlyActive = RunSummary()
onlyActive.active = 12
precondition(onlyActive.text([]) == "🔥 12 streaks active. Nothing to send.")
var mixedReport = RunSummary()
mixedReport.active = 3
mixedReport.alreadySent = 3
precondition(mixedReport.text(Array(repeating: .confirmed, count: 6)) ==
    "🔥 3 active streaks skipped\n✓ 6 messages sent\n↗ 3 already messaged today")
var restoreReport = RunSummary()
restoreReport.restored = 1
precondition(restoreReport.text([]) == "↻ 1 streak restored")
precondition(RunSummary().text([.held]) == "1 on hold after an unconfirmed send")
precondition(RunSummary().text([.notSent, .confirmed, .unconfirmed]) == "✓ 1 message sent\n1 failed\n1 send unconfirmed")
precondition(RunSummary().text([], stopped: (6, 12)) == "Run stopped. 6 of 12 chats checked.")
precondition(RunSummary().text([], login: true) == "Log in to TikTok again to continue.")
var offlineReport = RunSummary()
offlineReport.networkFailure = true
precondition(offlineReport.text([]) == "Couldn’t reach TikTok.")
let runScope = [sent, yellow, disabled, restoreOnly]
precondition(RunSummary(runScope, queued: [restoreOnly.id]).covered == 2)
precondition(RunSummary(runScope, queued: [restoreOnly.id], selection: [yellow.id]).active == 1)
precondition(RunSummary(runScope, queued: [restoreOnly.id], selection: [restoreOnly.id]).covered == 0)
print("Run summaries, selected recipients, held sends and stopped checks passed.")

let legacyFailure = FriendMessageResult(friendId: "a", username: "sample", success: false,
    errorMessage: "Only part of the inbox loaded.", timestamp: Date())
let legacyRun = StreakRunResult(runTime: Date(), success: false,
    errorMessage: "0 of 4 messages confirmed", friendResults: Array(repeating: legacyFailure, count: 4))
let encoded = try JSONEncoder().encode(legacyRun)
let decoded = try JSONDecoder().decode(StreakRunResult.self, from: encoded)
precondition(decoded.displaySummary == "4 not sent" && decoded.friendResults.first!.detail.hasPrefix("Not sent."))
print("A failed inbox lookup is distinct from an unconfirmed submission, including earlier run history.")

precondition(DeliveryOutcome.summary([.notSent, .confirmed, .unconfirmed, .confirmed]) ==
    "2 confirmed \u{00B7} 1 not sent \u{00B7} 1 unconfirmed")

var plainReceipt = FriendConfig(group: false)
plainReceipt.username = "river"
precondition(plainReceipt.listName == "@river" && plainReceipt.photoInitial == "R")
plainReceipt.activity = ChatSnapshot(legacyFields)
plainReceipt.activity?.accepted = Date()
plainReceipt.activity?.mine = Date()
precondition(!plainReceipt.live && plainReceipt.todayAction == "Accepted by TikTok today")
precondition(!plainReceipt.inRecipientPicker && plainReceipt.activity?.verifiedToday == false)
precondition(DeliveryOutcome(status: "accepted", submitted: true) == .accepted)
precondition(DeliveryOutcome.summary([.accepted]) == "1 accepted by TikTok")
let reminderOnly = StreakRunResult(runTime: Date(), success: true, friendResults: [],
    headline: "Evening check", notes: ["Waiting for a reply"])
let reportData = try SharedJsonCodec.encoder.encode(reminderOnly)
let decodedReport = try SharedJsonCodec.decoder.decode(StreakRunResult.self, from: reportData)
precondition(decodedReport.displaySummary == "Evening check" && decodedReport.notes == reminderOnly.notes)
print("Receipts without streaks and reminder-only run details passed.")

let receiptOnly = ChatSnapshot(legacyFields + ["verified", "0"], historyRead: false)!
precondition(receiptOnly.checked.timeIntervalSince1970 == 0 && !receiptOnly.dayChecked)
let retained = ChatSnapshot(legacyFields + ["verified", "0"], previous: freshRead, historyRead: false)!
precondition(retained.checked == freshRead.checked && retained.completeDay == freshRead.completeDay)
