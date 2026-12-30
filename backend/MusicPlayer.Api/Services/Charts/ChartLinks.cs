using System.Text.RegularExpressions;

namespace MusicPlayer.Api.Services.Charts;

// Official metadata content pages, never arbitrary redirectors or media files.
// Clients use the same fixed support set. An operator must also authorize each
// allowed host in the feed configuration.
public static class ChartLinks
{
    public static bool IsOfficialContentPage(Uri url)
    {
        if (url.Scheme != Uri.UriSchemeHttps || !url.IsDefaultPort ||
            !string.IsNullOrEmpty(url.UserInfo) || !string.IsNullOrEmpty(url.Fragment))
            return false;

        var path = url.AbsolutePath;
        if (path.Contains("//", StringComparison.Ordinal) ||
            Regex.IsMatch(path, "%2f|%5c|%00", RegexOptions.IgnoreCase))
            return false;

        var segments = path.Trim('/').Split('/');
        var host = url.IdnHost.ToLowerInvariant();
        var query = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(url.Query);
        bool Query(string name, string pattern) =>
            query.TryGetValue(name, out var values) &&
            values.Count == 1 && Regex.IsMatch(values[0] ?? "", pattern);

        return host switch
        {
            "youtube.com" or "www.youtube.com" or "music.youtube.com" =>
                (segments is ["watch"] && Query("v", "^[A-Za-z0-9_-]{11}$")) ||
                (segments is ["shorts", var videoId] && Regex.IsMatch(videoId, "^[A-Za-z0-9_-]{11}$")),
            "tiktok.com" or "www.tiktok.com" =>
                segments is ["music", var slug] && Regex.IsMatch(slug, "^.+-[0-9]{5,30}$"),
            "open.spotify.com" =>
                segments is ["track", var id] && Regex.IsMatch(id, "^[A-Za-z0-9]{22}$"),
            "music.apple.com" =>
                (segments is [var country, "song", _, var songId] &&
                 Regex.IsMatch(country, "^[a-z]{2}$", RegexOptions.IgnoreCase) &&
                 Regex.IsMatch(songId, "^[0-9]+$")) ||
                (segments is [var albumCountry, "album", _, var albumId] &&
                 Regex.IsMatch(albumCountry, "^[a-z]{2}$", RegexOptions.IgnoreCase) &&
                 Regex.IsMatch(albumId, "^[0-9]+$") && Query("i", "^[0-9]+$")),
            "soundcloud.com" or "www.soundcloud.com" or "audius.co" or "www.audius.co" =>
                segments is [var artist, var track] && ArtistTrackSlug(artist) && ArtistTrackSlug(track),
            "jamendo.com" or "www.jamendo.com" =>
                (segments is ["track", var jamId] || segments is ["track", var jamId2, _]) &&
                Regex.IsMatch(segments[1], "^[0-9]+$"),
            "last.fm" or "www.last.fm" =>
                segments is ["music", var lastArtist, "_", var lastTrack] &&
                !string.IsNullOrWhiteSpace(lastArtist) && !string.IsNullOrWhiteSpace(lastTrack),
            "musicbrainz.org" =>
                segments is ["recording", var recording] && Guid.TryParseExact(recording, "D", out _),
            "listenbrainz.org" =>
                segments is ["track", var listenTrack] && Guid.TryParseExact(listenTrack, "D", out _),
            _ => false
        };
    }

    public static string? CanonicalContentPage(Uri url)
    {
        if (!IsOfficialContentPage(url)) return null;

        // Include only parameters needed to identify the official content page.
        // Tracking/UTM/feature parameters are not part of the chart identity.
        var host = url.IdnHost.ToLowerInvariant();
        var query = Microsoft.AspNetCore.WebUtilities.QueryHelpers.ParseQuery(url.Query);
        var path = url.AbsolutePath.TrimEnd('/');
        var clean = new UriBuilder(url) { Path = path, Query = "", Fragment = "", Port = -1 };
        if (host is "youtube.com" or "www.youtube.com" or "music.youtube.com" && path == "/watch")
            clean.Query = "v=" + Uri.EscapeDataString(query["v"][0]!);
        if (host == "music.apple.com" && path.Split('/').ElementAtOrDefault(2) == "album")
            clean.Query = "i=" + Uri.EscapeDataString(query["i"][0]!);
        return clean.Uri.AbsoluteUri;
    }

    private static bool ArtistTrackSlug(string text) =>
        Regex.IsMatch(text, "^[A-Za-z0-9][A-Za-z0-9._-]*$") &&
        text is not ("sets" or "discover" or "stream" or "oauth" or "redirect");
}
