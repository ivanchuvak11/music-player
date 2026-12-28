using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using MusicPlayer.Api.DTOs.SoundCloud;
using MusicPlayer.Api.Infrastructure;

namespace MusicPlayer.Api.Services;

public class SoundCloudService
{
    private readonly HttpClient _httpClient;
    private readonly IHttpClientFactory _httpClientFactory;
    private readonly SoundCloudTokenProvider _tokenProvider;
    private readonly CacheService _cache;
    private readonly ILogger<SoundCloudService> _logger;

    private readonly record struct StreamResolveResult(string? Url, HttpStatusCode? ErrorStatus);

    public SoundCloudService(
        HttpClient httpClient,
        IHttpClientFactory httpClientFactory,
        SoundCloudTokenProvider tokenProvider,
        CacheService cache,
        ILogger<SoundCloudService> logger)
    {
        _httpClient = httpClient;
        _httpClientFactory = httpClientFactory;
        _tokenProvider = tokenProvider;
        _cache = cache;
        _logger = logger;
    }

    public async Task<List<SoundCloudTrackDto>> SearchAsync(
        string query,
        int limit = 20,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        if (string.IsNullOrWhiteSpace(query))
            return new List<SoundCloudTrackDto>();

        query = query.Trim();
        limit = Math.Clamp(limit, 1, 50);

        var cacheKey = $"soundcloud:search:{query.ToLowerInvariant()}:{limit}";

        return await _cache.GetOrCreateAsync(
            cacheKey,
            TimeSpan.FromMinutes(5),
            () => FetchSearchAsync(query, limit, cancellationToken),
            cancellationToken);
    }

    public async Task<SoundCloudTrackDto?> GetTrackAsync(
        string trackId,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        if (string.IsNullOrWhiteSpace(trackId))
            return null;

        trackId = trackId.Trim();
        var cacheKey = $"soundcloud:track:{trackId.ToLowerInvariant()}";

        return await _cache.GetOrCreateAsync<SoundCloudTrackDto?>(
            cacheKey,
            TimeSpan.FromMinutes(30),
            () => FetchTrackAsync(trackId, cancellationToken),
            cancellationToken);
    }

    public async Task<HttpResponseMessage> GetStreamAsync(
        string trackId,
        string? rangeHeader,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        if (string.IsNullOrWhiteSpace(trackId))
            throw new ArgumentException("Track ID is required.", nameof(trackId));

        trackId = trackId.Trim();
        var cacheKey = $"soundcloud:stream:{trackId}";
        HttpStatusCode? resolveErrorStatus = null;

        // Retrieve or resolve direct audio stream URL with 30m cache (CDN signatures expire in ~2h).
        // Errors are intentionally never cached.
        var streamUrl = await _cache.GetOrCreateAsync<string?>(
            cacheKey,
            TimeSpan.FromMinutes(30),
            async () =>
            {
                var result = await ResolveStreamUrlAsync(trackId, cancellationToken);
                resolveErrorStatus = result.ErrorStatus;
                return result.Url;
            },
            cancellationToken);

        if (string.IsNullOrWhiteSpace(streamUrl))
        {
            var statusCode = resolveErrorStatus is HttpStatusCode.TooManyRequests
                or HttpStatusCode.ServiceUnavailable
                or >= HttpStatusCode.InternalServerError
                ? resolveErrorStatus.Value
                : HttpStatusCode.NotFound;

            return new HttpResponseMessage(statusCode)
            {
                Content = JsonContent.Create(new
                {
                    message = statusCode == HttpStatusCode.NotFound
                        ? "SoundCloud stream URL is not available."
                        : "SoundCloud stream is temporarily unavailable."
                })
            };
        }

        if (!UrlSafetyValidator.IsSafeExternalHttpUrl(streamUrl, out _))
        {
            return new HttpResponseMessage(HttpStatusCode.BadGateway)
            {
                Content = JsonContent.Create(new
                {
                    message = "SoundCloud stream URL is invalid."
                })
            };
        }

        var streamClient = _httpClientFactory.CreateClient("SoundCloudAuth");
        using var streamRequest = new HttpRequestMessage(HttpMethod.Get, streamUrl);
        streamRequest.ApplyRangeHeader(rangeHeader);

        var response = await streamClient.SendAsync(
            streamRequest,
            HttpCompletionOption.ResponseHeadersRead,
            cancellationToken);

        // If direct stream URL expired or forbidden, invalidate stream cache, resolve fresh URL, cache it, and retry once
        if (response.StatusCode == HttpStatusCode.Forbidden || response.StatusCode == HttpStatusCode.Gone)
        {
            response.Dispose();
            await _cache.RemoveAsync(cacheKey, cancellationToken);

            var freshResult = await ResolveStreamUrlAsync(trackId, cancellationToken);
            if (string.IsNullOrWhiteSpace(freshResult.Url))
            {
                var statusCode = freshResult.ErrorStatus is HttpStatusCode.TooManyRequests
                    or HttpStatusCode.ServiceUnavailable
                    or >= HttpStatusCode.InternalServerError
                    ? freshResult.ErrorStatus.Value
                    : HttpStatusCode.NotFound;

                return new HttpResponseMessage(statusCode)
                {
                    Content = JsonContent.Create(new
                    {
                        message = statusCode == HttpStatusCode.NotFound
                            ? "SoundCloud stream URL is no longer valid."
                            : "SoundCloud stream is temporarily unavailable."
                    })
                };
            }

            if (!UrlSafetyValidator.IsSafeExternalHttpUrl(freshResult.Url, out _))
            {
                return new HttpResponseMessage(HttpStatusCode.BadGateway)
                {
                    Content = JsonContent.Create(new
                    {
                        message = "SoundCloud stream URL is invalid."
                    })
                };
            }

            await _cache.SetAsync(
                cacheKey,
                freshResult.Url,
                TimeSpan.FromMinutes(30),
                cancellationToken);

            using var retryRequest = new HttpRequestMessage(HttpMethod.Get, freshResult.Url);
            retryRequest.ApplyRangeHeader(rangeHeader);

            return await streamClient.SendAsync(
                retryRequest,
                HttpCompletionOption.ResponseHeadersRead,
                cancellationToken);
        }

        return response;
    }

