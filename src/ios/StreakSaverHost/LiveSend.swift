import ActivityKit
import Foundation

@MainActor
final class LiveSend {
    typealias State = SendActivity.ContentState
    private let activity: Activity<SendActivity>?
    private static let initial = State(phase: .starting, checked: 0, total: 0)
    private var state = LiveSend.initial
    var finalPhase: State.Phase = .interrupted

    init() {
        // A disabled Live Activity must never prevent the Shortcut from running.
        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            activity = nil
            return
        }
        activity = try? Activity.request(
            attributes: SendActivity(),
            content: ActivityContent(state: Self.initial, staleDate: Date.now.addingTimeInterval(120)),
            pushType: nil
        )
    }

    static func clearPrevious() async {
        for previous in Activity<SendActivity>.activities {
            await previous.end(nil, dismissalPolicy: .immediate)
        }
    }

    func update(checked: Int, total: Int) async {
        state = State(phase: .running, checked: checked, total: total)
        await activity?.update(ActivityContent(state: state, staleDate: Date.now.addingTimeInterval(120)))
    }

    func end() async {
        let final = State(phase: finalPhase, checked: state.checked, total: state.total)
        await activity?.end(ActivityContent(state: final, staleDate: nil),
                            dismissalPolicy: .after(Date.now.addingTimeInterval(8)))
    }
}
