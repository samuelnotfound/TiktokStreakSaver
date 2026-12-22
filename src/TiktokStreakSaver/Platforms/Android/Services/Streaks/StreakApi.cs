using System.Net;
using System.Text.Json;

namespace TiktokStreakSaver.Streaks;

internal sealed record FriendStreak(string Handle, string? Peer, StreakRecord? Record)
{
    public Flame At(long now) =>
        Peer == null ? Flame.Unknown : Record?.At(now) ?? Flame.None;
}

internal sealed class StreakApi
{
    private const string Origin = "https://api-va.tiktokv.com/tiktok/v1/im/streaks/";
    private static readonly HttpClient Client = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false,
        UseCookies = false,
        AutomaticDecompression = DecompressionMethods.All
    })
    {
        Timeout = TimeSpan.FromSeconds(12),
        MaxResponseContentBufferSize = 4_194_304
    };

    private readonly HttpClient _http;
    private readonly string _session;
    private readonly string _userAgent;
    private readonly Func<string?> _currentSession;

    internal StreakApi(Func<string?> currentSession, string userAgent, HttpClient? http = null)
    {
        _http = http ?? Client;
        _userAgent = userAgent;
        _currentSession = currentSession;
        _session = currentSession() ?? throw new InvalidOperationException("Sign in to TikTok.");
    }

    internal static string? SessionFrom(string? cookies)
    {
        const string prefix = "sessionid=";
        var values = (cookies ?? "").Split(';', StringSplitOptions.TrimEntries)
            .Where(c => c.StartsWith(prefix, StringComparison.Ordinal))
            .Select(c => c[prefix.Length..]).Distinct().ToArray();
        return values.Length == 1 && values[0].Length > 0 &&
            values[0].All(c => char.IsAsciiLetterOrDigit(c) || "_.~%-".Contains(c))
            ? values[0] : null;
    }

    internal bool SameSession => _currentSession() == _session;

    // Public profiles never receive the session header. Use the exact canonical
    // handle in TikTok's profile data, never a display name or partial match.
    private async Task<HttpResponseMessage> PublicProfileAsync(string path, CancellationToken token)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, "https://www.tiktok.com/" + path);
        request.Headers.UserAgent.ParseAdd(_userAgent);
        return await _http.SendAsync(request, token);
    }

    private async Task<string?> ResolveAsync(string handle, CancellationToken token, bool retryEmpty = true)
    {
        if (handle.Length is 0 or > 64 ||
            !handle.All(c => char.IsAsciiLetterOrDigit(c) || c is '.' or '_')) return null;
        using var response = await PublicProfileAsync("@" + handle, token);
        if (response.StatusCode != HttpStatusCode.OK) return null;
        string html = await response.Content.ReadAsStringAsync(token);
        int marker = html.IndexOf("id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"", StringComparison.Ordinal);
        if (marker < 0)
        {
            // Sometimes a 200 response contains only the page shell. Give
            // TikTok time to return a profile on one subsequent read.
            if (!retryEmpty) return null;
            await Task.Delay(TimeSpan.FromSeconds(3), token);
            return await ResolveAsync(handle, token, retryEmpty: false);
        }
        int start = html.IndexOf('>', marker);
        int end = html.IndexOf("</script>", marker, StringComparison.OrdinalIgnoreCase);
        if (start < 0 || end <= start) return null;
        using var doc = JsonDocument.Parse(html[(start + 1)..end]);
        var user = doc.RootElement.GetProperty("__DEFAULT_SCOPE__").GetProperty("webapp.user-detail")
            .GetProperty("userInfo").GetProperty("user");
        if (!handle.Equals(user.GetProperty("uniqueId").GetString(), StringComparison.OrdinalIgnoreCase))
            return null;
        var id = user.GetProperty("id").GetString();
        return StreakRecord.IsId(id) ? id : null;
    }

    private async Task<byte[]> RequestAsync(string route, CancellationToken token, string? peer = null)
    {
        if (!SameSession) throw new InvalidOperationException("TikTok session changed.");
        using var request = new HttpRequestMessage(peer == null ? HttpMethod.Get : HttpMethod.Post, Origin + route);
        request.Headers.Add("Cookie", "sessionid=" + _session);
        if (peer != null)
            request.Content = new FormUrlEncodedContent(new Dictionary<string, string> { ["peer_user_id"] = peer });
        using var response = await _http.SendAsync(request, token);
        if (response.StatusCode != HttpStatusCode.OK ||
            (route == "get" && response.Content.Headers.ContentType?.MediaType?.Contains(
                "protobuf", StringComparison.OrdinalIgnoreCase) != true))
            throw new InvalidDataException("TikTok streak data unavailable.");
        return await response.Content.ReadAsByteArrayAsync(token);
    }

    private async Task<List<StreakRecord>> ReadAsync(CancellationToken token) =>
        StreakList.Decode(await RequestAsync("get", token));

    internal async Task<Dictionary<string, FriendStreak>> CheckAsync(
        IEnumerable<string> handles, CancellationToken token)
    {
        var names = handles.Distinct(StringComparer.OrdinalIgnoreCase).ToList();
        var results = new Dictionary<string, FriendStreak>(StringComparer.OrdinalIgnoreCase);
        if (names.Count == 0) return results;
        var rows = await ReadAsync(token);
        if (rows.Count == 0) throw new InvalidDataException("No verified private streak data.");
        // Limit concurrent profile lookups and fetch the streak list just once.
        foreach (var group in names.Chunk(2))
        {
            var batch = await Task.WhenAll(group.Select(async handle =>
            {
                try
                {
                    var peer = await ResolveAsync(handle, token);
                    if (peer != null) return new FriendStreak(handle, peer, StreakRecord.Match(rows, peer));
                }
                catch (Exception) when (!token.IsCancellationRequested)
                {
                    // An inaccessible profile must never be guessed from the rest of the list.
                }
                return new FriendStreak(handle, null, null);
            }));
            foreach (var result in batch) results.Add(result.Handle, result);
        }
        if (!SameSession) throw new InvalidOperationException("TikTok session changed.");
        return results;
    }

    internal async Task<StreakRecord?> ReadPeerAsync(string peer, CancellationToken token) =>
        StreakRecord.Match(await ReadAsync(token), peer);

    private async Task<string?> LookupHandleAsync(string id, CancellationToken token)
    {
        if (!StreakRecord.IsId(id)) return null;
        try
        {
            // Read the canonical public username from the share link. Never
            // follow an arbitrary Location or trust it without an ID round trip.
            using var response = await PublicProfileAsync("share/user/" + id, token);
            var link = response.Headers.Location;
            if ((int)response.StatusCode is not (301 or 302 or 307 or 308) ||
                link is not { IsAbsoluteUri: true, Scheme: "https", Host: "www.tiktok.com", IsDefaultPort: true } ||
                link.UserInfo.Length != 0 || !link.AbsolutePath.StartsWith("/@", StringComparison.Ordinal)) return null;
            string handle = link.AbsolutePath[2..].TrimEnd('/');
            return await ResolveAsync(handle, token) == id ? handle : null;
        }
        catch (Exception) when (!token.IsCancellationRequested) { return null; }
    }

    internal async Task<StreakImport> DiscoverAsync(IEnumerable<string> saved, long now,
        Func<string[], Task<string?>> selectFriend, CancellationToken token)
    {
        var rows = await ReadAsync(token);
        var result = await StreakImport.FindAsync(rows, saved, now, LookupHandleAsync, selectFriend, token);
        if (!SameSession) throw new InvalidOperationException("TikTok session changed.");
        return result;
    }

    private static bool Success(byte[] payload)
    {
        using var doc = JsonDocument.Parse(payload);
        return doc.RootElement.GetProperty("status_code").GetInt32() == 0;
    }

    internal async Task<bool> AuthorizeAsync(FriendStreak target, CancellationToken token)
    {
        if (await ResolveAsync(target.Handle, token) != target.Peer) return false;
        return Success(await RequestAsync($"info?peer_user_id={target.Peer}" +
            $"&conversation_id={Uri.EscapeDataString(target.Record!.Chat)}&conversation_type=1&scene=pet_chat_page", token));
    }

    internal async Task<bool> RestoreAsync(string peer, CancellationToken token) =>
        Success(await RequestAsync("restore", token, peer));
}
