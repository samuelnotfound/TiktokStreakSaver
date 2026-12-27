import AppIntents


/// Main-app App Shortcut entry point.
public struct MaintainStreakShortcutIntent: AppIntent {
    public static var title: LocalizedStringResource = "Maintain TikTok Streaks"
    public static var description = IntentDescription(
        "Opens Streak Saver and sends streak messages to your enabled friends. Sign in inside the app first so your TikTok session is available.")
    public static var openAppWhenRun: Bool = true

    public init() {}

    public func perform() async throws -> some IntentResult {
        await StreakStore.shared.run(scheduled: true)
        return .result()
    }
}

public struct EveningCheckIntent: AppIntent {
    public static var title: LocalizedStringResource = "Check Streak Replies"
    public static var description = IntentDescription("Check for missed replies and send to enabled groups with no activity today.")
    public static var openAppWhenRun: Bool = true
    public init() {}
    public func perform() async throws -> some IntentResult {
        await StreakStore.shared.run(evening: true, scheduled: true)
        return .result()
    }
}
