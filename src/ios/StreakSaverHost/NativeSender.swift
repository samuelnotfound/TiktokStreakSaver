import Foundation
import WebKit

enum LoginSession {
    static let store = SharedSettings.shared

    static var cookies: String? {
        let now = Date().timeIntervalSince1970
        let valid = CookieImporter.loadExportedCookies().filter {
            [".tiktok.com", "im-api-sg.tiktok.com", ".im-api-sg.tiktok.com"].contains($0.domain.lowercased()) &&
            $0.path == "/" && ($0.expiresDate ?? .infinity) > now &&
            !$0.value.contains(";") && !$0.value.contains("\0")
        }
        let sessions = Set(valid.filter { $0.name == "sessionid" }.map(\.value))
        guard sessions.count == 1, sessions.first?.isEmpty == false else { return nil }
        return valid.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
    }

    @MainActor static func capture(_ web: WKWebView) async throws -> Bool {
        let all: [HTTPCookie] = await withCheckedContinuation { continuation in
            web.configuration.websiteDataStore.httpCookieStore.getAllCookies { continuation.resume(returning: $0) }
        }
        let rows = all.filter {
            [".tiktok.com", "im-api-sg.tiktok.com", ".im-api-sg.tiktok.com"].contains($0.domain.lowercased()) &&
            $0.path == "/" && ($0.expiresDate ?? .distantFuture) > Date()
        }.map { ExportedCookie(name: $0.name, value: $0.value, domain: $0.domain,
                               path: $0.path, expiresDate: $0.expiresDate?.timeIntervalSince1970) }
        guard rows.contains(where: { $0.name == "sessionid" && !$0.value.isEmpty }) else { return false }
        try JSONEncoder().encode(rows).write(to: store.cookiesFileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        guard cookies != nil else { return false }
        store.setBool(SharedConstants.authRequiredKey, false)
        return true
    }

    @MainActor static func logout() async throws {
        if FileManager.default.fileExists(atPath: store.cookiesFileURL.path) {
            try FileManager.default.removeItem(at: store.cookiesFileURL)
        }
        store.setBool(SharedConstants.authRequiredKey, true)
        let data = WKWebsiteDataStore.default()
        await data.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
    }
}

// A separate actor serializes access to each Rust session off the UI thread.
actor NativeSender {
    private let session: OpaquePointer?
    init(cookies: String) {
        session = cookies.withCString { streak_open($0) }
    }
    deinit { if let session { streak_close(session) } }

    struct Profile: Decodable {
        let id, username, name, avatar: String
    }

    func profile(_ name: String, fallback: Bool) -> Profile? {
        guard let session, !name.contains("\0"),
              let reply = name.withCString({ streak_profile(session, $0, fallback ? 1 : 0) }),
              let profile = try? JSONDecoder().decode(Profile.self, from: Data(String(cString: reply).utf8)),
              profile.username.lowercased() == name.lowercased(),
              let id = Int64(profile.id), id > 0, String(id) == profile.id else { return nil }
        return profile
    }

    // Values match streak_prepare. Only a restore can omit the message check.
    enum Purpose: Int32 { case activity = 1, send = 2, restore = 3 }

    func prepare(_ friend: FriendConfig, for purpose: Purpose) -> (status: String, id: String, name: String, activity: ChatSnapshot?) {
        guard let session else { return ("login", "", "", nil) }
        let name = friend.isGroup ? friend.displayName : friend.username
        guard !name.contains("\0") else { return ("missing", "", "", nil) }
        guard purpose == .activity || !friend.isGroup else { return ("invalid", "", "", nil) }
        let mode = purpose.rawValue
        let pointer = name.withCString { value in
            (friend.tikTokID ?? "").withCString { peer in
                (friend.activity?.savedDM ?? "").withCString { saved in
                    streak_prepare(session, value, peer, friend.isGroup ? 1 : 0,
                                   Int64(Calendar.current.startOfDay(for: Date()).timeIntervalSince1970), mode, saved)
                }
            }
        }
        guard let pointer else { return ("incomplete", "", "", nil) }
        let fields = String(cString: pointer).components(separatedBy: "|")
        guard fields[0] == "ok", let snapshot = ChatSnapshot(fields, previous: friend.activity, historyRead: purpose != .restore) else {
            return (fields[0] == "ok" ? "incomplete" : fields[0], "", "", nil)
        }
        return ("ok", fields[1], fields[2], snapshot)
    }

    func counts(_ ids: [String]) -> [StreakDirectory.Entry] {
        guard !ids.isEmpty, let session else { return [] }
        let saved = ids.joined(separator: ",")
        guard let reply = saved.withCString({ streak_counts(session, $0) }) else { return [] }
        let data = Data(String(cString: reply).utf8)
        return (try? JSONDecoder().decode([StreakDirectory.Entry].self, from: data)) ?? []
    }

    func directory() -> StreakDirectory? {
        guard let session, let reply = streak_directory(session) else { return nil }
        return try? JSONDecoder().decode(StreakDirectory.self, from: Data(String(cString: reply).utf8))
    }

    func restore(peer: Int64, end: Int64) -> String {
        guard let session, let reply = streak_restore(session, peer, end) else { return "unconfirmed" }
        return String(cString: reply)
    }

    func send(_ text: String) -> String {
        guard let session, !text.isEmpty, !text.contains("\0") else { return "empty" }
        guard let reply = text.withCString({ streak_send(session, $0) }) else { return "unconfirmed" }
        return String(cString: reply)
    }
}

func activityFailure(_ code: String) -> String {
    switch code {
    case "account", "incomplete", "inbox", "unavailable", "partial":
        return "Activity hasn’t updated yet."
    default: return failureMessage(code)
    }
}

func failureMessage(_ code: String) -> String {
    switch code {
    case "login": return "Sign in to TikTok again."
    case "account": return "Couldn’t match this chat to the saved friend."
    case "mismatch": return "This chat doesn’t match the saved friend."
    case "username": return "TikTok didn’t return a username."
    case "unavailable": return "Could not load the inbox. Try again."
    case "inbox": return "Only part of the inbox loaded."
    case "membership": return "TikTok didn’t confirm chat membership."
    case "partial": return "Only part of today’s chat loaded."
    case "network": return "Could not reach TikTok."
    case "missing": return "No exact match in your inbox."
    case "ambiguous": return "More than one chat matches that name."
    case "duplicate": return "This conversation was already selected."
    case "empty": return "Enter a message first."
    case "unconfirmed": return "Send unconfirmed. Check TikTok before retrying."
    case "rejected": return "TikTok rejected the request."
    default: return "Could not verify chat history. Try again later."
    }
}
