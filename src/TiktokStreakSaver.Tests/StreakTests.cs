using System.Net;
using System.Text;
using TiktokStreakSaver.Streaks;
using Xunit;

namespace TiktokStreakSaver.Tests;

public class StreakTests
{
    private const string Chat = "0:1:321:123";
    private static readonly StreakRecord Old = new(Chat, 40, 600, 1000, 4000, 2);

    private static byte[] Row(string chat = Chat, int end = 1000, int remaining = 2, int days = 40)
    {
        byte[] data = [24, (byte)days, 40, 160, 31, 48, (byte)remaining,
            88, 216, 4, 96, (byte)((end & 127) | 128), (byte)(end >> 7),
            160, 6, 1, 170, 6, (byte)chat.Length, .. Encoding.UTF8.GetBytes(chat)];
        return [10, (byte)data.Length, .. data];
    }

    [Theory]
    [InlineData(599, "Bright", false)]
    [InlineData(600, "Gray", false)]
    [InlineData(999, "Gray", false)]
    [InlineData(1000, "Ended", true)]
    [InlineData(3999, "Ended", true)]
    [InlineData(4000, "Ended", false)]
    public void MatchesServerBoundaries(long now, string expected, bool canRestore)
    {
        var row = Assert.Single(StreakList.Decode(Row()));
        Assert.Equal(Old, row);
        Assert.Equal(expected, row.At(now).ToString());
        Assert.Equal(canRestore, row.CanRestore(now));
    }

    [Fact]
    public void MissingFieldsAndSmallCountersDoNotProduceGrayOrRestorableBadges()
    {
        Assert.Equal(Flame.Unknown, (Old with { ActiveBefore = 0 }).At(950));
        Assert.Equal(Flame.Unknown, (Old with { EndAt = 0 }).At(950));
        Assert.Equal(Flame.None, (Old with { Days = 2 }).At(950));
        Assert.False((Old with { Remaining = 0 }).CanRestore(1100));
        Assert.False((Old with { Days = 2 }).CanRestore(1100));
        Assert.Equal(Flame.Unknown, new FriendStreak("test", null, null).At(950));
    }

    [Fact]
    public void RequiresExactUniqueParticipantAndPrivateChat()
    {
        var rows = StreakList.Decode([..Row("0:1:321:1234"), ..Row("0:2:321:123"), ..Row()]);
        Assert.Equal(Old, StreakRecord.Match(rows, "123"));
        Assert.Null(StreakRecord.Match(rows, "1"));
        Assert.Null(StreakRecord.Match(rows, "12"));
        Assert.Throws<InvalidDataException>(() => StreakRecord.Match([Old, Old], "123"));
    }

    [Fact]
    public void RejectsBrokenWireData()
    {
        Assert.Throws<InvalidDataException>(() => StreakList.Decode(Row()[..^1]));
        Assert.Throws<InvalidDataException>(() => StreakList.Decode([10, 1, 128]));
        Assert.Throws<InvalidDataException>(() => StreakList.Decode([10, 4, 24, 1, 24, 1]));
    }

    [Fact]
    public void RejectsMissingAndAmbiguousLogins()
    {
        Assert.Null(StreakApi.SessionFrom("other_sessionid=abc"));
        Assert.Null(StreakApi.SessionFrom("sessionid=a; sessionid=b"));
        Assert.Null(StreakApi.SessionFrom("sessionid=a\r\nother"));
        Assert.Equal("test", StreakApi.SessionFrom("other=a; sessionid=test; id=123"));
    }

