import AppIntents


/// Widget extension entry point. Queues a run for the main app.
public struct MaintainStreakIntent: AppIntent {
    public static var title: LocalizedStringResource = "Send from widget"
    public static var isDiscoverable: Bool { false }
    public static var description = IntentDescription(
        "Opens Streak Saver and sends streak messages to your enabled friends. Sign in inside the app first so your TikTok session is available.")
    public static var openAppWhenRun: Bool = true

    public init() {}

    public func perform() async throws -> some IntentResult {
        #if STREAK_APP
        await StreakStore.shared.run()
        #else
        PendingStreakRun.request()
        #endif
        return .result()
    }
}
