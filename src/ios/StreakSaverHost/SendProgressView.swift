import SwiftUI

struct SendProgressView: View {
    @EnvironmentObject private var store: StreakStore
    let progress: SendProgress
    var dismissPreview: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Label("Direct API", systemImage: "paperplane").font(.headline).foregroundStyle(Color.streak)
            Text(dismissPreview == nil ? "Sending messages" : "Preview run").font(.largeTitle.bold())
            if dismissPreview != nil {
                Text("Sample chats only. No messages are sent.").font(.subheadline).foregroundStyle(.secondary)
            }
            HStack {
                Text("\(progress.checked) of \(progress.total) checked").fontWeight(.medium)
                Spacer()
                Text("\(progress.percent)%").foregroundStyle(.secondary)
            }.font(.subheadline).monospacedDigit()
            ProgressView(value: Double(progress.checked), total: Double(progress.total))
            ScrollViewReader { reader in
                List {
                    Section("Chats") {
                        ForEach(progress.names.indices, id: \.self) { index in
                            HStack(spacing: 14) {
                                status(index).frame(width: 23)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(progress.names[index]).lineLimit(2)
                                    Text(progress.caption(at: index)).font(.subheadline)
                                        .foregroundStyle(index == progress.checked ? Color.streak : Color.secondary)
                                }
                            }
                            .padding(.vertical, 4)
                            .accessibilityElement(children: .combine)
                            .id(index)
                        }
                    }
                }
                .contentMargins(.horizontal, 0, for: .scrollContent)
                .scrollContentBackground(.hidden)
                .onChange(of: progress.checked) { _, index in
                    if index < progress.total { reader.scrollTo(index) }
                }
            }
            Button {
                if let dismissPreview { dismissPreview() }
                else { store.stopAfterChat = true }
            } label: {
                Text(dismissPreview != nil ? "Done" : store.stopAfterChat ? "Stopping after this chat…" : "Stop after this chat")
                    .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 15)
                    .background(Color(uiColor: .secondarySystemFill), in: Capsule())
            }.disabled(dismissPreview == nil && store.stopAfterChat)
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
    }

    @ViewBuilder private func status(_ index: Int) -> some View {
        if index == progress.checked {
            ProgressView().tint(Color.streak)
        } else if index > progress.checked {
            Image(systemName: "circle").foregroundStyle(.tertiary)
        } else {
            switch progress.results[index] {
            case .sent, .restored:
                Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
            case .failed, .uncertain:
                Image(systemName: "exclamationmark.circle").foregroundStyle(.orange)
            default:
                Image(systemName: "minus.circle").foregroundStyle(.secondary)
            }
        }
    }
}

struct SampleRunView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var sample = SendProgress(names: ["@marisol", "@kairo", "@jules", "Weekend crew", "@nia"])

    var body: some View {
        SendProgressView(progress: sample, dismissPreview: { dismiss() })
            .task {
                let outcomes: [SendProgress.Result] = [.sent, .skipped, .sent, .sent, .restored]
                for result in outcomes {
                    sample.stage = "Checking today’s messages…"
                    do {
                        try await Task.sleep(for: .milliseconds(900))
                        if result != .skipped {
                            sample.stage = result == .restored ? "Restoring streak…" : "Sending and confirming…"
                            try await Task.sleep(for: .seconds(1))
                        }
                    } catch { return }
                    sample.results.append(result)
                }
            }
    }
}
