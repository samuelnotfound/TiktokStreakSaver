import ActivityKit
import SwiftUI
import WidgetKit

@main
struct StreakWidgets: WidgetBundle {
    var body: some Widget {
        StreakWidget()
        SendLiveWidget()
    }
}

struct SendLiveWidget: Widget {
    private let pink = Color(red: 254/255, green: 44/255, blue: 85/255)

    private func status(_ context: ActivityViewContext<SendActivity>) -> String {
        context.isStale ? "Progress hasn’t updated" : context.state.phase.rawValue
    }

    private func counts(_ state: SendActivity.ContentState) -> String {
        state.total == 0 ? "" : "\(state.checked)/\(state.total)"
    }

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SendActivity.self) { context in
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Image(systemName: "flame.fill").foregroundStyle(pink)
                    Text("Streak Saver").font(.headline)
                    Spacer()
                    Text(counts(context.state)).monospacedDigit()
                }
                Text(status(context)).font(.subheadline)
                if context.state.total > 0 {
                    ProgressView(value: Double(context.state.checked), total: Double(context.state.total))
                        .tint(pink)
                }
            }
            .padding()
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label("Streak Saver", systemImage: "flame.fill").foregroundStyle(pink)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(counts(context.state)).monospacedDigit()
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Text(status(context))
                }
            } compactLeading: {
                Image(systemName: "flame.fill").foregroundStyle(pink)
            } compactTrailing: {
                Text(context.isStale ? "?" : counts(context.state)).font(.caption2).monospacedDigit()
            } minimal: {
                Image(systemName: "flame.fill").foregroundStyle(pink)
            }
        }
    }
}
