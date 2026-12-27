using Android.App;
using Android.Content;
using Android.OS;
using AndroidX.Core.App;
using Android.Content.PM;
using TiktokStreakSaver.Models;
using TiktokStreakSaver.Streaks;
using TiktokStreakSaver.Services;
using TiktokStreakSaver.Platforms.Android;

namespace TiktokStreakSaver.Platforms.Android.Services;

[Service(Name = AppConstants.PackageName + ".Services.StreakService", ForegroundServiceType = global::Android.Content.PM.ForegroundService.TypeDataSync)]
[Microsoft.Maui.Controls.Internals.Preserve(AllMembers = true)]
public class StreakService : Service
{
    private const string ChannelId = "streak_service_channel";
    private const string ChannelName = "Streak Service";
    /// <summary>Ongoing foreground + completion / offline alerts that should be visible (not Low importance).</summary>
    private const string StatusChannelId = "streak_status_channel";
    private const string StatusChannelName = "Streak status";
    private const int NotificationId = 1001;

    private Handler? _mainHandler;
    private SettingsService? _settingsService;
    private List<FriendConfig>? _friendsToProcess;
    private StreakRunResult? _runResult;
    private HashSet<string>? _targetFriendIds;
    private PowerManager.WakeLock? _wakeLock;
    private readonly List<string> _disabledUsernames = new();

    // ── Randomized Normal Messages state ──
    private List<string>? _shuffledNormalMessages;
    private int _normalMessageIndex = 0;

    private readonly Random _rng = new();

    // ── Service lifecycle flags ──
    private bool _isCancelRequested = false;

    // ── Run-level mutex: prevents concurrent automation sessions ──
    private static volatile bool _isRunning = false;
    private static readonly object _runLock = new();

    /// <summary>
    /// True while an automation session is active. Checked by StreakScheduler.RunNow
    /// and OnStartCommand to prevent overlapping runs.
    /// </summary>
    public static bool IsRunning => _isRunning;

    private static int _pendingEvening;
    internal static void RequestEveningCheck() => System.Threading.Interlocked.Exchange(ref _pendingEvening, 1);
    private bool _evening;
    private bool _scheduledRun;
    private readonly List<string> _reminders = new();
    private int _cooldownSkippedCount = 0;
    private CancellationTokenSource? _restoreRun;
    private string? _restoreSummary;
    private StreakApi? _identitySession;
    private readonly HashSet<string> _verifiedFriends = new();
    private readonly List<string> _renames = new();

    private static readonly object LogLock = new();
    private static readonly List<string> _logs = new();

    public static List<string> GetLogs()
    {
        lock (LogLock)
            return new List<string>(_logs);
    }

    public static void ClearLogs()
    {
        lock (LogLock)
            _logs.Clear();
    }

    private static void AppLog(string phase, string username, string message)
    {
        var entry = $"[{DeviceClock.WithSeconds(DateTime.Now)}] [{phase}] [{username}] {message}";
        lock (LogLock)
            _logs.Add(entry);
        System.Diagnostics.Debug.WriteLine(entry);
    }

    public override void OnCreate()
    {
        base.OnCreate();

        // Create notification channel FIRST before anything else
        CreateNotificationChannel();
        CreateStatusNotificationChannel();

        _mainHandler = new Handler(Looper.MainLooper!);
        _settingsService = new SettingsService();
        AcquireWakeLock();

        // Start foreground IMMEDIATELY in OnCreate to avoid ANR
        StartForegroundServiceImmediate();
    }

