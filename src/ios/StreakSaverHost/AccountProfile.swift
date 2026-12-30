import SwiftUI

@MainActor enum AccountProfile {
    private static let file = SharedSettings.shared.containerURL.appendingPathComponent("account-avatar")
    static var photo: Data? { try? Data(contentsOf: file) }
    static var name: String { SharedSettings.shared.getString("account_handle") }

    static var displayName: String { SharedSettings.shared.getString("account_display_name") }

    static func clear() {
        SharedSettings.shared.setString("account_id", "")
        SharedSettings.shared.setString("account_display_name", "")
        try? FileManager.default.removeItem(at: file)
        SharedSettings.shared.setString("account_handle", "")
    }

    static func photoURL(_ avatar: String) -> URL? {
        guard let url = URL(string: avatar), url.scheme == "https", let host = url.host?.lowercased(),
              url.user == nil, url.password == nil, url.port == nil || url.port == 443,
              ["tiktokcdn.com","tiktokcdn-us.com","tiktokcdn-eu.com","byteimg.com","ibyteimg.com","tiktok.com","tiktokv.com","byteoversea.com"]
                .contains(where: { host == $0 || host.hasSuffix("." + $0) }) else { return nil }
        return url
    }

    static func update(id: String, username: String, nickname: String, session: String) {
        guard LoginSession.cookies == session, !username.isEmpty else { return }
        let previous = SharedSettings.shared.getString("account_id")
        if previous.isEmpty ? name.lowercased() != "@" + username.lowercased() : previous != id { clear() }
        SharedSettings.shared.setString("account_id", id)
        SharedSettings.shared.setString("account_handle", "@" + username)
        if !nickname.isEmpty { SharedSettings.shared.setString("account_display_name", nickname) }
    }

    static func updatePhoto(avatar: String, id: String, session: String) async -> Bool {
        guard let url = photoURL(avatar), !Task.isCancelled else { return false }
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.timeoutIntervalForRequest = 6
        let client = URLSession(configuration: config)
        defer { client.finishTasksAndInvalidate() }
        guard let (data, response) = try? await client.data(from: url), !Task.isCancelled,
              response.mimeType?.hasPrefix("image/") == true, data.count < 4_194_304,
              UIImage(data: data) != nil, LoginSession.cookies == session,
              SharedSettings.shared.getString("account_id") == id else { return false }
        do {
            try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return true
        } catch { return false }
    }
}
