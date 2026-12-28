using System.Net;
using MusicPlayer.Api.Infrastructure;

namespace MusicPlayer.Api.Services;

public sealed class YouTubeCookieProvider
{
    private readonly Lazy<IReadOnlyList<Cookie>?> _cookies;

    public YouTubeCookieProvider(
        IConfiguration? configuration,
        ILogger<YouTubeCookieProvider> logger)
    {
        _cookies = new Lazy<IReadOnlyList<Cookie>?>(
            () => LoadCookies(configuration, logger),
            LazyThreadSafetyMode.ExecutionAndPublication);
    }

    public IReadOnlyList<Cookie>? GetCookies() => _cookies.Value;

    public static IReadOnlyList<Cookie>? LoadCookies(
        IConfiguration? configuration,
        ILogger logger)
    {
        try
        {
            // 1. Check raw cookies content in configuration / env var (e.g. YouTube__Cookies)
            var rawCookies = configuration?["YouTube:Cookies"];
            if (!string.IsNullOrWhiteSpace(rawCookies))
            {
                var parsed = NetscapeCookieParser.Parse(rawCookies);
                if (parsed.Count > 0)
                {
                    logger.LogInformation("Loaded {Count} YouTube cookies from configuration.", parsed.Count);
                    return parsed;
                }
            }

            // 2. Check cookies file path from configuration (e.g. YouTube:CookiesPath)
            var configuredPath = configuration?["YouTube:CookiesPath"];
            var candidatePaths = new List<string>();

            if (!string.IsNullOrWhiteSpace(configuredPath))
                candidatePaths.Add(configuredPath);

            // Default fallback locations in working directory or application root
            candidatePaths.Add("cookies.txt");
            candidatePaths.Add(Path.Combine(AppContext.BaseDirectory, "cookies.txt"));

            foreach (var path in candidatePaths)
            {
                if (File.Exists(path))
                {
                    var fileContent = File.ReadAllText(path);
                    var parsed = NetscapeCookieParser.Parse(fileContent);
                    if (parsed.Count > 0)
                    {
                        logger.LogInformation("Loaded {Count} YouTube cookies from file '{Path}'.", parsed.Count, path);
                        return parsed;
                    }
                }
            }
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Failed to load YouTube cookies.");
        }

        return null;
    }
}
