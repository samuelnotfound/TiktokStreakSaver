import AppIntents
import ActivityKit


/// Main-app App Shortcut entry point.
public struct MaintainStreakShortcutIntent: LiveActivityIntent {
    public static var title: LocalizedStringResource = "Maintain TikTok Streaks"
    public static var description = IntentDescription(
        "Checks enabled chats in the background and shows progress in a Live Activity when available.")
    public static var openAppWhenRun: Bool = false
    public static var authenticationPolicy: IntentAuthenticationPolicy { .alwaysAllowed }

    public init() {}

    public func perform() async throws -> some IntentResult {
        await StreakStore.shared.run(scheduled: true)
        return .result()
    }
}