    private async Task<List<SoundCloudTrackDto>> FetchSearchAsync(
        string query,
        int limit,
        CancellationToken cancellationToken)
    {
        var clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
        var url = $"search/tracks?q={Uri.EscapeDataString(query)}&client_id={clientId}&limit={limit}";

        using var initialResponse = await _httpClient.GetAsync(url, cancellationToken);
        var response = initialResponse;
        HttpResponseMessage? retryResponse = null;

        try
        {
            // If unauthorized, refresh client ID once and retry
            if (response.StatusCode == HttpStatusCode.Unauthorized)
            {
                _tokenProvider.InvalidateClientId();
                clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
                url = $"search/tracks?q={Uri.EscapeDataString(query)}&client_id={clientId}&limit={limit}";
                retryResponse = await _httpClient.GetAsync(url, cancellationToken);
                response = retryResponse;
            }

            response.EnsureSuccessStatusCode();

            await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
            using var document = await JsonDocument.ParseAsync(stream, cancellationToken: cancellationToken);

            var result = new List<SoundCloudTrackDto>();
            var root = document.RootElement;

            var tracks = root.ValueKind == JsonValueKind.Array
                ? root.EnumerateArray()
                : root.TryGetProperty("collection", out var collection) && collection.ValueKind == JsonValueKind.Array
                    ? collection.EnumerateArray()
                    : Enumerable.Empty<JsonElement>();

            foreach (var track in tracks)
            {
                if (result.Count >= limit)
                    break;

                var parsed = ParseTrack(track);
                if (parsed is not null)
                {
                    result.Add(parsed);
                }
            }

            return result;
        }
        finally
        {
            retryResponse?.Dispose();
        }
    }

    private async Task<SoundCloudTrackDto?> FetchTrackAsync(
        string trackId,
        CancellationToken cancellationToken)
    {
        var clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
        var url = $"tracks/{Uri.EscapeDataString(trackId)}?client_id={clientId}";

        using var initialResponse = await _httpClient.GetAsync(url, cancellationToken);
        var response = initialResponse;
        HttpResponseMessage? retryResponse = null;

        try
        {
            if (response.StatusCode == HttpStatusCode.Unauthorized)
            {
                _tokenProvider.InvalidateClientId();
                clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
                url = $"tracks/{Uri.EscapeDataString(trackId)}?client_id={clientId}";
                retryResponse = await _httpClient.GetAsync(url, cancellationToken);
                response = retryResponse;
            }

            if (response.StatusCode == HttpStatusCode.NotFound)
                return null;

            response.EnsureSuccessStatusCode();

            await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
            using var document = await JsonDocument.ParseAsync(stream, cancellationToken: cancellationToken);

            return ParseTrack(document.RootElement);
        }
        finally
        {
            retryResponse?.Dispose();
        }
    }

