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

    init?(_ fields: [String], previous: ChatSnapshot? = nil) {
        let values = fields.dropFirst(3).compactMap { Int64($0) }
        guard values.count == 8 else { return nil }
        func date(_ index: Int) -> Date { Date(timeIntervalSince1970: TimeInterval(values[index])) }
        mine = date(0)
        theirs = date(1)
        last = date(2)
        // A chat read can succeed while the streak service is unavailable.
        if values[3] < 0, let old = previous {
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
        checked = Date()
    }
    var wroteToday: Bool { Calendar.current.isDateInToday(mine) }
    var activeToday: Bool { Calendar.current.isDateInToday(last) }
    var waiting: Bool { wroteToday && !Calendar.current.isDateInToday(theirs) }
    var restoreDeadline: Date? {
        days >= 3 && ended.timeIntervalSince1970 > 0 && ended <= Date() && restoreUntil > Date() ? restoreUntil : nil
    }
    func subtitle(group: Bool, sentToday: Bool = false) -> String {
        if !group, let deadline = restoreDeadline {
            return "Restore by " + deadline.formatted(date: .abbreviated, time: .shortened)
        }
        if group {
            if activeToday || sentToday { return "Active today" }
        } else {
            if Calendar.current.isDateInToday(theirs) {
                return "Replied " + theirs.formatted(date: .omitted, time: .shortened)
            }
            if sentToday || wroteToday { return "Waiting for a reply" }
        }
        guard checked.timeIntervalSince1970 > 0 else { return "Activity unavailable" }
        if !Calendar.current.isDateInToday(checked) {
            return "Last checked " + checked.formatted(date: .abbreviated, time: .shortened)
        }
        return group ? "Quiet at last check" : "No messages today"
    }
}
