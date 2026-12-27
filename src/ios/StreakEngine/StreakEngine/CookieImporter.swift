import Foundation


public enum CookieImporter {
    public static func loadExportedCookies() -> [ExportedCookie] {
        let url = SharedSettings.shared.cookiesFileURL
        guard FileManager.default.fileExists(atPath: url.path),
              let data = try? Data(contentsOf: url),
              let cookies = try? JSONDecoder().decode([ExportedCookie].self, from: data) else {
            return []
        }
        return cookies
    }
}
