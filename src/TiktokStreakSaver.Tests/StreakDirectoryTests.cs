using TiktokStreakSaver.Streaks;
using Xunit;

namespace TiktokStreakSaver.Tests;

public class StreakDirectoryTests
{
    private const string Sample = """
        {
          "available":true,"skipped":1,
          "account":{"id":"10","username":"owner","name":"Owner","avatar":"https://example.test/owner"},
          "friends":[
             {"id":"20","username":"friend","name":"Sunny","chat":"0:1:20:10","days":12,"active":101,"end":120,"until":140},
             {"id":"30","username":"other","name":"","chat":"0:1:10:30","days":4,"active":100,"end":110,"until":130},
             {"id":"40","username":"wrong","name":"","chat":"0:1:30:40","days":9,"active":95,"end":120,"until":140},
             {"id":"10","username":"owner","name":"","chat":"0:1:10:20","days":12,"active":101,"end":120,"until":140}
          ]
        }
        """;

    [Fact]
    public void ReadsOwnerAndBothFlamesButExcludesSelfAndUnrelatedPairs()
    {
        var parsed = StreakDirectory.Read(Sample, 100);
        Assert.Equal("owner", parsed.Account?.Username);
        Assert.Equal("https://example.test/owner", parsed.Account?.Avatar);
        Assert.Equal(3, parsed.Skipped);
        Assert.Collection(parsed.Friends,
            f => { Assert.Equal("Sunny", f.DisplayName); Assert.Equal(Flame.Bright, f.At(100)); },
            f => Assert.Equal(Flame.Gray, f.At(100)));
    }

    [Fact]
    public void EndedOrUnavailableStreaksAreNeverAdded()
    {
        Assert.Empty(StreakDirectory.Read(Sample, 120).Friends);
        Assert.Empty(StreakDirectory.Read(Sample.Replace("true", "false"), 100).Friends);
    }

    [Fact]
    public void ReviewLeavesExistingNamesAndIdConflictsAlone()
    {
        var rows = StreakDirectory.Read(Sample, 100);
        var review = new StreakImport(rows.Friends, 0, 0).Review(
            [("old_name", "20", "My friend"), ("other", "77", "")]);
        Assert.Empty(review.NewFriends);
        Assert.Empty(review.NameUpdates);
        Assert.Equal(1, review.Existing);
        Assert.Equal(1, review.Unverified);
    }
}