    public override StartCommandResult OnStartCommand(Intent? intent, StartCommandFlags flags, int startId)
    {
        if (intent?.Action == "STOP_SERVICE")
        {
            _isCancelRequested = true;
            AppLog("SYSTEM", "-", "Service stop requested by user");
            CompleteService(false, "Run stopped by user.");
            return StartCommandResult.NotSticky;
        }

        // Ensure we're in foreground mode (in case OnCreate didn't complete it)
        StartForegroundServiceImmediate();

        // ── Run-level mutex: ignore duplicate starts while a session is active ──
        // IMPORTANT: Do not StopSelf() here — a second start (e.g. alarm + Run now) would kill the in-flight run.
        lock (_runLock)
        {
            if (_isRunning)
            {
                AppLog("SYSTEM", "-", "OnStartCommand ignored — automation already running");
                return StartCommandResult.NotSticky;
            }
            _isRunning = true;
        }

        _evening = intent?.Action == StreakScheduler.EveningAction;
        _scheduledRun = _evening || intent?.Action == AppConstants.ActionStreakAlarm;
        _reminders.Clear();
        var targetIds = intent?.GetStringExtra(StreakScheduler.ExtraTargetFriendIds);
        _targetFriendIds = string.IsNullOrWhiteSpace(targetIds)
            ? null
            : targetIds.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                .ToHashSet(StringComparer.Ordinal);
        _isCancelRequested = false;

        _mainHandler?.Post(StartMessaging);

        // Sticky: if Android kills the service mid-run, the system will recreate
        // the service so the run can resume.
        return StartCommandResult.Sticky;
    }

