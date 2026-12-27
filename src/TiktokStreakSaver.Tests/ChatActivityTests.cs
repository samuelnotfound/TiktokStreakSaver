using TiktokStreakSaver.Services;
using Xunit;

namespace TiktokStreakSaver.Tests;

public class ChatActivityTests
{
    [Theory]
    [InlineData(99, 99, false, false, false)]
    [InlineData(100, 99, true, true, true)]
    [InlineData(99, 100, false, true, false)]
    [InlineData(101, 100, true, true, false)]
    public void UsesLocalMidnightAndDistinguishesGroupActivity(
        long mine, long theirs, bool skipFriend, bool skipGroup, bool waiting)
    {
        var activity = new ChatActivity(mine, theirs, Math.Max(mine, theirs), 14, 0, 0, 0);
        Assert.Equal(skipFriend, activity.AlreadyActive(false, 100));
        Assert.Equal(skipGroup, activity.AlreadyActive(true, 100));
        Assert.Equal(waiting, activity.Waiting(100));
    }

    [Fact]
    public void RestoreWindowEndsAtDeadline()
    {
        Assert.True(ChatActivity.TryParse("ok|1|user|55|60|60|7|70|90|120".Split('|'), out var result));
        Assert.False(result.CanStillRestore(89));
        Assert.True(result.CanStillRestore(90));
        Assert.True(result.CanStillRestore(119));
        Assert.False(result.CanStillRestore(120));
    }

    [Fact]
    public void IncompleteHistoryCannotBeReadAsAnIdleChat()
    {
        Assert.False(ChatActivity.TryParse("ok|1|user".Split('|'), out _));
        Assert.False(ChatActivity.TryParse("ok|1|user|55|60||7|70|90|120".Split('|'), out _));
    }
}
