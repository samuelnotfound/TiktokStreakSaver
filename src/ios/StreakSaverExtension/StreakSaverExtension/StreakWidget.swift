import SwiftUI
import WidgetKit
import AppIntents

struct StreakStatusEntry: TimelineEntry {
    let date: Date
    let shared: Bool
    let signedIn: Bool
    let total: Int
    let sent: Int
    let due: Int
}

struct StreakStatusProvider: TimelineProvider {
    func placeholder(in context: Context) -> StreakStatusEntry {
        .init(date: .now, shared: true, signedIn: true, total: 8, sent: 6, due: 2)
    }

    func getSnapshot(in context: Context, completion: @escaping (StreakStatusEntry) -> Void) {
        completion(context.isPreview ? placeholder(in: context) : entry())
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<StreakStatusEntry>) -> Void) {
        let current = entry()
        let midnight = Calendar.current.dateInterval(of: .day, for: current.date)?.end ?? current.date.addingTimeInterval(3600)
        completion(.init(entries: [current], policy: .after(min(midnight, current.date.addingTimeInterval(1800)))))
    }

    private func entry() -> StreakStatusEntry {
        let settings = SharedSettings.shared
        let active = !settings.getBool(SharedConstants.authRequiredKey) && CookieImporter.loadExportedCookies().contains {
            $0.name == "sessionid" && !$0.value.isEmpty && ($0.expiresDate ?? .infinity) > Date().timeIntervalSince1970
        }
        let friends = settings.getFriends().filter { $0.isEnabled && !$0.isGroup }
        let sent = friends.filter { $0.lastMessageSent.map(Calendar.current.isDateInToday) == true }.count
        return .init(date: .now, shared: AppGroupSupport.isAvailable, signedIn: active,
                     total: friends.count, sent: sent, due: friends.count - sent)
    }
}

struct StreakWidgetView: View {
    var entry: StreakStatusEntry
    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            Label("Streak Saver", systemImage: "flame.fill")
                .font(.headline).lineLimit(1).minimumScaleFactor(0.7)
            if !entry.shared {
                Text("Open the app. Widget sharing needs the App Group.").font(.caption)
            } else if !entry.signedIn { Text("Log in to TikTok in Streak Saver.").font(.caption) }
            else if entry.total == 0 { Text("Add friends in Streak Saver.").font(.caption) }
            else {
                Text("\(entry.sent) of \(entry.total) sent today").font(.caption).monospacedDigit()
                ProgressView(value: Double(entry.sent), total: Double(entry.total))
                Spacer(minLength: 0)
                if entry.due > 0 {
                    Button(intent: MaintainStreakIntent()) {
                        Text("Send now").font(.caption.bold()).frame(maxWidth: .infinity)
                    }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                } else {
                    Label("All sent", systemImage: "checkmark.circle.fill").font(.subheadline.bold())
                }
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
            .tint(Color(red: 254/255, green: 44/255, blue: 85/255))
    }
}

@main
struct StreakWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "StreakSaverWidget", provider: StreakStatusProvider()) { entry in
            StreakWidgetView(entry: entry).containerBackground(.fill.tertiary, for: .widget)
        }
        .configurationDisplayName("Streak Saver")
        .description("Today’s direct messages and friends still due.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
