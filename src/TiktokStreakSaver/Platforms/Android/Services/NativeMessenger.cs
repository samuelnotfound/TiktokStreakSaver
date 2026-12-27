using System.Runtime.InteropServices;
using TiktokStreakSaver.Models;
using TiktokStreakSaver.Services;

namespace TiktokStreakSaver.Platforms.Android.Services;

// Each run owns exactly one native session. Do not dispose while a call is in flight.
internal sealed class NativeMessenger : IDisposable
{
    private const string Library = "streak_dm";
    private const string Endpoint = "https://im-api-sg.tiktok.com/v1/message/send";
    private static string Cookies() => global::Android.Webkit.CookieManager.Instance?.GetCookie(Endpoint) ?? "";
    private readonly string? _session;
    private IntPtr _handle;

    [DllImport(Library, EntryPoint = "streak_open")]
    private static extern IntPtr Open([MarshalAs(UnmanagedType.LPUTF8Str)] string cookies);
    [DllImport(Library, EntryPoint = "streak_prepare")]
    private static extern IntPtr Prepare(IntPtr session, [MarshalAs(UnmanagedType.LPUTF8Str)] string name,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string peer, int group, long midnight);
    [DllImport(Library, EntryPoint = "streak_directory")]
    private static extern IntPtr DirectoryJson(IntPtr session);

    internal Task<string?> ReadDirectoryAsync() => Task.Run(() => Marshal.PtrToStringUTF8(DirectoryJson(_handle)));

    [DllImport(Library, EntryPoint = "streak_send")]
    private static extern IntPtr Send(IntPtr session, [MarshalAs(UnmanagedType.LPUTF8Str)] string message);
    [DllImport(Library, EntryPoint = "streak_close")]
    private static extern void Close(IntPtr session);

    internal NativeMessenger()
    {
        var cookies = Cookies();
        _session = Streaks.StreakApi.SessionFrom(cookies);
        if (_session != null) _handle = Open(cookies);
    }

    internal ChatActivity Activity { get; private set; }
    internal bool Connected => _handle != IntPtr.Zero && Streaks.StreakApi.SessionFrom(Cookies()) == _session;

    internal async Task<(string Status, string Peer, string Handle)> PrepareAsync(FriendConfig friend)
    {
        string name = friend.IsGroup ? friend.DisplayName : friend.Username.TrimStart('@');
        if (string.IsNullOrWhiteSpace(name) || name.Contains('\0')) return ("missing", "", "");
        if (!Connected) return ("login", "", "");
        var result = await Task.Run(() => Marshal.PtrToStringUTF8(
            Prepare(_handle, name.Trim(), friend.TikTokId ?? "", friend.IsGroup ? 1 : 0, ChatActivity.Midnight)));
        var fields = result?.Split('|');
        if (fields is ["ok", var id, var handle, ..] && ChatActivity.TryParse(fields, out var activity))
        {
            if (!friend.IsGroup && (!Streaks.StreakRecord.IsId(id) ||
                (friend.TikTokId != null ? friend.TikTokId != id : !name.Equals(handle, StringComparison.OrdinalIgnoreCase))))
                return ("account", "", "");
            Activity = activity;
            return ("ok", id, handle);
        }
        return (result ?? "incomplete", "", "");
    }

    internal Task<string> SendAsync(string text) => Task.Run(() =>
        Marshal.PtrToStringUTF8(Send(_handle, text)) ?? "unconfirmed");

    internal static string Explain(string status) => status switch
    {
        "login" => "Sign in to TikTok again.",
        "missing" => "No exact match in your TikTok inbox.",
        "ambiguous" => "Multiple conversations matched. Check the saved name.",
        "account" => "Could not verify the original TikTok account.",
        "duplicate" => "This conversation was already attempted in this run.",
        "rejected" => "TikTok rejected the request.",
        "network" => "Could not reach TikTok.",
        "empty" => "Enter a message first.",
        "unconfirmed" => "Send unconfirmed. Check TikTok before retrying.",
        _ => "Could not verify the conversation. Try again later."
    };

    public void Dispose()
    {
        if (_handle != IntPtr.Zero) Close(_handle);
        _handle = IntPtr.Zero;
    }
}
