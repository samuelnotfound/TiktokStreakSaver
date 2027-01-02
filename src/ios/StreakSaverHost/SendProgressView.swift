import SwiftUI

/// Inline in Home. The outer tab bar and the rest of the dashboard stay available.
struct SendProgressView: View {
    @EnvironmentObject private var store: StreakStore

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label("Direct API", systemImage: "paperplane").foregroundStyle(Color.streak)
                Spacer()
                if let progress = store.sendProgress {
                    Text("\(progress.percent)%").foregroundStyle(.secondary)
                }
            }.font(.subheadline.weight(.medium)).monospacedDigit()
            if let progress = store.sendProgress {
                Text("\(progress.checked) of \(progress.total) checked").font(.headline).monospacedDigit()
                ProgressView(value: Double(progress.checked), total: Double(progress.total))
                ScrollViewReader { reader in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 0) {
                            ForEach(progress.names.indices, id: \.self) { index in
                                HStack(spacing: 12) {
                                    status(progress, index).frame(width: 23)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(progress.names[index]).lineLimit(1)
                                        Text(progress.caption(at: index)).font(.subheadline)
                                            .foregroundStyle(index == progress.checked ? Color.streak : Color.secondary)
                                    }
                                }
                                .padding(.vertical, 8)
                                .frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
                                .accessibilityElement(children: .combine)
                                .id(index)
                            }
                        }
                    }
                    .frame(height: CGFloat(min(progress.total, 4)) * 64)
                    .onChange(of: progress.checked, initial: true) { _, index in
                        if index < progress.total { reader.scrollTo(index, anchor: .center) }
                    }
                }
            } else {
                HStack(spacing: 10) {
                    ProgressView()
                    Text(store.stop ? "Stopping…" : store.progress).font(.subheadline)
                }
            }
            Button {
                if store.sendProgress == nil { store.stop = true }
                else { store.stopAfterChat = true }
            } label: {
                Text(buttonLabel).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 12)
                    .background(Color(uiColor: .secondarySystemFill), in: Capsule())
            }.disabled(store.stop || store.stopAfterChat)
        }
    }

    private var buttonLabel: String {
        if store.stop { return "Stopping…" }
        if store.stopAfterChat { return "Stopping after this chat…" }
        return store.sendProgress == nil ? "Stop" : "Stop after this chat"
    }

    @ViewBuilder private func status(_ progress: SendProgress, _ index: Int) -> some View {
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
