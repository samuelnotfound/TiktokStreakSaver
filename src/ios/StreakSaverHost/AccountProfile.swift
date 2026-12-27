import SwiftUI
import WebKit

@MainActor enum AccountProfile {
    private static let file = SharedSettings.shared.containerURL.appendingPathComponent("account-avatar")
    static var photo: Data? { try? Data(contentsOf: file) }
    static var name: String { SharedSettings.shared.getString("account_handle") }

    static var displayName: String { SharedSettings.shared.getString("account_display_name") }

    static func clear() {
        SharedSettings.shared.setString("account_display_name", "")
        try? FileManager.default.removeItem(at: file)
        SharedSettings.shared.setString("account_handle", "")
    }

    // Read only the signed-in owner from TikTok's app context after interactive login.
    static func capture(_ browser: WKWebView) async {
        clear()
        guard let session = LoginSession.cookies else { return }
        let script = """
        (() => {
          if (location.origin !== 'https://www.tiktok.com') return [];
          const user = JSON.parse(document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__')?.textContent || '{}')
            .__DEFAULT_SCOPE__?.['webapp.app-context']?.user;
          if (!user) return [];
          return [user.uniqueId || user.unique_id || '', user.nickname || user.nickName || '', user.avatarLarger || user.avatarMedium || user.avatarThumb || user.avatarUrl || user.avatar || ''];
        })()
        """
        browser.load(URLRequest(url: URL(string: "https://www.tiktok.com/foryou")!))
        for _ in 0..<20 {
            try? await Task.sleep(for: .milliseconds(300))
            guard LoginSession.cookies == session else { return }
            if browser.isLoading { continue }
            guard let result = try? await browser.evaluateJavaScript(script) as? [String],
                  result.count == 3, !result[0].isEmpty else { continue }
            await update(username: result[0], nickname: result[1], avatar: result[2], session: session)
            return
        }
    }

    static func update(username: String, nickname: String, avatar: String, session: String) async {
        guard LoginSession.cookies == session, !username.isEmpty else { return }
        if name.lowercased() != "@" + username.lowercased() { clear() }
        SharedSettings.shared.setString("account_handle", "@" + username)
        if !nickname.isEmpty { SharedSettings.shared.setString("account_display_name", nickname) }
        guard let url = URL(string: avatar), url.scheme == "https", let host = url.host?.lowercased(),
              url.user == nil, url.password == nil, url.port == nil || url.port == 443,
              ["tiktokcdn.com","tiktokcdn-us.com","tiktokcdn-eu.com","byteimg.com","ibyteimg.com","tiktok.com","tiktokv.com","byteoversea.com"]
                .contains(where: { host == $0 || host.hasSuffix("." + $0) }) else { return }
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.timeoutIntervalForRequest = 6
        guard let (data, response) = try? await URLSession(configuration: config).data(from: url),
              response.mimeType?.hasPrefix("image/") == true, data.count < 4_194_304,
              UIImage(data: data) != nil, LoginSession.cookies == session, name == "@" + username else { return }
        try? data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}
