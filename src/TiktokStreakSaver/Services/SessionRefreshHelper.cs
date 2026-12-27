using TiktokStreakSaver.Services.Storage;

namespace TiktokStreakSaver.Services;

/// <summary>
/// Single source of truth for whether the user can run streaks (session + cookies).
/// </summary>
public static class SessionRefreshHelper
{
    public static Task<bool> RefreshAndGetRunReadyAsync(SessionService session)
    {
        return Task.FromResult(RefreshFromCookies(session));
    }

    private static bool RefreshFromCookies(SessionService session)
    {
        var previous = session.IsSessionValid();
        bool ready = TikTokWebViewHelper.HasValidSessionCookie();
        session.SetSessionValid(ready);

        if (ready != previous)
            SessionState.NotifyChanged();

        return ready;
    }

}
