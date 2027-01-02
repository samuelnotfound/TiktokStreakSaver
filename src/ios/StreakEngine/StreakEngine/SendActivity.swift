import ActivityKit

// Shared with the widget extension. No recipients, messages or session data.
struct SendActivity: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        enum Phase: String, Codable {
            case starting = "Checking streaks"
            case running = "Sending messages"
            case complete = "Run complete"
            case idle = "Nothing to send"
            case attention = "Check last run"
            case interrupted = "Run interrupted"
            case login = "Sign in required"
        }

        let phase: Phase
        let checked: Int
        let total: Int
    }
}
