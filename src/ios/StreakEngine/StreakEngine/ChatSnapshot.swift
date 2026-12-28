import Foundation

struct ChatSnapshot: Codable {
    var mine: Date
    let theirs: Date
    var last: Date
    let days: Int
    let activeBefore: Date
    let ended: Date
    let restoreUntil: Date
    var remaining: Int?
    let checked: Date

    init?(_ fields: [String]) {
        let values = fields.dropFirst(3).compactMap { Int64($0) }
        guard values.count == 8 else { return nil }
        func date(_ index: Int) -> Date { Date(timeIntervalSince1970: TimeInterval(values[index])) }
        mine = date(0)
        theirs = date(1)
        last = date(2)
        days = Int(values[3])
        activeBefore = date(4)
        ended = date(5)
        restoreUntil = date(6)
        remaining = values[7] >= 0 ? Int(values[7]) : nil
        checked = Date()
    }
    var wroteToday: Bool { Calendar.current.isDateInToday(mine) }
    var activeToday: Bool { Calendar.current.isDateInToday(last) }
    var waiting: Bool { wroteToday && !Calendar.current.isDateInToday(theirs) }
    var restoreDeadline: Date? {
        days >= 3 && ended.timeIntervalSince1970 > 0 && ended <= Date() && restoreUntil > Date() ? restoreUntil : nil
    }
    func subtitle(group: Bool) -> String {
        if let deadline = restoreDeadline { return "Restore by " + deadline.formatted(date: .abbreviated, time: .shortened) }
        if checked.timeIntervalSince1970 == 0 { return "Checking replies…" }
        if !Calendar.current.isDateInToday(checked) { return "Last checked " + checked.formatted(date: .abbreviated, time: .shortened) }
        if group { return activeToday ? "Active today" : "Quiet at last check" }
        if waiting { return "Waiting for a reply" }
        if Calendar.current.isDateInToday(theirs) { return "Replied " + theirs.formatted(date: .omitted, time: .shortened) }
        return "No messages today"
    }
}
