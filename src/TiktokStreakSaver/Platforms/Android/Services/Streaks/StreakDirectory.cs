using System.Text.Json;

namespace TiktokStreakSaver.Streaks;

internal sealed record DirectoryProfile(string Username, string Name, string Avatar);
internal sealed record StreakDirectory(DirectoryProfile? Account, List<FriendStreak> Friends,
    bool Available, int Skipped)
{
    // Only accept unique, active private conversations. Recheck the deadline at commit time.
    internal static StreakDirectory Read(string json, long now)
    {
        using var data = JsonDocument.Parse(json);
        var root = data.RootElement;
        var skipped = root.GetProperty("skipped").GetInt32();
        var available = root.GetProperty("available").GetBoolean();
        var owner = root.GetProperty("account");
        DirectoryProfile? account = null;
        string? self = null;
        if (owner.ValueKind == JsonValueKind.Object)
        {
            self = owner.GetProperty("id").GetString();
            account = new(owner.GetProperty("username").GetString()!, owner.GetProperty("name").GetString()!,
                owner.GetProperty("avatar").GetString()!);
        }
        var entries = new List<FriendStreak>();
        if (available)
        {
            foreach (var value in root.GetProperty("friends").EnumerateArray())
            {
                var id = value.GetProperty("id").GetString();
                var handle = value.GetProperty("username").GetString()!;
                var row = new StreakRecord(value.GetProperty("chat").GetString()!, value.GetProperty("days").GetInt32(),
                    value.GetProperty("active").GetInt64(), value.GetProperty("end").GetInt64(),
                    value.GetProperty("until").GetInt64(), null);
                var pair = row.Participants();
                if (!StreakRecord.IsId(id) || id == self || pair == null || !pair.Contains(id) ||
                    self != null && !pair.Contains(self) || handle.Length is 0 or > 64 ||
                    !handle.All(c => char.IsAsciiLetterOrDigit(c) || c is '.' or '_') ||
                    row.At(now) is not (Flame.Bright or Flame.Gray))
                {
                    skipped++;
                    continue;
                }
                entries.Add(new(handle, id, row, DisplayName: value.GetProperty("name").GetString()!));
            }
        }
        return new(account, entries, available, skipped);
    }
}