    private void StartForegroundServiceImmediate()
    {
        try
        {
            var notification = CreateNotification("Preparing to send streaks...");

            if (Build.VERSION.SdkInt >= BuildVersionCodes.Q)
            {
                // Android 10+ requires specifying the foreground service type
                StartForeground(NotificationId, notification, ForegroundService.TypeDataSync);
            }
            else
            {
                StartForeground(NotificationId, notification);
            }
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"StartForeground error: {ex.Message}");
        }
    }

    public override IBinder? OnBind(Intent? intent) => null;

    public override void OnDestroy()
    {
        _isCancelRequested = true;
        _restoreRun?.Cancel();
        // Safety net: release the run-level mutex if the service is destroyed
        // without CompleteService being called (e.g. system kill during a send).
        lock (_runLock)
        {
            _isRunning = false;
        }
        ReleaseWakeLock();
        base.OnDestroy();
    }

    private void AcquireWakeLock()
    {
        var powerManager = (PowerManager?)GetSystemService(PowerService);
        _wakeLock = powerManager?.NewWakeLock(WakeLockFlags.Partial, "TiktokStreakSaver::StreakWakeLock");
        // 30 minute ceiling — generous upper bound for a normal run with a large friend list.
        _wakeLock?.Acquire(30L * 60 * 1000);
    }

    private void ReleaseWakeLock()
    {
        if (_wakeLock?.IsHeld == true)
        {
            _wakeLock.Release();
        }
    }

    private void CreateNotificationChannel()
    {
        if (Build.VERSION.SdkInt >= BuildVersionCodes.O)
        {
            var notificationManager = (NotificationManager?)GetSystemService(NotificationService);
            if (notificationManager == null) return;

            // Check if channel already exists
            var existingChannel = notificationManager.GetNotificationChannel(ChannelId);
            if (existingChannel != null) return;

            var channel = new NotificationChannel(ChannelId, ChannelName, NotificationImportance.Low)
            {
                Description = "Notification channel for streak service"
            };
            channel.SetShowBadge(false);

            notificationManager?.CreateNotificationChannel(channel);
        }
    }

    private void CreateStatusNotificationChannel()
    {
        if (Build.VERSION.SdkInt >= BuildVersionCodes.O)
        {
            var notificationManager = (NotificationManager?)GetSystemService(NotificationService);
            if (notificationManager == null) return;

            if (notificationManager.GetNotificationChannel(StatusChannelId) != null) return;

            var channel = new NotificationChannel(StatusChannelId, StatusChannelName, NotificationImportance.Default)
            {
                Description = "Run results and connection issues"
            };
            notificationManager.CreateNotificationChannel(channel);
        }
    }

    private Notification CreateNotification(string message)
    {
        var intent = new Intent(this, typeof(MainActivity));
        intent.SetFlags(ActivityFlags.NewTask | ActivityFlags.ClearTop);
        var pendingIntent = PendingIntent.GetActivity(this, 0, intent, PendingIntentFlags.Immutable | PendingIntentFlags.UpdateCurrent);

        var builder = new NotificationCompat.Builder(this, ChannelId)
            .SetContentTitle("TikTok Streak Saver")
            .SetContentText(message)
            .SetStyle(new NotificationCompat.BigTextStyle().BigText(message))
            .SetSmallIcon(Resource.Drawable.ic_notification)
            .SetContentIntent(pendingIntent)
            .SetOngoing(true)
            .SetForegroundServiceBehavior(NotificationCompat.ForegroundServiceImmediate)
            .SetCategory(NotificationCompat.CategoryService)
            .SetPriority(NotificationCompat.PriorityLow)
            .SetProgress(0, 0, true);

        return builder.Build()!;
    }

    private void UpdateNotification(string message, int progress = -1, int max = 0)
    {
        var intent = new Intent(this, typeof(MainActivity));
        intent.SetFlags(ActivityFlags.NewTask | ActivityFlags.ClearTop);
        var pendingIntent = PendingIntent.GetActivity(this, 0, intent, PendingIntentFlags.Immutable | PendingIntentFlags.UpdateCurrent);

        var builder = new NotificationCompat.Builder(this, ChannelId)
            .SetContentTitle("TikTok Streak Saver")
            .SetContentText(message)
            .SetStyle(new NotificationCompat.BigTextStyle().BigText(message))
            .SetSmallIcon(Resource.Drawable.ic_notification)
            .SetContentIntent(pendingIntent)
            .SetOngoing(true)
            .SetForegroundServiceBehavior(NotificationCompat.ForegroundServiceImmediate)
            .SetCategory(NotificationCompat.CategoryService)
            .SetPriority(NotificationCompat.PriorityLow);

        if (progress >= 0 && max > 0)
            builder!.SetProgress(max, progress, false);
        else
            builder!.SetProgress(0, 0, true);

        var notificationManager = (NotificationManager?)GetSystemService(NotificationService);
        notificationManager?.Notify(NotificationId, builder.Build()!);
    }

    private async Task VerifyFriendsAsync(List<FriendConfig> friends, CancellationToken token)
    {
        using var budget = CancellationTokenSource.CreateLinkedTokenSource(token);
        budget.CancelAfter(TimeSpan.FromSeconds(90));
        try
        {
            UpdateNotification("Verifying TikTok accounts…");
            var api = _identitySession = AndroidStreaks.Connect();
            var seen = new HashSet<string>();
            // Manually entered usernames use the inbox until their first successful send.
            foreach (var group in friends.Where(f => f.TikTokId != null).Chunk(3))
            {
                var verified = await Task.WhenAll(group.Select(f =>
                    api.IdentityAsync(f.Username, f.TikTokId, budget.Token)));
                budget.Token.ThrowIfCancellationRequested();
                if (!api.SameSession) return;
                foreach (var (friend, result) in group.Zip(verified))
                {
                    if (result is not { } account)
                    {
                        continue;
                    }
                    if (!seen.Add(account.Peer)) continue;
                    var before = friend.Username;
                    if (_settingsService?.SaveIdentity(friend, account.Peer, account.Handle) != true) continue;
                    _verifiedFriends.Add(friend.Id);
                    if (before == friend.Username) continue;
                    _renames.Add($"@{before} → @{friend.Username}");
                    AppLog("RENAME", before, $"Same TikTok account now uses @{friend.Username}");
                }
            }
        }
        catch (Exception)
        {
            AppLog("IDENTITY", "-", "Account check incomplete. Unverified chats will be skipped.");
        }
    }

    private async Task CheckRestoresAsync(List<FriendConfig> friends, CancellationToken token)
    {
        using var budget = CancellationTokenSource.CreateLinkedTokenSource(token);
        budget.CancelAfter(TimeSpan.FromSeconds(90));
        int confirmed = 0, review = 0;
        try
        {
            UpdateNotification("Checking eligible streaks…");
            var api = _identitySession!;
            var restorer = AndroidStreaks.Restorer(api);
            var checks = await api.CheckAsync(friends.Select(f => f.Username), budget.Token,
                pins: AndroidStreaks.Pins(friends));
            foreach (var friend in checks.Values)
            {
                budget.Token.ThrowIfCancellationRequested();
                if (_settingsService?.GetAutoRestore() != true) break;
                if (friend.IsSaved || friend.At(DateTimeOffset.UtcNow.ToUnixTimeSeconds()) == Flame.Unknown)
                {
                    review++;
                    AppLog("RESTORE", friend.Handle, "Could not verify this streak");
                    continue;
                }
                bool StillEnabled() => !_isCancelRequested && _settingsService.GetAutoRestore() &&
                    _settingsService.GetEnabledFriends().Any(f => !f.IsGroup &&
                        f.TikTokId == friend.Peer && string.Equals(f.Username, friend.Handle, StringComparison.OrdinalIgnoreCase));
                var outcome = await restorer.TryAsync(friend, StillEnabled, budget.Token);
                if (outcome == RestoreResult.Skipped) continue;
                AppLog("RESTORE", friend.Handle, outcome.ToString());
                if (outcome == RestoreResult.Restored) confirmed++;
                else review++;
            }
            _restoreSummary = $"{confirmed} restored" + (review > 0 ? $", {review} to check in TikTok" : "");
        }
        catch (Exception)
        {
            // A failed lookup or restore must not prevent normal messaging.
            _restoreSummary = $"{confirmed} restored, streak check incomplete";
        }
        AppLog("RESTORE", "-", _restoreSummary);
    }

    private async void StartMessaging()
    {
        try
        {

            var isTargetedRetry = _targetFriendIds is { Count: > 0 };
            _runResult = new StreakRunResult { IsTargetedRetry = isTargetedRetry };
            _cooldownSkippedCount = 0;
            _restoreSummary = null;
            _verifiedFriends.Clear();
            _renames.Clear();
            _identitySession = null;
            ClearLogs();

            _friendsToProcess = new List<FriendConfig>();

            if (_scheduledRun && !isTargetedRetry && _settingsService?.IsScheduled() == true &&
                NetworkConnectivity.HasWifiOrCellularInternet(this))
            {
                UpdateNotification("Looking for new streaks", 0, 0);
                await AutoStreakImport.RefreshAsync(_settingsService);
                if (_isCancelRequested) return;
                if (!_settingsService.IsScheduled())
                {
                    CompleteService(false, "Scheduled runs are off.");
                    return;
                }
            }

            var allEnabled = _settingsService?.GetEnabledFriends() ?? new List<FriendConfig>();
            if (isTargetedRetry)
            {
                allEnabled = allEnabled
                    .Where(friend => _targetFriendIds!.Contains(friend.Id))
                    .ToList();
                AppLog("SYSTEM", "-", $"Targeted retry requested for {_targetFriendIds!.Count} IDs; {allEnabled.Count} enabled targets matched");
            }
            var today = DateTime.Now.Date;

            foreach (var friend in allEnabled)
            {
                if (!_evening && friend.IsGroup) continue;
                if (!_evening && !isTargetedRetry &&
                    friend.LastMessageSent.HasValue &&
                    friend.LastMessageSent.Value.Date == today)
                {
                    _cooldownSkippedCount++;
                    AppLog("SKIP", $"@{friend.Username}",
                        $"Already messaged today at {DeviceClock.Time(friend.LastMessageSent.Value)}");
                }
                else
                {
                    _friendsToProcess.Add(friend);
                }
            }

            ApplyChatPriority(_friendsToProcess);

            // Initialize randomized message pool if user opted in.
            if (_settingsService?.GetRandomizeNormalMessages() == true)
            {
                _shuffledNormalMessages = new List<string>(SettingsService.BuiltInStreakMessages);
                ShuffleList(_shuffledNormalMessages);
                _normalMessageIndex = 0;
                AppLog("SYSTEM", "-", $"Randomized messages enabled: {_shuffledNormalMessages.Count} variants loaded");
            }
            else
            {
                _shuffledNormalMessages = null;
            }

            AppLog("SYSTEM", "-",
                $"Starting automation: {_friendsToProcess.Count} to process, {_cooldownSkippedCount} skipped (already sent today)");

            // The send cooldown is independent of restoration. Respect targeted
            // retries and never include a disabled friend or a group chat.
            var autoRestore = !_evening && _settingsService?.GetAutoRestore() == true;
            var direct = allEnabled.Where(f => !f.IsGroup).ToList();
            if (autoRestore && direct.Count != 0)
            {
                if (!NetworkConnectivity.HasWifiOrCellularInternet(this))
                {
                    CompleteSkippedNoNetwork();
                    return;
                }
                using var run = new CancellationTokenSource();
                _restoreRun = run;
                try
                {
                    await VerifyFriendsAsync(direct, run.Token);
                    if (run.IsCancellationRequested || _isCancelRequested) return;
                    if (_verifiedFriends.Count > 0)
                        await CheckRestoresAsync(direct.Where(f => _verifiedFriends.Contains(f.Id)).ToList(), run.Token);
                    if (run.IsCancellationRequested || _isCancelRequested) return;
                }
                finally
                {
                    if (_restoreRun == run) _restoreRun = null;
                }
            }

            if (_friendsToProcess.Count == 0)
            {
                var msg = _cooldownSkippedCount > 0
                    ? $"All {_cooldownSkippedCount} friends already messaged today"
                    : isTargetedRetry
                        ? "No matching enabled retry targets"
                    : "No friends configured";
                CompleteService(_cooldownSkippedCount > 0 || allEnabled.Any(f => f.IsGroup), msg);
                return;
            }

            if (!NetworkConnectivity.HasWifiOrCellularInternet(this))
            {
                if (_evening) CompleteService(false, "Evening check offline");
                else CompleteSkippedNoNetwork();
                return;
            }

            var settings = _settingsService!;
            using var native = new NativeMessenger();
            var done = 0;
            foreach (var friend in _friendsToProcess)
            {
                if (_isCancelRequested) return;
                var label = friend.IsGroup ? friend.DisplayName : $"@{friend.Username}";
                UpdateNotification($"Checking {label}", done, _friendsToProcess.Count);
                string status;
                var held = settings.HasPendingSend(friend.Id);
                {
                    var match = await native.PrepareAsync(friend);
                    if (_isCancelRequested) return;
                    status = match.Status;
                    var current = settings.GetEnabledFriends().Find(f => f.Id == friend.Id);
                    if (!native.Connected) status = "login";
                    if (current == null || current.IsGroup != friend.IsGroup ||
                        current.Username != friend.Username || current.DisplayName != friend.DisplayName ||
                        current.TikTokId != friend.TikTokId) status = "account";
                    if (status == "ok" && !friend.IsGroup && friend.TikTokId != null &&
                        !friend.Username.Equals(match.Handle, StringComparison.OrdinalIgnoreCase))
                    {
                        var old = friend.Username;
                        if (settings.SaveIdentity(friend, match.Peer, match.Handle))
                        {
                            _renames.Add($"@{old} \u2192 @{friend.Username}");
                            current = settings.GetEnabledFriends().Find(f => f.Id == friend.Id);
                            if (current == null) status = "account";
                        }
                        else status = "account";
                    }
                    if (status == "ok" && !friend.IsGroup && friend.TikTokId == null &&
                        settings.GetFriendsList().Any(f => !f.IsGroup && f.Id != friend.Id && f.TikTokId == match.Peer))
                        status = "duplicate";
                    if (status == "ok" && current != null)
                    {
                        var activity = native.Activity;
                        var midnight = ChatActivity.Midnight;
                        current.LastReply = activity.Theirs;
                        current.LastGroupActivity = activity.Last;
                        current.LastChatCheck = DateTimeOffset.Now.ToUnixTimeSeconds();
                        if (activity.Mine >= midnight)
                        {
                            current.LastMessageSent = ChatActivity.Local(activity.Mine);
                            settings.SetPendingSend(friend.Id, false);
                        }
                        settings.UpdateFriend(current);
                        if (_evening && !friend.IsGroup)
                        {
                            if (activity.CanStillRestore(current.LastChatCheck))
                                _reminders.Add($"{label} restore by {DeviceClock.WithDate(ChatActivity.Local(activity.RestoreUntil))}");
                            else if (activity.Waiting(midnight)) _reminders.Add($"{label} has not replied");
                            AppLog("CHECK", label, "Evening check completed");
                            continue;
                        }
                        if (activity.AlreadyActive(friend.IsGroup, midnight) ||
                            (friend.IsGroup && current.LastMessageSent?.Date == DateTime.Today))
                        {
                            AppLog("SKIP", label, friend.IsGroup ? "Group active today" : "Already sent today");
                            _cooldownSkippedCount++;
                            continue;
                        }
                        if (held && !isTargetedRetry) status = "unconfirmed";
                    }
                    if (status == "ok")
                    {
                        var text = NextMessage();
                        if (string.IsNullOrWhiteSpace(text) || text.Contains('\0')) status = "empty";
                        else
                        {
                            settings.SetPendingSend(friend.Id, true);
                            UpdateNotification($"Sending to {label}", done, _friendsToProcess.Count);
                            status = await native.SendAsync(text);
                            if (_isCancelRequested) return;
                            if (!native.Connected) status = "unconfirmed";
                            if (status == "ok" && !friend.IsGroup && friend.TikTokId == null)
                                settings.SaveIdentity(friend, match.Peer, match.Handle);
                        }
                    }
                }

                if (_evening && !friend.IsGroup)
                {
                    _reminders.Add($"Could not check {label}");
                    AppLog("CHECK", label, NativeMessenger.Explain(status));
                    continue;
                }
                var success = status == "ok";
                var error = success ? null : NativeMessenger.Explain(status);
                var saved = settings.GetFriendsList().Find(f => f.Id == friend.Id);
                if (saved != null && saved.IsGroup == friend.IsGroup && saved.Username == friend.Username &&
                    (!friend.IsGroup || saved.DisplayName == friend.DisplayName))
                {
                    if (success)
                    {
                        saved.SuccessCount++;
                        saved.ConsecutiveFailures = 0;
                        saved.LastMessageSent = DateTime.Now;
                        if (saved.IsGroup) saved.LastGroupActivity = DateTimeOffset.Now.ToUnixTimeSeconds();
                    }
                    else
                    {
                        saved.FailureCount++;
                        saved.ConsecutiveFailures++;
                        if (settings.GetSkipUnreachableUsers() && status == "missing" && saved.ConsecutiveFailures >= 3)
                        {
                            saved.IsEnabled = false;
                            _disabledUsernames.Add(label);
                        }
                    }
                    settings.UpdateFriend(saved);
                }
                if (success || status == "rejected" && !held) settings.SetPendingSend(friend.Id, false);
                _runResult!.FriendResults.Add(new FriendMessageResult
                {
                    FriendId = friend.Id, Username = friend.IsGroup ? friend.DisplayName : friend.Username,
                    Success = success, ErrorMessage = error
                });
                AppLog(success ? "SUCCESS" : "FAIL", label, error ?? "Message confirmed in history");
                done++;
                UpdateNotification($"{done}/{_friendsToProcess.Count} - {label}", done, _friendsToProcess.Count);
                if (status == "login" || !success && !settings.GetSkipUnreachableUsers()) break;
            }
            var sent = _runResult!.FriendResults.Count(r => r.Success);
            CompleteService(sent == _runResult.FriendResults.Count, $"{sent} messages confirmed");
        }
        catch (Exception ex)
        {
            if (!_isCancelRequested)
                CompleteService(false, $"Messaging stopped ({ex.GetType().Name}). Check History before retrying.");
        }
    }

    private string NextMessage()
    {
        if (_shuffledNormalMessages is not { Count: > 0 } pool)
            return _settingsService?.GetMessageText() ?? SettingsService.DefaultMessage;
        if (_normalMessageIndex >= pool.Count)
        {
            ShuffleList(pool);
            _normalMessageIndex = 0;
        }
        return pool[_normalMessageIndex++];
    }

    private void ShuffleList<T>(List<T> list)
    {
        for (int i = list.Count - 1; i > 0; i--)
        {
            int j = _rng.Next(i + 1);
            (list[i], list[j]) = (list[j], list[i]);
        }
    }

    private void ApplyChatPriority(List<FriendConfig> friends)
    {
        var priority = _settingsService?.GetChatPriority() ?? SettingsService.ChatPriorityMixed;
        if (priority == SettingsService.ChatPriorityMixed)
            return;

        bool groupsFirst = priority == SettingsService.ChatPriorityGroupsFirst;
        var ordered = friends
            .Select((friend, index) => new { friend, index })
            .OrderBy(item => item.friend.IsGroup == groupsFirst ? 0 : 1)
            .ThenBy(item => item.index)
            .Select(item => item.friend)
            .ToList();
        friends.Clear();
        friends.AddRange(ordered);
        AppLog("SYSTEM", "-", $"Chat priority applied: {priority}");
    }

    private PendingIntent CreateMainActivityPendingIntent()
    {
        var intent = new Intent(this, typeof(MainActivity));
        intent.SetFlags(ActivityFlags.NewTask | ActivityFlags.ClearTop);
        return PendingIntent.GetActivity(this, 1, intent, PendingIntentFlags.Immutable | PendingIntentFlags.UpdateCurrent)!;
    }

    private void CompleteSkippedNoNetwork()
    {
        try
        {
            if (_runResult != null && _settingsService != null)
            {
                _runResult.Success = false;
                _runResult.ErrorMessage = "Skipped: no Wi‑Fi or mobile data";
                _settingsService.AddRunResult(_runResult);
            }

            var attempt = StreakScheduler.TryScheduleRetryOrGiveUp(this, SettingsService.FailureReasonNoNetwork);
            var max = SettingsService.MaxRetriesPerDay;

            string title;
            string body;
            if (attempt > 0)
            {
                title = "TikTok Streak Saver — offline";
                body = $"No Wi‑Fi or mobile data. Streak run skipped; retrying in 1 hour (attempt {attempt}/{max}).";
                UpdateNotification($"No Wi‑Fi or mobile data — retry in 1 hour ({attempt}/{max})");
            }
            else
            {
                title = "TikTok Streak Saver — gave up for today";
                body = $"No Wi‑Fi or mobile data after {max} retries. Will try again on the next scheduled run.";
                UpdateNotification($"No Wi‑Fi or mobile data — {max} retries exhausted");
            }

            var finalNotification = new NotificationCompat.Builder(this, StatusChannelId)
                .SetContentTitle(title)
                .SetContentText(body)
                .SetStyle(new NotificationCompat.BigTextStyle().BigText(body))
                .SetSmallIcon(Resource.Drawable.ic_notification)
                .SetContentIntent(CreateMainActivityPendingIntent())
                .SetAutoCancel(true)
                .SetPriority(NotificationCompat.PriorityDefault)
                .Build()!;

            var notificationManager = (NotificationManager?)GetSystemService(NotificationService);
            notificationManager?.Notify(NotificationId + 1, finalNotification);
        }
        finally
        {
            lock (_runLock)
            {
                _isRunning = false;
            }

            StopForeground(StopForegroundFlags.Remove);
            StopSelf();
            if (System.Threading.Interlocked.Exchange(ref _pendingEvening, 0) == 1 &&
                _settingsService?.IsScheduled() == true && !_isCancelRequested)
            {
                var next = new Intent(this, typeof(StreakService));
                next.SetAction(StreakScheduler.EveningAction);
                if (Build.VERSION.SdkInt >= BuildVersionCodes.O) StartForegroundService(next);
                else StartService(next);
            }
        }
    }

    private void CompleteService(bool success, string message)
    {
        _restoreRun?.Cancel();
        try
        {
            // Update run result
            if (_runResult != null && _settingsService != null)
            {
                _runResult.Success = success;
                _runResult.ErrorMessage = success ? null : message;
                _settingsService.AddRunResult(_runResult);
                if (!_evening) _settingsService.SetLastRunTime(DateTime.Now);
            }

            // Show completion notification
            var results = _runResult?.FriendResults ?? new List<FriendMessageResult>();
            var successCount = results.Count(r => r.Success);
            var failedResults = results.Where(r => !r.Success).ToList();
            var totalAttempted = results.Count;

            var summaryParts = new List<string>();
            if (totalAttempted > 0)
                summaryParts.Add($"{successCount}/{totalAttempted} sent");

            if (failedResults.Count > 0)
            {
                var failedNames = failedResults
                    .Select(GetResultDisplayLabel)
                    .Where(name => !string.IsNullOrWhiteSpace(name))
                    .Distinct(StringComparer.OrdinalIgnoreCase)
                    .ToList();
                var visibleNames = string.Join(", ", failedNames.Take(5));
                var remaining = Math.Max(0, failedNames.Count - 5);
                var namesText = string.IsNullOrEmpty(visibleNames)
                    ? string.Empty
                    : $" ({visibleNames}{(remaining > 0 ? $", +{remaining} more" : string.Empty)})";
                summaryParts.Add($"{failedResults.Count} failed{namesText}");
            }

            if (_disabledUsernames.Count > 0)
                summaryParts.Add($"{_disabledUsernames.Count} disabled");
            if (_cooldownSkippedCount > 0)
                summaryParts.Add($"{_cooldownSkippedCount} already sent today");

            string finalText = summaryParts.Count > 0
                ? $"Done: {string.Join(", ", summaryParts)}"
                : $"Stopped: {message}";
            if (_evening)
                finalText = (_reminders.Count > 0 ? string.Join(" / ", _reminders) : "Evening check complete") +
                    (totalAttempted > 0 ? $" - {successCount} group messages confirmed" : "");
            if (_restoreSummary != null) finalText += $" · {_restoreSummary}";
            if (_renames.Count > 0) finalText += $" · Username changed: {string.Join(", ", _renames)}";

            var finalNotification = new NotificationCompat.Builder(this, StatusChannelId)
                .SetContentTitle("TikTok Streak Saver")
                .SetContentText(finalText)
                .SetStyle(new NotificationCompat.BigTextStyle().BigText(finalText))
                .SetSmallIcon(Resource.Drawable.ic_notification)
                .SetContentIntent(CreateMainActivityPendingIntent())
                .SetAutoCancel(true)
                .SetPriority(NotificationCompat.PriorityDefault)
                .Build()!;

            var notificationManager = (NotificationManager?)GetSystemService(NotificationService);
            notificationManager?.Notify(NotificationId + 1, finalNotification);

            // Re-arm the scheduler if scheduling is enabled. Either:
            //   - everything succeeded → normal next-run slot, retry counter reset
            //   - anything failed → 1-hour retry (up to MaxRetriesPerDay), then normal slot
            if (!_evening && _settingsService?.IsScheduled() == true)
            {
                bool allSucceeded = success
                    && (_runResult?.FriendResults.Count == 0
                        || _runResult.FriendResults.All(r => r.Success));

                if (allSucceeded)
                {
                    _settingsService.ResetTodayRetryCount();
                    _settingsService.SetLastRunFailed(false, null);
                    StreakScheduler.ScheduleNextRun(this);
                }
                else
                {
                    var attempt = StreakScheduler.TryScheduleRetryOrGiveUp(this, SettingsService.FailureReasonSendError);
                    if (attempt > 0)
                        AppLog("SYSTEM", "-", $"Run had errors — scheduled hourly retry {attempt}/{SettingsService.MaxRetriesPerDay}");
                    else
                        AppLog("SYSTEM", "-", $"Run had errors — retry budget exhausted, normal next-run slot scheduled");
                }
            }

            AppLog("SYSTEM", "-", $"Run complete: {(success ? "Success" : message)}");
        }
        finally
        {
            // ── Clear the run-level mutex on ALL exit paths ──
            lock (_runLock)
            {
                _isRunning = false;
            }

            StopForeground(StopForegroundFlags.Remove);
            StopSelf();
            if (System.Threading.Interlocked.Exchange(ref _pendingEvening, 0) == 1 &&
                _settingsService?.IsScheduled() == true && !_isCancelRequested)
            {
                var next = new Intent(this, typeof(StreakService));
                next.SetAction(StreakScheduler.EveningAction);
                if (Build.VERSION.SdkInt >= BuildVersionCodes.O) StartForegroundService(next);
                else StartService(next);
            }
        }
    }

    private string GetResultDisplayLabel(FriendMessageResult result)
    {
        var friend = _friendsToProcess?.FirstOrDefault(f => f.Id == result.FriendId);
        if (friend?.IsGroup == true)
            return string.IsNullOrWhiteSpace(friend.DisplayName) ? result.Username : friend.DisplayName;

        var username = friend?.Username;
        if (string.IsNullOrWhiteSpace(username))
            username = result.Username;
        return string.IsNullOrWhiteSpace(username) ? string.Empty : $"@{username}";
    }
}
