using System.Globalization;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.WebUtilities;
using Microsoft.Extensions.Options;
using MusicPlayer.Api.DTOs.Charts;

namespace MusicPlayer.Api.Services.Charts;

// Optional, deliberately separate native provider. Only enabled after the
// operator confirms API authorization/redistribution rights. No playback.
public sealed class LastFmChartFeed : IChartFeed
{
    private const int MaxPayloadBytes = 1024 * 1024;
    private readonly IHttpClientFactory _http;
    private readonly LastFmChartOptions _options;
    private readonly TimeProvider _clock;

    public LastFmChartFeed(IHttpClientFactory http, IOptions<ChartsOptions> options, TimeProvider clock)
    {
        _http = http;
        _options = options.Value.LastFm;
        _clock = clock;
    }

    public bool IsConfigured(ChartKey key) =>
        key.Kind == "popular" && _options.Enabled &&
        !string.IsNullOrWhiteSpace(_options.ApiKey) &&
        (key.Region == "GLOBAL" || CountryName(key.Region) is not null);

    public string CacheScope(ChartKey key) => "lastfm-native-v1";

    public async Task<ChartSnapshotDto?> FetchAsync(ChartKey key, CancellationToken cancellationToken)
    {
        if (!IsConfigured(key)) return null;
        var global = key.Region == "GLOBAL";
        var country = global ? null : CountryName(key.Region);
        var query = new Dictionary<string, string?>
        {
            ["method"] = global ? "chart.gettoptracks" : "geo.gettoptracks",
            ["api_key"] = _options.ApiKey,
            ["format"] = "json",
            ["limit"] = "50",
            ["page"] = "1"
        };
        if (country is not null) query["country"] = country;

        // Fixed official API endpoint; no operator-controlled target or redirects.
        var endpoint = QueryHelpers.AddQueryString("https://ws.audioscrobbler.com/2.0/", query);
        using var request = new HttpRequestMessage(HttpMethod.Get, endpoint);
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        using var client = _http.CreateClient(LicensedChartFeed.HttpClientName);
        using var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        if (!response.IsSuccessStatusCode || response.Content.Headers.ContentLength > MaxPayloadBytes)
            return null;

        using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
        using var buffer = new MemoryStream();
        var block = new byte[8192];
        int count;
        while ((count = await stream.ReadAsync(block.AsMemory(), cancellationToken)) != 0)
        {
            if (buffer.Length + count > MaxPayloadBytes) return null;
            await buffer.WriteAsync(block.AsMemory(0, count), cancellationToken);
        }
        buffer.Position = 0;
        using var json = await JsonDocument.ParseAsync(buffer, cancellationToken: cancellationToken);
        var root = json.RootElement;
        if (root.ValueKind != JsonValueKind.Object || root.TryGetProperty("error", out _))
            return null;

        if (!root.TryGetProperty("tracks", out var collection) &&
            (global || !root.TryGetProperty("toptracks", out collection)))
            return null;
        if (collection.ValueKind != JsonValueKind.Object ||
            !collection.TryGetProperty("track", out var tracks) ||
            tracks.ValueKind != JsonValueKind.Array || tracks.GetArrayLength() is < 1 or > 50)
            return null;

        if (!global &&
            (!collection.TryGetProperty("@attr", out var attr) ||
             !string.Equals(Text(attr, "country"), country, StringComparison.OrdinalIgnoreCase)))
            return null;

        var items = new List<ChartItemDto>();
        var links = new HashSet<string>(StringComparer.Ordinal);
        var ordinal = 0;
        foreach (var track in tracks.EnumerateArray())
        {
            var title = Text(track, "name");
            var artist = track.ValueKind == JsonValueKind.Object && track.TryGetProperty("artist", out var artistObject)
                ? Text(artistObject, "name")
                : null;
            var link = OfficialLink(Text(track, "url"));
            if (!ValidText(title) || !ValidText(artist))
                return null;

            // The official API returns ranked arrays. If it includes ranks,
            // validate them instead of inventing/reordering positions.
            var rank = ++ordinal;
            if (track.TryGetProperty("@attr", out var trackAttr) &&
                trackAttr.ValueKind == JsonValueKind.Object &&
                trackAttr.TryGetProperty("rank", out var supplied) &&
                !string.Equals(supplied.ToString(), rank.ToString(CultureInfo.InvariantCulture), StringComparison.Ordinal))
                return null;

            // Some legitimate unusual artist/song slugs may be unsuitable for
            // the common client URL policy. Omit that link/row, retain native gaps.
            if (link is null || !links.Add(link))
                continue;
            items.Add(new ChartItemDto(rank, title!, artist!, link, "Last.fm", null));
        }

        if (items.Count == 0) return null;

        // Last.fm does not expose the chart's publication timestamp.
        // Clearly label this timestamp as the time retrieved, not publication.
        var label = global ? "Last.fm global chart (retrieved)" : "Last.fm weekly country chart (retrieved)";
        var identity = JsonSerializer.Serialize(new { key.Region, key.Kind, Label = label, Items = items });
        var snapshotId = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(identity))).ToLowerInvariant();
        return new ChartSnapshotDto(key.Region, key.Kind, "ready", snapshotId, _clock.GetUtcNow(), label, items);
    }

    private static string? CountryName(string region)
    {
        try
        {
            return new RegionInfo(region).EnglishName;
        }
        catch (ArgumentException)
        {
            return null;
        }
    }

    private static string? Text(JsonElement item, string property) =>
        item.ValueKind == JsonValueKind.Object &&
        item.TryGetProperty(property, out var value) && value.ValueKind == JsonValueKind.String
            ? value.GetString()
            : null;

    private static bool ValidText(string? value) =>
        !string.IsNullOrWhiteSpace(value) && value.Length <= 300 &&
        value == value.Trim() && !value.Any(char.IsControl);

    private static string? OfficialLink(string? text)
    {
        if (text is null || text.Length > 2048 ||
            !Uri.TryCreate(text, UriKind.Absolute, out var url) ||
            url.Host is not ("last.fm" or "www.last.fm") ||
            !url.IsDefaultPort || !string.IsNullOrEmpty(url.UserInfo) ||
            url.Scheme is not ("http" or "https"))
            return null;

        // Official examples still emit HTTP metadata URLs; convert to secure
        // HTTPS same-host content pages without opening them.
        var secure = new UriBuilder(url) { Scheme = "https", Port = -1 }.Uri;
        return ChartLinks.CanonicalContentPage(secure);
    }
}

public sealed class ConfiguredChartFeed(
    LicensedChartFeed licensed, LastFmChartFeed lastFm, ListenBrainzChartFeed listenBrainz, IOptions<ChartsOptions> options) : IChartFeed
{
    // Explicitly selected sources only. No silent fallback from a configured
    // licensed ranking to another provider on errors.
    private IChartFeed For(ChartKey key) =>
        key.Kind != "popular" || options.Value.Popular.Enabled ? licensed :
        options.Value.LastFm.Enabled ? lastFm : listenBrainz;

    public bool IsConfigured(ChartKey key) => For(key).IsConfigured(key);
    public string CacheScope(ChartKey key) => For(key).CacheScope(key);
    public Task<ChartSnapshotDto?> FetchAsync(ChartKey key, CancellationToken cancellationToken) =>
        For(key).FetchAsync(key, cancellationToken);
}
