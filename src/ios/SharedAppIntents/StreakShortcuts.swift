import AppIntents

public struct StreakShortcuts: AppShortcutsProvider {
    public static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: MaintainStreakShortcutIntent(),
            phrases: [
                "Maintain TikTok streaks with \(.applicationName)",
                "Send streak messages with \(.applicationName)",
                "Run streak saver with \(.applicationName)"
            ],
            shortTitle: "Maintain Streaks",
            systemImageName: "flame.fill")
        AppShortcut(intent: EveningCheckIntent(),
                    phrases: ["Check replies with \(.applicationName)"],
                    shortTitle: "Evening check", systemImageName: "moon.stars")
    }
}