    private sealed class Fixture : HttpMessageHandler
    {
        internal string Handle = "test";
        internal string Session = "fixture";
        internal int Posts, Lists, Info;
        internal byte[] Before = Row();
        internal byte[] After = Row(end: 3000, remaining: 1);
        internal int Status;
        internal string Link = "https://www.tiktok.com/@test";
        internal bool Disconnect;
        internal bool Reserved;
        internal int Attempts;
        internal StreakRestorer Restorer() => new(Api(), row =>
        {
            Attempts++;
            if (Reserved) return false;
            return Reserved = row == Old;
        }, new FixedClock(), TimeSpan.Zero);
        internal StreakApi Api() => new(() => Session, "Test/1.0", new HttpClient(this));

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage req, CancellationToken ct)
        {
            var uri = req.RequestUri!;
            Assert.Equal("https", uri.Scheme);
            if (uri.Host == "www.tiktok.com")
            {
                Assert.False(req.Headers.Contains("Cookie"));
                if (uri.AbsolutePath.StartsWith("/share/user/"))
                    return new(HttpStatusCode.MovedPermanently) { Headers = { Location = new Uri(Link) } };
                Assert.Equal("/@test", uri.AbsolutePath);
                return new(HttpStatusCode.OK) { Content = new StringContent(
                    """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{"__DEFAULT_SCOPE__":{"webapp.user-detail":{"userInfo":{"user":{"id":"123","uniqueId":"HANDLE"}}}}}</script>"""
                    .Replace("HANDLE", Handle)) };
            }
            Assert.Equal("api-va.tiktokv.com", uri.Host);
            Assert.Equal("sessionid=fixture", req.Headers.GetValues("Cookie").Single());
            if (uri.AbsolutePath.EndsWith("/get"))
            {
                Lists++;
                Assert.Equal(HttpMethod.Get, req.Method);
                return new(HttpStatusCode.OK) { Content = new ByteArrayContent(Posts == 0 ? Before : After)
                    { Headers = { ContentType = new("application/x-protobuf") } } };
            }
            if (uri.AbsolutePath.EndsWith("/info"))
            {
                Info++;
                Assert.Equal(HttpMethod.Get, req.Method);
                Assert.Contains("peer_user_id=123", uri.Query);
                return new(HttpStatusCode.OK) { Content = new StringContent("""{"status_code":0}""") };
            }
            Assert.Equal("/tiktok/v1/im/streaks/restore", uri.AbsolutePath);
            Assert.Equal(HttpMethod.Post, req.Method);
            Assert.Equal("peer_user_id=123", await req.Content!.ReadAsStringAsync(ct));
            Posts++;
            if (Disconnect) throw new HttpRequestException();
            return new(HttpStatusCode.OK) { Content = new StringContent($"{{\"status_code\":{Status}}}") };
        }
    }

    private sealed class FixedClock : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => DateTimeOffset.FromUnixTimeSeconds(1500);
    }

    private static readonly FriendStreak Candidate = new("test", "123", Old);

    [Fact]
    public async Task RestoresOnceAndRequiresAnIndependentStateCheck()
    {
        var fixture = new Fixture();
        var result = await fixture.Restorer().TryAsync(Candidate, () => true, default);
        Assert.Equal(RestoreResult.Restored, result);
        Assert.True(fixture.Reserved);
        Assert.Equal(1, fixture.Info);
        Assert.Equal(1, fixture.Posts);
        Assert.Equal(2, fixture.Lists);
    }

    [Fact]
    public async Task InterruptedRequestStaysOnHoldAcrossRuns()
    {
        var fixture = new Fixture { Disconnect = true, After = Row() };
        Assert.Equal(RestoreResult.Unconfirmed, await fixture.Restorer().TryAsync(Candidate, () => true, default));
        Assert.Equal(RestoreResult.AlreadyAttempted, await fixture.Restorer().TryAsync(Candidate, () => true, default));
        Assert.Equal(1, fixture.Posts);
        Assert.Equal(2, fixture.Attempts);
    }

    [Fact]
    public async Task RejectionIsNotReportedAsRestored()
    {
        var fixture = new Fixture { Status = 123 };
        Assert.Equal(RestoreResult.Declined, await fixture.Restorer().TryAsync(Candidate, () => true, default));
        Assert.Equal(1, fixture.Posts);
        Assert.Equal(1, fixture.Lists);
    }

    [Fact]
    public async Task StatusZeroWithStaleOrMismatchedStateIsUnconfirmed()
    {
        foreach (var after in new[] {Row(), Row("0:1:444:123", end: 3000), Row(end: 3000, days: 3)})
        {
            var fixture = new Fixture { After = after };
            Assert.Equal(RestoreResult.Unconfirmed, await fixture.Restorer().TryAsync(Candidate, () => true, default));
            Assert.Equal(1, fixture.Posts);
        }
    }

    [Fact]
    public async Task ChangedWindowChatOrAllowancePreventsPost()
    {
        foreach (var before in new[] {Row("0:1:444:123"), Row(remaining: 0), Row(end: 1100), Row(end: 3000)})
        {
            var fixture = new Fixture { Before = before };
            Assert.Equal(RestoreResult.Skipped, await fixture.Restorer().TryAsync(Candidate, () => true, default));
            Assert.Equal(0, fixture.Posts);
            Assert.False(fixture.Reserved);
        }
    }

    [Fact]
    public async Task ChangedSessionOrHandleBlocksRequest()
    {
        var fixture = new Fixture();
        var restorer = fixture.Restorer();
        fixture.Session = "changed";
        Assert.Equal(RestoreResult.Unavailable, await restorer.TryAsync(Candidate, () => true, default));
        fixture.Handle = "other";
        Assert.Equal(RestoreResult.Unavailable, await restorer.TryAsync(Candidate, () => true, default));
        Assert.Equal(0, fixture.Posts);
        Assert.False(fixture.Reserved);
    }

    [Fact]
    public async Task OptOutEvenDuringLookupStopsDispatch()
    {
        var fixture = new Fixture();
        var restorer = fixture.Restorer();
        Assert.Equal(RestoreResult.Skipped, await restorer.TryAsync(Candidate, () => false, default));
        Assert.Equal(0, fixture.Info);
        int checks = 0;
        Assert.Equal(RestoreResult.Skipped, await restorer.TryAsync(Candidate, () => ++checks == 1, default));
        Assert.Equal(1, fixture.Info);
        Assert.False(fixture.Reserved);
        Assert.Equal(0, fixture.Posts);
    }

    [Fact]
    public async Task ViewingFriendsNeverRestoresOrUsesPartialNames()
    {
        var handler = new Fixture();
        var api = handler.Api();
        var results = await api.CheckAsync(["test", "TEST"], default);
        Assert.Single(results);
        Assert.Equal(40, results["test"].Record!.Days);
        Assert.Equal(1, handler.Lists);
        handler.Handle = "test_extra";
        Assert.Equal(Flame.Unknown, (await api.CheckAsync(["test"], default))["test"].At(900));
        Assert.Equal(0, handler.Posts);
        Assert.Equal(0, handler.Info);
    }

    [Fact]
    public async Task ImportExcludesSelfEndedGroupsAndSavedNamesEvenIfOrderChanges()
    {
        var rows = new List<StreakRecord> { Old, Old with { Chat = "0:1:456:321", ActiveBefore = 800 },
            Old with { Chat = "0:1:321:555", EndAt = 690 }, Old with { Chat = "0:1:777:321" },
            Old with { Chat = "0:2:222:321" } };
        var lookup = new Dictionary<string, string?> { ["123"] = "Saved", ["456"] = "new", ["777"] = null };
        var result = await StreakImport.FindAsync(rows, ["SAVED"], 700,
            (id, _) => Task.FromResult(lookup[id]), _ => throw new Exception(), default);
        Assert.Equal("new", Assert.Single(result.NewFriends).Handle);
        Assert.Equal(1, result.Existing);
        Assert.Equal(2, result.Unverified);
    }

    [Fact]
    public async Task SingleChatRequiresAnExplicitChoiceAndSupportsCancel()
    {
        Task<string?> Lookup(string id, CancellationToken _) => Task.FromResult<string?>(id == "123" ? "friend" : "self");
        var result = await StreakImport.FindAsync([Old], [], 700, Lookup,
            choices => Task.FromResult<string?>(choices.Single(h => h == "friend")), default);
        var item = Assert.Single(result.NewFriends);
        Assert.Equal("123", item.Peer);
        Assert.Equal(Flame.Gray, item.At(700));
        await Assert.ThrowsAsync<OperationCanceledException>(() => StreakImport.FindAsync(
            [Old], [], 700, Lookup, _ => Task.FromResult<string?>(null), default));
    }

    [Fact]
    public async Task ConflictingOrRepeatedPairsCannotBeImported()
    {
        foreach (var other in new[] { Old, Old with { Chat = "0:1:74:93" } })
        {
            var result = await StreakImport.FindAsync([Old, other], [], 700,
                (_, _) => throw new Exception(), _ => throw new Exception(), default);
            Assert.Empty(result.NewFriends);
            Assert.Equal(2, result.Unverified);
        }
    }

    [Fact]
    public async Task ImportOfAnExistingListIsIdempotent()
    {
        var rows = new List<StreakRecord> { Old, Old with { Chat = "0:1:456:321", ActiveBefore = 800 } };
        Task<StreakImport> Scan(IEnumerable<string> saved) => StreakImport.FindAsync(rows, saved, 700,
            (id, _) => Task.FromResult<string?>("user" + id), _ => throw new Exception(), default);
        var first = await Scan([]);
        Assert.Equal(2, first.NewFriends.Count);
        var again = await Scan(first.NewFriends.Select(f => f.Handle));
        Assert.Empty(again.NewFriends);
        Assert.Equal(2, again.Existing);
    }

    [Fact]
    public async Task ImportVerifiesTheIdBehindEachCanonicalLinkWithoutSending()
    {
        var handler = new Fixture { Before = [..Row(), ..Row("0:1:456:321")] };
        var result = await handler.Api().DiscoverAsync([], 700, _ => throw new Exception(), default);
        Assert.Equal("123", Assert.Single(result.NewFriends).Peer);
        Assert.Equal(1, result.Unverified);
        Assert.Equal(0, handler.Posts);
        Assert.Equal(0, handler.Info);
        Assert.Equal(1, handler.Lists);
    }

    [Theory]
    [InlineData("https://example.com/@test")]
    [InlineData("http://www.tiktok.com/@test")]
    [InlineData("https://www.tiktok.com/login")]
    [InlineData("https://www.tiktok.com/@test/unexpected")]
    public async Task ImportRejectsUntrustedLinks(string url)
    {
        var handler = new Fixture { Link = url };
        var result = await handler.Api().DiscoverAsync([], 700, _ => throw new Exception(), default);
        Assert.Empty(result.NewFriends);
        Assert.Equal(1, result.Unverified);
        Assert.Equal(0, handler.Posts);
    }
}
