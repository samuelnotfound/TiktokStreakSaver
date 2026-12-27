namespace TiktokStreakSaver;

/// <summary>
/// Centralized package and intent constants (keep in sync with ApplicationId in csproj).
/// </summary>
[Microsoft.Maui.Controls.Internals.Preserve(AllMembers = true)]
public static class AppConstants
{
    public const string PackageName = "com.jon2g.tiktokstreaksaver";

    public const string ActionStreakAlarm = PackageName + ".ACTION_STREAK_ALARM";

    public const string AuthRequiredKey = "auth_required";

    public const string MessageTextFileName = "message_text.txt";

    public const string RandomizeMessagesFlagFileName = "randomize_normal_messages.bool";

    public const string DesktopChromeUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
}