    private async Task<StreamResolveResult> ResolveStreamUrlAsync(
        string trackId,
        CancellationToken cancellationToken)
    {
        var clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
        var url = $"tracks/{Uri.EscapeDataString(trackId)}?client_id={clientId}";

        using var initialResponse = await _httpClient.GetAsync(url, cancellationToken);
        var response = initialResponse;
        HttpResponseMessage? retryResponse = null;

        List<string> progressiveUrls;
        List<string> unencryptedHlsUrls;

        try
        {
            if (response.StatusCode == HttpStatusCode.Unauthorized)
            {
                _tokenProvider.InvalidateClientId();
                clientId = await _tokenProvider.GetClientIdAsync(cancellationToken);
                url = $"tracks/{Uri.EscapeDataString(trackId)}?client_id={clientId}";
                retryResponse = await _httpClient.GetAsync(url, cancellationToken);
                response = retryResponse;
            }

            if (!response.IsSuccessStatusCode)
            {
                _logger.LogWarning(
                    "SoundCloud track metadata request for {TrackId} returned HTTP {StatusCode}.",
                    trackId,
                    (int)response.StatusCode);
                return new StreamResolveResult(null, response.StatusCode);
            }

            await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
            using var document = await JsonDocument.ParseAsync(stream, cancellationToken: cancellationToken);

            if (!document.RootElement.TryGetProperty("media", out var media) ||
                !media.TryGetProperty("transcodings", out var transcodings) ||
                transcodings.ValueKind != JsonValueKind.Array)
            {
                return new StreamResolveResult(null, HttpStatusCode.NotFound);
            }

            progressiveUrls = new List<string>();
            unencryptedHlsUrls = new List<string>();

            foreach (var transcoding in transcodings.EnumerateArray())
            {
                if (!transcoding.TryGetProperty("url", out var transUrlProp))
                    continue;

                var transUrl = transUrlProp.GetString();
                if (string.IsNullOrWhiteSpace(transUrl))
                    continue;

                var isSnipped = transcoding.TryGetProperty("snipped", out var snippedProp) &&
                                snippedProp.ValueKind == JsonValueKind.True;
                if (isSnipped || transUrl.Contains("/preview/", StringComparison.OrdinalIgnoreCase))
                    continue;

                var protocol = string.Empty;
                var mimeType = string.Empty;

                if (transcoding.TryGetProperty("format", out var format))
                {
                    if (format.TryGetProperty("protocol", out var protocolProp))
                        protocol = protocolProp.GetString() ?? string.Empty;
                    if (format.TryGetProperty("mime_type", out var mimeProp))
                        mimeType = mimeProp.GetString() ?? string.Empty;
                }

                var isEncrypted =
                    protocol.Contains("encrypted", StringComparison.OrdinalIgnoreCase) ||
                    protocol.Contains("drm", StringComparison.OrdinalIgnoreCase) ||
                    protocol.Contains("sample-aes", StringComparison.OrdinalIgnoreCase) ||
                    mimeType.Contains("encrypted", StringComparison.OrdinalIgnoreCase) ||
                    mimeType.Contains("drm", StringComparison.OrdinalIgnoreCase) ||
                    mimeType.Contains("sample-aes", StringComparison.OrdinalIgnoreCase) ||
                    transUrl.Contains("encrypted", StringComparison.OrdinalIgnoreCase) ||
                    transUrl.Contains("drm", StringComparison.OrdinalIgnoreCase) ||
                    transUrl.Contains("sample-aes", StringComparison.OrdinalIgnoreCase);

                if (isEncrypted)
                    continue;

                if (string.Equals(protocol, "progressive", StringComparison.OrdinalIgnoreCase))
                {
                    progressiveUrls.Add(transUrl);
                }
                else if (protocol.Contains("hls", StringComparison.OrdinalIgnoreCase))
                {
                    unencryptedHlsUrls.Add(transUrl);
                }
            }
        }
        finally
        {
            retryResponse?.Dispose();
        }

        if (progressiveUrls.Count == 0 && unencryptedHlsUrls.Count == 0)
        {
            return new StreamResolveResult(null, HttpStatusCode.NotFound);
        }

        var authClient = _httpClientFactory.CreateClient("SoundCloudAuth");
        HttpStatusCode? lastTransientStatus = null;

        foreach (var candidateUrl in progressiveUrls.Concat(unencryptedHlsUrls))
        {
            var separator = candidateUrl.Contains('?', StringComparison.Ordinal) ? "&" : "?";
            var resolveUrl = $"{candidateUrl}{separator}client_id={clientId}";

            using var resolveResponse = await authClient.GetAsync(resolveUrl, cancellationToken);
            if (!resolveResponse.IsSuccessStatusCode)
            {
                if (IsTransientError(resolveResponse.StatusCode))
                {
                    lastTransientStatus = resolveResponse.StatusCode;
                }
                continue;
            }

            await using var resolveStream = await resolveResponse.Content.ReadAsStreamAsync(cancellationToken);
            using var resolveDoc = await JsonDocument.ParseAsync(resolveStream, cancellationToken: cancellationToken);

            var finalUrl = resolveDoc.RootElement.TryGetProperty("url", out var finalUrlProp)
                ? finalUrlProp.GetString()
                : null;

            if (!string.IsNullOrWhiteSpace(finalUrl))
            {
                return new StreamResolveResult(finalUrl, null);
            }
        }

        return new StreamResolveResult(null, lastTransientStatus ?? HttpStatusCode.NotFound);
    }

