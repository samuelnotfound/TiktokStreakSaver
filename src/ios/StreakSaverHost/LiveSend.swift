import ActivityKit
import Foundation

@MainActor
final class LiveSend {
    typealias State = SendActivity.ContentState
    private let activity: Activity<SendActivity>?
    private static let initial = State(phase: .starting, checked: 0, total: 0)
    private var state = LiveSend.initial
    private(set) var issue: String?
    var finalPhase: State.Phase = .interrupted

    // Check the installed package, since a signing tool may drop or rename extensions.
    static var availabilityIssue: String? {
        let app = Bundle.main
        let plugIns = app.bundleURL.appendingPathComponent("PlugIns")
        let extensions = (try? FileManager.default.contentsOfDirectory(at: plugIns,
            includingPropertiesForKeys: nil)) ?? []
        let widgetIDs = extensions.filter { $0.pathExtension == "appex" }.compactMap { url -> String? in
            guard let bundle = Bundle(url: url),
                  let info = bundle.infoDictionary?["NSExtension"] as? [String: Any],
                  info["NSExtensionPointIdentifier"] as? String == "com.apple.widgetkit-extension"
            else { return nil }
            return bundle.bundleIdentifier
        }
        return ShortcutReport.availability(bundleID: app.bundleIdentifier ?? "", widgetIDs: widgetIDs,
            supported: app.object(forInfoDictionaryKey: "NSSupportsLiveActivities") as? Bool == true,
            enabled: ActivityAuthorizationInfo().areActivitiesEnabled)
    }

    init() {
        // Request immediately while handling the LiveActivityIntent. Don't wait for
        // earlier activities, a profile import or a network call to finish first.
        let previous = Activity<SendActivity>.activities
        if let reason = Self.availabilityIssue {
            issue = reason
            activity = nil
        } else {
            do {
                activity = try Activity.request(attributes: SendActivity(),
                    content: ActivityContent(state: Self.initial, staleDate: .now.addingTimeInterval(120)),
                    pushType: nil)
            } catch {
                activity = nil
                issue = Self.explain(error)
            }
        }
        // Only retire the previous run, never the one just requested.
        Task {
            for old in previous { await old.end(nil, dismissalPolicy: .immediate) }
        }
    }

    private static func explain(_ error: Error) -> String {
        guard let reason = error as? ActivityAuthorizationError else {
            return "iOS couldn’t start the Live Activity. \(error.localizedDescription)"
        }
        switch reason {
        case .denied:
            return "Turn on Live Activities for Streak Saver in iPhone Settings."
        case .unsupported:
            return "This device doesn’t support Live Activities."
        case .unentitled, .unsupportedTarget:
            return "iOS rejected this installation. Sign the app and its widget extension together."
        case .visibility:
            return "iOS refused the background Live Activity. Check the Shortcut action in Daily automation."
        case .globalMaximumExceeded, .targetMaximumExceeded:
            return "iOS has too many Live Activities. Dismiss an older one."
        default:
            return "iOS couldn’t start the Live Activity. \(error.localizedDescription)"
        }
    }

    func update(checked: Int, total: Int) async {
        state = State(phase: .running, checked: checked, total: total)
        await activity?.update(ActivityContent(state: state, staleDate: .now.addingTimeInterval(120)))
    }

    func end() async {
        let final = State(phase: finalPhase, checked: state.checked, total: state.total)
        // A quick all-skipped run can finish before the user reaches the Lock Screen.
        await activity?.end(ActivityContent(state: final, staleDate: nil),
                            dismissalPolicy: .after(.now.addingTimeInterval(120)))
    }
}
