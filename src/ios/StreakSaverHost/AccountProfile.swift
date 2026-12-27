import SwiftUI
import WebKit

@MainActor enum AccountProfile {
    private static let file = SharedSettings.shared.containerURL.appendingPathComponent("account-avatar")
    static var photo: Data? { try? Data(contentsOf: file) }
    static var name: String { SharedSettings.shared.getString("account_handle") }

    static func clear() {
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
          return [user.uniqueId || user.unique_id || '', user.avatarLarger || user.avatarMedium || user.avatarThumb || user.avatarUrl || ''];
        })()
        """
        browser.load(URLRequest(url: URL(string: "https://www.tiktok.com/foryou")!))
        for _ in 0..<20 {
            try? await Task.sleep(for: .milliseconds(300))
            guard LoginSession.cookies == session else { return }
            if browser.isLoading { continue }
            guard let result = try? await browser.evaluateJavaScript(script) as? [String],
                  result.count == 2, !result[0].isEmpty else { continue }
            SharedSettings.shared.setString("account_handle", "@"+result[0])
            guard let url = URL(string: result[1]), url.scheme == "https", let host = url.host?.lowercased(),
                  ["tiktokcdn.com","tiktokcdn-us.com","tiktokcdn-eu.com","tiktok.com","tiktokv.com","byteoversea.com"]
                    .contains(where: { host == $0 || host.hasSuffix("." + $0) }) else { return }
            let config = URLSessionConfiguration.ephemeral
            config.httpShouldSetCookies = false
            config.httpCookieStorage = nil
            config.timeoutIntervalForRequest = 6
            guard let (data, response) = try? await URLSession(configuration: config).data(from: url),
                  response.mimeType?.hasPrefix("image/") == true, data.count < 4_194_304,
                  UIImage(data: data) != nil, LoginSession.cookies == session else { return }
            try? data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return
        }
    }
}