    private static bool IsTransientError(HttpStatusCode statusCode)
    {
        return statusCode is HttpStatusCode.TooManyRequests
            or HttpStatusCode.ServiceUnavailable
            or >= HttpStatusCode.InternalServerError;
    }

    private static SoundCloudTrackDto? ParseTrack(JsonElement track)
    {
        var id = GetString(track, "id");
        var title = GetString(track, "title");

        if (string.IsNullOrWhiteSpace(id) || string.IsNullOrWhiteSpace(title))
            return null;

        if (track.TryGetProperty("streamable", out var streamableProp) &&
            streamableProp.ValueKind == JsonValueKind.False)
        {
            return null;
        }

        var policy = GetNullableString(track, "policy");
        if (string.Equals(policy, "BLOCK", StringComparison.OrdinalIgnoreCase))
        {
            return null;
        }

        var artist = string.Empty;
        var avatarUrl = (string?)null;

        if (track.TryGetProperty("user", out var user))
        {
            artist =
                GetNullableString(user, "username") ??
                GetNullableString(user, "full_name") ??
                string.Empty;

            avatarUrl = GetNullableString(user, "avatar_url");
        }

        var artwork = GetNullableString(track, "artwork_url") ?? avatarUrl;

        // Upgrade SoundCloud artwork thumbnail to higher resolution if possible (replace -large with -t500x500)
        if (!string.IsNullOrWhiteSpace(artwork) && artwork.Contains("-large."))
        {
            artwork = artwork.Replace("-large.", "-t500x500.");
        }

        var durationMs = string.Equals(policy, "SNIP", StringComparison.OrdinalIgnoreCase)
            ? GetLong(track, "full_duration") ?? GetLong(track, "duration")
            : GetLong(track, "duration") ?? GetLong(track, "full_duration");

        return new SoundCloudTrackDto
        {
            ExternalId = id,
            Title = title,
            Artist = artist,
            ArtworkUrl = artwork,
            DurationMs = durationMs,
            Genre = GetNullableString(track, "genre"),
            SoundCloudUrl = GetNullableString(track, "permalink_url"),
            StreamUrl = $"/api/soundcloud/tracks/{id}/stream"
        };
    }

    private static string GetString(
        JsonElement element,
        string propertyName)
    {
        if (!element.TryGetProperty(propertyName, out var property))
            return string.Empty;

        return property.ValueKind switch
        {
            JsonValueKind.Number => property.GetRawText(),
            JsonValueKind.String => property.GetString() ?? string.Empty,
            _ => string.Empty
        };
    }

    private static string? GetNullableString(
        JsonElement element,
        string propertyName)
    {
        return element.TryGetProperty(propertyName, out var property) &&
               property.ValueKind == JsonValueKind.String
            ? property.GetString()
            : null;
    }

    private static long? GetLong(
        JsonElement element,
        string propertyName)
    {
        return element.TryGetProperty(propertyName, out var property) &&
               property.TryGetInt64(out var value)
            ? value
            : null;
    }
}
