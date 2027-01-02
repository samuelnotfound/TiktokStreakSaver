import Foundation

// Accessed on a serial queue. File names never use a username or a temporary CDN URL.
struct PhotoFiles: Sendable {
    private let folder: URL

    init(root: URL) {
        folder = root.appendingPathComponent("profile-photos", isDirectory: true)
    }

    private func file(_ id: String) -> URL? {
        guard let number = Int64(id), number > 0, String(number) == id else { return nil }
        return folder.appendingPathComponent(id + ".jpg")
    }

    func read(_ id: String) -> Data? {
        guard let url = file(id), let bytes = try? Data(contentsOf: url),
              (1...262144).contains(bytes.count) else { return nil }
        return bytes
    }

    func write(_ id: String, data: Data) {
        guard let url = file(id), (1...262144).contains(data.count) else { return }
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            #if os(iOS)
            var directory = folder
            var flags = URLResourceValues()
            flags.isExcludedFromBackup = true
            try directory.setResourceValues(flags)
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            #else
            try data.write(to: url, options: .atomic)
            #endif
        } catch {
            // The in-memory thumbnail is still usable if the device is out of space.
        }
    }

    func remove(_ id: String) {
        if let url = file(id) { try? FileManager.default.removeItem(at: url) }
    }

    func clear() {
        try? FileManager.default.removeItem(at: folder)
    }
}
