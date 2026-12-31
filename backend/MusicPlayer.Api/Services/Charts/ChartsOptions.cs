namespace MusicPlayer.Api.Services.Charts;

public sealed class ChartsOptions
{
    public bool ListenBrainzEnabled { get; set; }
    public int RefreshMinutes { get; set; } = 120;
    public int RetryMinutes { get; set; } = 15;
    public int MaxSourceAgeHours { get; set; } = 336;
    public int MaxViralSourceAgeHours { get; set; } = 72;
    public int ActiveMinutes { get; set; } = 1440;

    public LicensedChartFeedOptions Popular { get; set; } = new();
    public LicensedChartFeedOptions Viral { get; set; } = new();
    public LastFmChartOptions LastFm { get; set; } = new();

    public TimeSpan Refresh => TimeSpan.FromMinutes(Math.Clamp(RefreshMinutes, 5, 180));
    public TimeSpan Retry => TimeSpan.FromMinutes(Math.Clamp(RetryMinutes, 1, 60));
    public TimeSpan MaxSourceAge(string kind) => TimeSpan.FromHours(kind == "viral"
        ? Math.Clamp(MaxViralSourceAgeHours, 1, 72)
        : Math.Clamp(MaxSourceAgeHours, 1, 336));
    public TimeSpan ActiveAge => TimeSpan.FromMinutes(Math.Clamp(ActiveMinutes, 10, 1440));
}

public sealed class LicensedChartFeedOptions
{
    // Opt-in only after an operator verifies chart redistribution rights.
    public bool Enabled { get; set; }
    public string EndpointTemplate { get; set; } = "";
    public string Source { get; set; } = "";
    public string BearerToken { get; set; } = "";
    public string[] LinkHosts { get; set; } = Array.Empty<string>();
    public string[] ItemSources { get; set; } = Array.Empty<string>();
    public string[] ArtworkHosts { get; set; } = Array.Empty<string>();
}

public sealed class LastFmChartOptions
{
    // Disabled until the operator has verified permitted public display and caching.
    public bool Enabled { get; set; }
    public string ApiKey { get; set; } = "";
}