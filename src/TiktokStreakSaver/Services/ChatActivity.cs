namespace TiktokStreakSaver.Services;

internal readonly record struct ChatActivity(long Mine, long Theirs, long Last, int Days,
    long ActiveBefore, long End, long RestoreUntil)
{
    internal static bool TryParse(string[] parts, out ChatActivity activity)
    {
        activity = default;
        if (parts.Length != 10 || !long.TryParse(parts[3], out long mine) ||
            !long.TryParse(parts[4], out long theirs) || !long.TryParse(parts[5], out long last) ||
            !int.TryParse(parts[6], out int days) || !long.TryParse(parts[7], out long active) ||
            !long.TryParse(parts[8], out long end) || !long.TryParse(parts[9], out long restore)) return false;
        activity = new(mine, theirs, last, days, active, end, restore);
        return true;
    }

    internal bool AlreadyActive(bool group, long midnight) => (group ? Last : Mine) >= midnight;
    internal bool Waiting(long midnight) => Mine >= midnight && Theirs < midnight;
    internal bool CanStillRestore(long now) => End > 0 && End <= now && RestoreUntil > now;
    internal static long Midnight => new DateTimeOffset(DateTime.Today).ToUnixTimeSeconds();
    internal static DateTime Local(long seconds) => DateTimeOffset.FromUnixTimeSeconds(seconds).LocalDateTime;
}
