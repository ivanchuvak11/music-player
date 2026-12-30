using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using MusicPlayer.Api.DTOs.Charts;
using MusicPlayer.Api.Infrastructure;
using Microsoft.Extensions.Options;

namespace MusicPlayer.Api.Services.Charts;

public interface IChartFeed
{
    bool IsConfigured(ChartKey key);
    string CacheScope(ChartKey key);
    Task<ChartSnapshotDto?> FetchAsync(ChartKey key, CancellationToken cancellationToken);
}

// A provider-neutral adapter for an operator-owned/contractually licensed
// metadata feed. It does not extract, download, or proxy any music.
public sealed class LicensedChartFeed : IChartFeed
{
    public const string HttpClientName = "LicensedChartFeed";
    private const int MaxPayloadBytes = 1024 * 1024;
    private static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    private readonly IHttpClientFactory _http;
    private readonly ChartsOptions _options;
    private readonly TimeProvider _clock;

    public LicensedChartFeed(IHttpClientFactory http, IOptions<ChartsOptions> options, TimeProvider clock)
    {
        _http = http;
        _options = options.Value;
        _clock = clock;
    }

    private LicensedChartFeedOptions For(ChartKey key) =>
        key.Kind == "viral" ? _options.Viral : _options.Popular;

    private Uri? Endpoint(ChartKey key, LicensedChartFeedOptions config)
    {
        if (!config.Enabled || !CleanText(config.Source, 80) ||
            !config.EndpointTemplate.Contains("{region}", StringComparison.Ordinal) ||
            config.LinkHosts.Length == 0)
            return null;

        // Only query/path substitutions; do not allow user-controlled hostnames.
        var template = config.EndpointTemplate;
        if (!template.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            return null;
        var authorityEnd = template.IndexOfAny(['/', '?', '#'], "https://".Length);
        if (authorityEnd < 0 || template["https://".Length..authorityEnd].Contains('{') ||
            template["https://".Length..authorityEnd].Contains('}'))
            return null;
        var sample = template.Replace("{region}", "UA", StringComparison.Ordinal)
            .Replace("{kind}", key.Kind, StringComparison.Ordinal);
        var resolved = template.Replace("{region}", key.Region, StringComparison.Ordinal)
            .Replace("{kind}", key.Kind, StringComparison.Ordinal);
        if (!SecureHttps(sample, out var sampleUri) ||
            !SecureHttps(resolved, out var uri) ||
            !string.Equals(sampleUri!.Host, uri!.Host, StringComparison.OrdinalIgnoreCase) ||
            resolved.Contains('{') || resolved.Contains('}') || !string.IsNullOrEmpty(uri.Fragment))
            return null;

        return uri;
    }

    public bool IsConfigured(ChartKey key) => Endpoint(key, For(key)) is not null;

    public string CacheScope(ChartKey key)
    {
        var config = For(key);
        // Changing feed configuration invalidates previously cached metadata.
        // A secret is not part of the cache key or logs.
        return Hash(JsonSerializer.Serialize(new
        {
            config.Source,
            config.EndpointTemplate,
            config.LinkHosts,
            config.ArtworkHosts,
            config.ItemSources,
            MaxAgeHours = _options.MaxSourceAge(key.Kind).TotalHours
        }, Json));
    }

    public async Task<ChartSnapshotDto?> FetchAsync(ChartKey key, CancellationToken cancellationToken)
    {
        var config = For(key);
        var endpoint = Endpoint(key, config);
        if (endpoint is null) return null;

        using var request = new HttpRequestMessage(HttpMethod.Get, endpoint);
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        if (!string.IsNullOrWhiteSpace(config.BearerToken))
            request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", config.BearerToken);

        using var client = _http.CreateClient(HttpClientName);
        using var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        if (!response.IsSuccessStatusCode ||
            response.Content.Headers.ContentLength > MaxPayloadBytes)
            return null;

        // Bound actual bytes even if Content-Length is missing or inaccurate.
        using var source = await response.Content.ReadAsStreamAsync(cancellationToken);
        using var buffer = new MemoryStream();
        var block = new byte[8192];
        int count;
        while ((count = await source.ReadAsync(block.AsMemory(), cancellationToken)) != 0)
        {
            if (buffer.Length + count > MaxPayloadBytes) return null;
            await buffer.WriteAsync(block.AsMemory(0, count), cancellationToken);
        }

        buffer.Position = 0;
        var raw = await JsonSerializer.DeserializeAsync<FeedPayload>(buffer, Json, cancellationToken);
        return Validate(raw, key, config);
    }

    private ChartSnapshotDto? Validate(FeedPayload? raw, ChartKey key, LicensedChartFeedOptions config)
    {
        if (raw is null || raw.Region != key.Region || raw.Kind != key.Kind ||
            raw.Source != config.Source || raw.UpdatedAt is null ||
            raw.Items is null || raw.Items.Count == 0 || raw.Items.Count > 200)
            return null;

        var now = _clock.GetUtcNow();
        var updated = raw.UpdatedAt.Value.ToUniversalTime();
        if (updated > now.AddMinutes(5) || now - updated >= _options.MaxSourceAge(key.Kind))
            return null;

        // Never silently re-rank, normalize, or mix providers. Strictly validate
        // ordinal ranks as the licensed source supplied them.
        var rows = raw.Items.OrderBy(x => x?.Rank).ToArray();
        var validated = new List<ChartItemDto>();
        var urls = new HashSet<string>(StringComparer.Ordinal);
        var previousRank = 0;
        for (var i = 0; i < rows.Length; i++)
        {
            var row = rows[i];
            if (row is null || row.Rank <= previousRank || row.Rank > 10000 ||
                !CleanText(row.Title, 300) || !CleanText(row.Artist, 300) ||
                !CleanText(row.Source, 80) || !AllowedSource(row.Source!, config) ||
                !AllowedLink(row.Url, config.LinkHosts, out var link))
                return null;

            previousRank = row.Rank;
            var canonicalLink = ChartLinks.CanonicalContentPage(new Uri(link!));
            if (canonicalLink is null || !urls.Add(canonicalLink))
                return null;

            // Artwork is optional; invalid artwork must not break chart access.
            string? artwork = null;
            if (row.ArtworkUrl is not null &&
                AllowedLink(row.ArtworkUrl, config.ArtworkHosts, out var safeArt))
                artwork = safeArt;

            if (i < 50)
                validated.Add(new ChartItemDto(row.Rank, row.Title!, row.Artist!, canonicalLink, row.Source!, artwork));
        }

        var id = Hash(JsonSerializer.Serialize(new
        {
            key.Region,
            key.Kind,
            UpdatedAt = updated,
            config.Source,
            Items = validated
        }, Json));
        return new ChartSnapshotDto(key.Region, key.Kind, "ready", id, updated, config.Source, validated);
    }

    private static bool AllowedSource(string source, LicensedChartFeedOptions config) =>
        config.ItemSources.Length == 0
            ? string.Equals(source, config.Source, StringComparison.Ordinal)
            : config.ItemSources.Contains(source, StringComparer.Ordinal);

    private static bool CleanText(string? text, int max) =>
        !string.IsNullOrWhiteSpace(text) && text.Length <= max &&
        text == text.Trim() && !text.Any(char.IsControl);

    private static bool SecureHttps(string? text, out Uri? uri)
    {
        uri = null;
        if (text is null || text.Length > 2048 || text.Any(char.IsControl) ||
            !UrlSafetyValidator.IsSafeExternalHttpUrl(text, out var parsed) ||
            parsed is null || parsed.Scheme != Uri.UriSchemeHttps || !parsed.IsDefaultPort ||
            parsed.HostNameType != UriHostNameType.Dns)
            return false;

        uri = parsed;
        return true;
    }

    private static bool AllowedLink(string? text, string[] hosts, out string? url)
    {
        url = null;
        if (!SecureHttps(text, out var uri) ||
            !hosts.Any(h => string.Equals(h, uri!.IdnHost, StringComparison.OrdinalIgnoreCase)))
            return false;

        url = uri!.AbsoluteUri;
        return true;
    }

    private static string Hash(string data) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(data))).ToLowerInvariant();

    private sealed record FeedPayload(
        string? Region, string? Kind, string? Source, DateTimeOffset? UpdatedAt, List<FeedItem?>? Items);

    private sealed record FeedItem(
        int Rank, string? Title, string? Artist, string? Url, string? Source, string? ArtworkUrl);
}
