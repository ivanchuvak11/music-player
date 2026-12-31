using System.Security.Cryptography;
using System.Text.Json;
using Microsoft.Extensions.Options;
using MusicPlayer.Api.DTOs.Charts;

namespace MusicPlayer.Api.Services.Charts;

public sealed class ListenBrainzChartFeed(IHttpClientFactory http, IOptions<ChartsOptions> options,
    TimeProvider clock) : IChartFeed
{
    private const string Endpoint = "https://api.listenbrainz.org/1/stats/sitewide/recordings?range=week&count=50";
    private const int MaxBytes = 1024 * 1024;
    // ChartService serializes calls for the only supported coordinate.
    private DateTimeOffset _resumeAt;

    public bool IsConfigured(ChartKey key) =>
        options.Value.ListenBrainzEnabled && key is { Region: "GLOBAL", Kind: "popular" };

    public string CacheScope(ChartKey key) => "listenbrainz-week-v1";

    public async Task<ChartSnapshotDto?> FetchAsync(ChartKey key, CancellationToken cancellationToken)
    {
        if (!IsConfigured(key) || clock.GetUtcNow() < _resumeAt) return null;
        using var client = http.CreateClient(LicensedChartFeed.HttpClientName);
        client.MaxResponseContentBufferSize = MaxBytes;
        using var request = new HttpRequestMessage(HttpMethod.Get, Endpoint);
        request.Headers.UserAgent.ParseAdd("MusicPlayer/1.0 (https://github.com/ivanchuvak11/music-player)");
        using var response = await client.SendAsync(request, cancellationToken);
        var now = clock.GetUtcNow();
        var headers = response.Headers;
        if (headers.TryGetValues("X-RateLimit-Reset-In", out var values) &&
            int.TryParse(values.FirstOrDefault(), out var seconds) && seconds > 0)
            _resumeAt = now.AddSeconds(seconds);
        var retry = headers.RetryAfter?.Date ?? now + (headers.RetryAfter?.Delta ?? TimeSpan.Zero);
        if (retry > _resumeAt) _resumeAt = retry;
        if (!response.IsSuccessStatusCode) return null;

        var data = await response.Content.ReadFromJsonAsync<Envelope>(cancellationToken);
        if (data?.Payload is not { range: "week", offset: 0, recordings.Length: >= 1 and <= 50 } p ||
            p.count != p.recordings.Length || p.from_ts <= 0 || p.to_ts - p.from_ts != 604800 ||
            p.last_updated < p.to_ts || p.last_updated > now.AddMinutes(5).ToUnixTimeSeconds()) return null;
        var start = DateTimeOffset.FromUnixTimeSeconds(p.from_ts);
        var end = DateTimeOffset.FromUnixTimeSeconds(p.to_ts);
        var updated = DateTimeOffset.FromUnixTimeSeconds(p.last_updated);
        var maxAge = options.Value.MaxSourceAge(key.Kind);
        if (now - end >= maxAge || now - updated >= maxAge) return null;

        var items = new List<ChartItemDto>();
        var seen = new HashSet<Guid>();
        long previous = long.MaxValue;
        for (var i = 0; i < p.recordings.Length; i++)
        {
            var row = p.recordings[i];
            if (row is null || row.listen_count <= 0 || row.listen_count > previous) return null;
            previous = row.listen_count;
            // Optional MBIDs can be absent. Preserve positions, never guess a recording.
            if (!Guid.TryParseExact(row.recording_mbid, "D", out var id) || id == Guid.Empty ||
                !seen.Add(id) || !Valid(row.track_name) || !Valid(row.artist_name)) continue;
            items.Add(new(i + 1, row.track_name!.Trim(), row.artist_name!.Trim(),
                $"https://musicbrainz.org/recording/{id:D}", "ListenBrainz", null));
        }
        if (items.Count == 0) return null;
        var label = FormattableString.Invariant($"ListenBrainz · GLOBAL · {start:yyyy-MM-dd} – {end.AddDays(-1):yyyy-MM-dd} UTC");
        var identity = JsonSerializer.SerializeToUtf8Bytes(new { label, updated, items });
        return new(key.Region, key.Kind, "ready", Convert.ToHexString(SHA256.HashData(identity)).ToLowerInvariant(),
            updated, label, items);
    }

    private static bool Valid(string? s) => !string.IsNullOrWhiteSpace(s) && s.Length <= 500 && !s.Any(char.IsControl);
    private sealed record Envelope(Stats? Payload);
    private sealed record Stats(string? range, int? offset, int count, long from_ts, long to_ts,
        long last_updated, Recording?[]? recordings);
    private sealed record Recording(string? recording_mbid, string? track_name, string? artist_name, long listen_count);
}
