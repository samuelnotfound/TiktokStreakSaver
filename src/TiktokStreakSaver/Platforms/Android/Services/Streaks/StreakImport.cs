namespace TiktokStreakSaver.Streaks;

internal sealed record StreakImport(List<FriendStreak> NewFriends, int Existing, int Unverified)
{
    internal static async Task<StreakImport> FindAsync(
        List<StreakRecord> rows, IEnumerable<string> saved, long now,
        Func<string, CancellationToken, Task<string?>> lookup,
        Func<string[], Task<string?>> selectFriend, CancellationToken token)
    {
        // In every private conversation one participant is the current
        // account. The ID order can change from chat to chat.
        var pairs = rows.Select(r => r.Participants()).OfType<string[]>().ToList();
        var live = rows.Where(r => r.At(now) is Flame.Bright or Flame.Gray).ToList();
        var known = saved.ToHashSet(StringComparer.OrdinalIgnoreCase);
        var found = new List<FriendStreak>();
        int existing = 0, unverified = live.Count(r => r.Participants() == null);
        if (live.Count == 0 || pairs.Count == 0) return new(found, 0, unverified);

        var common = pairs[0].ToHashSet();
        foreach (var pair in pairs.Skip(1)) common.IntersectWith(pair);
        if (common.Count == 0) return new(found, 0, live.Count);

        var peers = live.Select(r => r.Participants()).OfType<string[]>()
            .SelectMany(ids => ids).Distinct().ToList();
        if (common.Count == 1) peers.Remove(common.Single());
        var resolved = new List<FriendStreak>();
        foreach (var batch in peers.Chunk(2))
        {
            token.ThrowIfCancellationRequested();
            var matches = await Task.WhenAll(batch.Select(async id =>
            {
                StreakRecord? record;
                try { record = StreakRecord.Match(rows, id); }
                catch (InvalidDataException) { return null; }
                if (record == null) return null;
                var handle = await lookup(id, token);
                return handle == null ? null : new FriendStreak(handle, id, record);
            }));
            resolved.AddRange(matches.OfType<FriendStreak>());
        }
        token.ThrowIfCancellationRequested();
        if (common.Count == 2)
        {
            // A single chat is symmetric. Let the user choose the friend
            // from verified accounts rather than guessing who is signed in.
            if (resolved.Count == 0) return new(found, 0, live.Count);
            var chosen = await selectFriend(resolved.Select(r => r.Handle).ToArray());
            if (chosen == null) throw new OperationCanceledException();
            resolved = resolved.Where(r => r.Handle == chosen).ToList();
            if (resolved.Count != 1) return new(found, 0, live.Count);
        }
        else unverified += peers.Count - resolved.Count;

        foreach (var entry in resolved.OrderByDescending(r => r.Record!.Days))
        {
            if (known.Add(entry.Handle)) found.Add(entry);
            else existing++;
        }
        return new(found, existing, unverified);
    }
}
