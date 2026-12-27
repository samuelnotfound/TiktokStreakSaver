using TiktokStreakSaver.Services;
using TiktokStreakSaver.Streaks;

namespace TiktokStreakSaver.Platforms.Android.Services;

// All entry points run on the main thread. The network and decoding work runs off it.
internal static class AutoStreakImport
{
    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static string? _scope;
    private static DateTime _next;
    private static string? _status;

    internal static async Task<string?> RefreshAsync(SettingsService settings, bool force = false)
    {
        await Gate.WaitAsync();
        try
        {
            var scope = AndroidTikTokAccount.SessionScope();
            if (scope == null) return null;
            if (!force && _scope == scope && DateTime.UtcNow < _next) return _status;
            using var native = new NativeMessenger();
            if (!native.Connected) return null;
            _scope = scope;
            _next = DateTime.UtcNow.AddMinutes(5);
            const string unavailable = "Couldn’t check for new streaks. Pull down to try again.";
            _status = unavailable;
            var json = await native.ReadDirectoryAsync();
            if (!native.Connected || scope != AndroidTikTokAccount.SessionScope()) return null;
            if (string.IsNullOrEmpty(json) || !json.StartsWith('{')) return unavailable;
            var result = StreakDirectory.Read(json, DateTimeOffset.UtcNow.ToUnixTimeSeconds());
            if (result.Account != null)
                _ = AndroidTikTokAccount.RememberAsync(scope, result.Account);
            if (!result.Available) return unavailable;
            var candidates = result.Friends.Where(f => !settings.ExcludedFromImport(f)).ToList();
            var review = new StreakImport(candidates, 0, result.Skipped).Review(
                settings.GetFriendsList().Where(f => !f.IsGroup).Select(f => (f.Username, f.TikTokId, f.DisplayName)));
            var selected = review.NewFriends.Concat(review.NameUpdates).ToList();
            if (!settings.TryAddStreakFriends(selected, out var added, out _, out _)) return unavailable;
            if (selected.Count > 0) AndroidStreaks.Connect().RememberImported(selected);
            if (review.Unverified == 0) _next = DateTime.UtcNow.AddHours(6);
            _status = added > 0 ? $"Added {added} automatically. " : "";
            _status += "New streaks join scheduled runs. Friends you already messaged today are skipped.";
            if (review.Unverified > 0) _status += $" Couldn’t verify {review.Unverified}.";
            return _status;
        }
        catch (Exception)
        {
            // A failed discovery must leave the saved list usable for scheduled runs.
            return "Couldn’t check for new streaks. Pull down to try again.";
        }
        finally { Gate.Release(); }
    }
}
