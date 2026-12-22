namespace TiktokStreakSaver.Pages;

[Microsoft.Maui.Controls.Internals.Preserve(AllMembers = true)]
public partial class PrivacyPage : ContentPage
{
#if ANDROID
    private const string ProjectUrl = "https://github.com/samuelnotfound/TiktokStreakSaver";
#else
    private const string ProjectUrl = "https://github.com/Jon2G/TiktokStreakSaver";
#endif
    private const string PolicyUrl = ProjectUrl + "/blob/main/PRIVACY.md";

    public PrivacyPage()
    {
        InitializeComponent();
    }

    protected override async void OnAppearing()
    {
        base.OnAppearing();

        this.Opacity = 0;
        this.TranslationY = 12;
        await Task.WhenAll(
            this.FadeTo(1, 280, Easing.SinInOut),
            this.TranslateTo(0, 0, 280, Easing.SinInOut));
    }

    private async void OnBackClicked(object? sender, EventArgs e)
    {
        await Navigation.PopAsync();
    }

    private async void OnViewOnGitHubClicked(object? sender, EventArgs e)
    {
        try
        {
            await Launcher.OpenAsync(PolicyUrl);
        }
        catch (Exception ex)
        {
            await DisplayAlert("Open Link", $"Could not open the link: {ex.Message}", "OK");
        }
    }

    private async void OnContactGitHubClicked(object? sender, EventArgs e)
    {
        try
        {
            await Launcher.OpenAsync(ProjectUrl);
        }
        catch (Exception ex)
        {
            await DisplayAlert("Open Link", $"Could not open the link: {ex.Message}", "OK");
        }
    }
}
