using Android.Webkit;
using System.Security.Cryptography;
using System.Text;
using TiktokStreakSaver.Services;

namespace TiktokStreakSaver.Streaks;

internal static class AndroidStreaks
{
    private static string? CurrentSession() =>
        StreakApi.SessionFrom(CookieManager.Instance?.GetCookie("https://www.tiktok.com/messages"));

    // Public mobile profiles carry the canonical account ID. The desktop inbox
    // agent can return only a page shell, with no profile data to verify.
    internal static StreakApi Connect() => new(CurrentSession, TikTokWebViewHelper.GetDefaultUserAgent());

    internal static StreakRestorer Restorer(StreakApi api) =>
        new(api, Reserve, TimeProvider.System, TimeSpan.FromMilliseconds(1200));

    private static readonly object Gate = new();

    private static bool Reserve(StreakRecord streak)
    {
        lock (Gate)
        {
            var store = global::Android.App.Application.Context.GetSharedPreferences(
                "streak_attempts", global::Android.Content.FileCreationMode.Private)
                ?? throw new IOException();
            var key = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(streak.Chat)));
            if (store.GetLong(key, 0) >= streak.EndAt) return false;
            using var edit = store.Edit();
            if (edit?.PutLong(key, streak.EndAt)?.Commit() != true) throw new IOException();
            return true;
        }
    }
}
