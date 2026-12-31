using System.Collections.Concurrent;
using System.Net;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Caching.Distributed;
using Microsoft.Extensions.Caching.Memory;
using Microsoft.Extensions.Logging.Abstractions;
using Microsoft.Extensions.Options;
using MusicPlayer.Api.Controllers;
using MusicPlayer.Api.DTOs.Charts;
using MusicPlayer.Api.Services.Charts;

namespace MusicPlayer.Api.Tests;

public sealed class ChartServiceTests
{
    private static readonly ChartKey UaPopular = new("UA", "popular");
    private static readonly ChartKey PlPopular = new("PL", "popular");
    private static readonly ChartKey GlobalPopular = new("GLOBAL", "popular");
    private static readonly ChartKey UaViral = new("UA", "viral");

    [Theory]
    [InlineData("UA", "popular", "UA", "popular")]
    [InlineData("  pl ", "ViRaL", "PL", "viral")]
    [InlineData("Global", "popular", "GLOBAL", "popular")]
    public void Valid_coordinates_normalize(string region, string kind, string expectedRegion, string expectedKind)
    {
        Assert.True(ChartKey.TryParse(region, kind, out var key));
        Assert.Equal(new ChartKey(expectedRegion, expectedKind), key);
    }

    [Theory]
    [InlineData("ZZ", "popular")]
    [InlineData("USA", "viral")]
    [InlineData("UA&url=https://example.test", "popular")]
    [InlineData("UA", "anything")]
    [InlineData("UA", "")]
    [InlineData("", "popular")]
    [InlineData(null, "popular")]
    public void Invalid_coordinates_rejected(string? region, string kind)
    {
        Assert.False(ChartKey.TryParse(region, kind, out _));
    }

    [Fact]
    public async Task Disabled_sources_are_unavailable_with_zero_network_calls()
    {
        var options = Defaults();
        options.Popular.Enabled = false;
        options.Viral.Enabled = false;
        var ctx = new Harness(options);
        var response = await ctx.Service.GetAsync(UaPopular);
        var viral = await ctx.Service.GetAsync(UaViral);
        Assert.Equal(ChartKey.Unavailable(UaPopular), response);
        Assert.Equal(ChartKey.Unavailable(UaViral), viral);
        Assert.Empty(ctx.Handler.Requests);
    }

    [Fact]
    public async Task Contract_is_identical_and_canonical_across_devices()
    {
        var ctx = new Harness();
        var controller = new ChartsController(ctx.Service);
        var pc = Assert.IsType<OkObjectResult>(await controller.Get("UA", "popular"));
        var android = Assert.IsType<OkObjectResult>(await controller.Get(" ua ", "POPULAR"));
        var response = Assert.IsType<ChartSnapshotDto>(pc.Value);
        var same = Assert.IsType<ChartSnapshotDto>(android.Value);
        var options = new JsonSerializerOptions(JsonSerializerDefaults.Web);
        Assert.Equal(JsonSerializer.Serialize(response, options), JsonSerializer.Serialize(same, options));
        Assert.Equal("ready", response.Status);
        Assert.Equal("UA", response.Region);
        Assert.Equal("Synthetic chart provider", response.Source);
        Assert.NotNull(response.SnapshotId);
        Assert.Equal(64, response.SnapshotId!.Length);
        Assert.Equal(new[] { 1, 2 }, response.Items.Select(i => i.Rank));
        Assert.Equal("Synthetic artist 1", response.Items[0].Artist);
        Assert.Single(ctx.Handler.Requests);

        using var json = JsonDocument.Parse(JsonSerializer.Serialize(response, options));
        foreach (var property in new[] { "region", "kind", "status", "snapshotId", "updatedAt", "source", "items" })
            Assert.True(json.RootElement.TryGetProperty(property, out _));

        Assert.IsType<BadRequestObjectResult>(await controller.Get("garbage", "viral"));
        Assert.Single(ctx.Handler.Requests);
    }

    [Fact]
    public async Task Charts_and_provider_labels_are_isolated_by_region_and_kind()
    {
        var ctx = new Harness();
        var ua = await ctx.Service.GetAsync(UaPopular);
        var pl = await ctx.Service.GetAsync(PlPopular);
        var global = await ctx.Service.GetAsync(GlobalPopular);
        var viral = await ctx.Service.GetAsync(UaViral);

        Assert.Equal(4, ctx.Handler.Requests.Count);
        Assert.Equal(new[] { "/charts/UA/popular", "/charts/PL/popular", "/charts/GLOBAL/popular", "/charts/UA/viral" },
            ctx.Handler.Requests.Select(r => r.Path));
        Assert.Equal(4, new[] { ua.SnapshotId, pl.SnapshotId, global.SnapshotId, viral.SnapshotId }.Distinct().Count());
        Assert.Equal("Synthetic viral chart provider", viral.Source);
        Assert.Equal("popular", ua.Kind);
        Assert.Equal("GLOBAL", global.Region);
    }

    [Fact]
    public async Task Refresh_uses_one_snapshot_until_due_and_stays_stable_when_unchanged()
    {
        var ctx = new Harness();
        var first = await ctx.Service.GetAsync(UaPopular);
        ctx.Clock.Advance(TimeSpan.FromMinutes(119));
        Assert.Equal(first.SnapshotId, (await ctx.Service.GetAsync(UaPopular)).SnapshotId);
        Assert.Single(ctx.Handler.Requests);
        ctx.Clock.Advance(TimeSpan.FromMinutes(1));
        var after = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal(first.SnapshotId, after.SnapshotId);
        Assert.Equal(first.UpdatedAt, after.UpdatedAt);
        Assert.Equal(2, ctx.Handler.Requests.Count);

        ctx.Clock.Advance(TimeSpan.FromMinutes(120));
        ctx.UpdatedAt = ctx.Clock.GetUtcNow();
        ctx.Label = "New fixture song";
        var changed = await ctx.Service.GetAsync(UaPopular);
        Assert.NotEqual(first.SnapshotId, changed.SnapshotId);
        Assert.Equal("New fixture song 1", changed.Items[0].Title);
        Assert.Equal(ctx.UpdatedAt, changed.UpdatedAt);
    }

    [Fact]
    public async Task Outages_keep_last_good_bounded_and_never_fabricate_region_fallback()
    {
        var ctx = new Harness();
        var first = await ctx.Service.GetAsync(UaPopular);
        ctx.Clock.Advance(TimeSpan.FromHours(2));
        ctx.Handler.Status = HttpStatusCode.ServiceUnavailable;
        var stale = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("stale", stale.Status);
        Assert.Equal(first.SnapshotId, stale.SnapshotId);
        Assert.Equal(first.UpdatedAt, stale.UpdatedAt);
        Assert.Equal(2, ctx.Handler.Requests.Count);

        ctx.Clock.Advance(TimeSpan.FromMinutes(14));
        Assert.Equal("stale", (await ctx.Service.GetAsync(UaPopular)).Status);
        Assert.Equal(2, ctx.Handler.Requests.Count);

        var unavailable = await ctx.Service.GetAsync(PlPopular);
        Assert.Equal("unavailable", unavailable.Status);
        Assert.Null(unavailable.SnapshotId);
        Assert.Empty(unavailable.Items);

        ctx.Clock.Advance(TimeSpan.FromHours(336));
        var expired = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("unavailable", expired.Status);
        Assert.Null(expired.UpdatedAt);
        Assert.Empty(expired.Items);

        ctx.Handler.Status = HttpStatusCode.OK;
        ctx.UpdatedAt = ctx.Clock.GetUtcNow();
        ctx.Clock.Advance(TimeSpan.FromMinutes(15));
        Assert.Equal("ready", (await ctx.Service.GetAsync(UaPopular)).Status);
    }

    [Fact]
    public async Task Viral_source_age_is_bounded_separately_and_retries_cannot_extend_it()
    {
        var ctx = new Harness();
        ctx.UpdatedAt = ctx.Clock.GetUtcNow().AddHours(-70);
        var original = await ctx.Service.GetAsync(UaViral);
        Assert.Equal("ready", original.Status);
        var regular = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("ready", regular.Status);

        ctx.Clock.Advance(TimeSpan.FromHours(1));
        Assert.Equal(original.SnapshotId, (await ctx.Service.GetAsync(UaViral)).SnapshotId);
        ctx.Handler.Status = HttpStatusCode.ServiceUnavailable;
        ctx.Clock.Advance(TimeSpan.FromHours(1));
        var expired = await ctx.Service.GetAsync(UaViral);
        Assert.Equal("unavailable", expired.Status);
        Assert.Empty(expired.Items);
        Assert.Null(expired.UpdatedAt);
        var stalePopular = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("stale", stalePopular.Status);
        Assert.Equal(regular.SnapshotId, stalePopular.SnapshotId);
    }

    [Fact]
    public async Task Already_expired_viral_feed_is_never_accepted()
    {
        var ctx = new Harness();
        ctx.UpdatedAt = ctx.Clock.GetUtcNow().AddHours(-73);
        Assert.Equal("unavailable", (await ctx.Service.GetAsync(UaViral)).Status);
        Assert.Equal("ready", (await ctx.Service.GetAsync(UaPopular)).Status);
    }
    [Fact]
    public async Task Empty_or_invalid_refresh_never_replaces_last_valid_snapshot()
    {
        var ctx = new Harness();
        var first = await ctx.Service.GetAsync(UaPopular);
        ctx.Clock.Advance(TimeSpan.FromHours(2));
        ctx.Handler.PayloadOverride = "{}";
        var stale = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("stale", stale.Status);
        Assert.Equal(first.SnapshotId, stale.SnapshotId);
        Assert.Equal(first.Items[0], stale.Items[0]);
    }

    [Fact]
    public async Task Older_published_snapshot_does_not_overwrite_newer_snapshot()
    {
        var ctx = new Harness();
        var first = await ctx.Service.GetAsync(UaPopular);
        ctx.Clock.Advance(TimeSpan.FromHours(2));
        ctx.UpdatedAt = ctx.UpdatedAt.AddDays(-1);
        ctx.Label = "Different but older";
        var retained = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("stale", retained.Status);
        Assert.Equal(first.SnapshotId, retained.SnapshotId);
        Assert.Equal(first.UpdatedAt, retained.UpdatedAt);
    }

    [Theory]
    [InlineData("region")]
    [InlineData("kind")]
    [InlineData("source")]
    [InlineData("empty")]
    [InlineData("ranks")]
    [InlineData("rank-zero")]
    [InlineData("rank-high")]
    [InlineData("wrong-item-source")]
    [InlineData("unsafe-url")]
    [InlineData("wrong-host")]
    [InlineData("bad-path")]
    [InlineData("duplicate-url")]
    [InlineData("duplicate-tracking-url")]
    [InlineData("future")]
    [InlineData("expired")]
    [InlineData("missing-artist")]
    public async Task Invalid_upstream_metadata_rejected(string variant)
    {
        var ctx = new Harness();
        var timestamp = variant == "future" ? ctx.UpdatedAt.AddHours(1) :
            variant == "expired" ? ctx.UpdatedAt.AddDays(-15) : ctx.UpdatedAt;
        var source = variant == "source" ? "wrong" : "Synthetic chart provider";
        var rows = variant == "empty" ? new List<ChartItemDto>() : Harness.Rows(2).ToList();
        if (variant == "ranks") rows[1] = rows[1] with { Rank = 1 };
        if (variant == "rank-zero") rows[1] = rows[1] with { Rank = 0 };
        if (variant == "rank-high") rows[1] = rows[1] with { Rank = 10001 };
        if (variant == "wrong-item-source") rows[1] = rows[1] with { Source = "Wrong source" };
        if (variant == "unsafe-url") rows[1] = rows[1] with { Url = "http://www.youtube.com/watch?v=aaaaaaaaaaa" };
        if (variant == "wrong-host") rows[1] = rows[1] with { Url = "https://youtube.com.evil.test/watch?v=aaaaaaaaaaa" };
        if (variant == "bad-path") rows[1] = rows[1] with { Url = "https://www.youtube.com/redirect?q=https://evil.test" };
        if (variant == "duplicate-url") rows[1] = rows[1] with { Url = rows[0].Url };
        if (variant == "duplicate-tracking-url") rows[1] = rows[1] with { Url = rows[0].Url + "&utm_source=fixture" };
        if (variant == "missing-artist") rows[1] = rows[1] with { Artist = "" };

        ctx.Handler.PayloadOverride = JsonSerializer.Serialize(new
        {
            region = variant == "region" ? "PL" : "UA",
            kind = variant == "kind" ? "viral" : "popular",
            source,
            updatedAt = timestamp,
            items = rows
        }, new JsonSerializerOptions(JsonSerializerDefaults.Web));

        var result = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("unavailable", result.Status);
        Assert.Empty(result.Items);
        Assert.Null(result.Source);
    }

    [Fact]
    public async Task Licensed_source_rank_gaps_are_retained_not_renumbered()
    {
        var ctx = new Harness();
        var rows = Harness.Rows(2).ToArray();
        rows[1] = rows[1] with { Rank = 3 };
        ctx.Handler.PayloadOverride = JsonSerializer.Serialize(new
        {
            region = "UA", kind = "popular", source = "Synthetic chart provider",
            updatedAt = ctx.UpdatedAt, items = rows
        }, new JsonSerializerOptions(JsonSerializerDefaults.Web));
        var response = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("ready", response.Status);
        Assert.Equal(new[] {1, 3}, response.Items.Select(x => x.Rank));
    }

    [Fact]
    public async Task LastFm_unsafe_url_is_omitted_without_renumbering_other_rows()
    {
        var options = Defaults();
        options.Popular.Enabled = false;
        options.LastFm.Enabled = true;
        options.LastFm.ApiKey = "synthetic-key";
        var ctx = new Harness(options);
        ctx.Handler.PayloadOverride = """
        {"tracks":{"track":[{"name":"Fixture 1","artist":{"name":"Fixture"},"url":"https://www.last.fm/music/Fixture/_/Fixture+1"},
        {"name":"Fixture 2","artist":{"name":"Fixture/A"},"url":"https://www.last.fm/music/Fixture%2FA/_/Fixture+2"},
        {"name":"Fixture 3","artist":{"name":"Fixture"},"url":"https://www.last.fm/music/Fixture/_/Fixture+3"}]}}
        """;
        var feed = new LastFmChartFeed(ctx.Factory, Microsoft.Extensions.Options.Options.Create(options), ctx.Clock);
        var response = await feed.FetchAsync(GlobalPopular, CancellationToken.None);
        Assert.NotNull(response);
        Assert.Equal(new[] {1, 3}, response!.Items.Select(x => x.Rank));
    }
    [Fact]
    public async Task Source_order_exact_max_fifty_and_invalid_artwork_removed()
    {
        var ctx = new Harness();
        var rows = Harness.Rows(60).Reverse().ToArray();
        rows[^1] = rows[^1] with { ArtworkUrl = "https://evil.test/not-approved.png" };
        ctx.Handler.PayloadOverride = JsonSerializer.Serialize(new
        {
            region = "UA",
            kind = "popular",
            source = "Synthetic chart provider",
            updatedAt = ctx.UpdatedAt,
            items = rows
        }, new JsonSerializerOptions(JsonSerializerDefaults.Web));

        var result = await ctx.Service.GetAsync(UaPopular);
        Assert.Equal("ready", result.Status);
        Assert.Equal(Enumerable.Range(1, 50), result.Items.Select(i => i.Rank));
        Assert.Null(result.Items[0].ArtworkUrl);
        Assert.EndsWith("00000000002", result.Items[1].Url);
    }

    [Fact]
    public async Task Concurrent_consumers_single_flight_and_cancelled_consumer_does_not_poison_shared_result()
    {
        var ctx = new Harness();
        ctx.Handler.Delay = TimeSpan.FromMilliseconds(80);
        using var cts = new CancellationTokenSource();
        var first = ctx.Service.GetAsync(UaPopular, cts.Token);
        await ctx.Handler.Started.Task.WaitAsync(TimeSpan.FromSeconds(2));
        var tasks = Enumerable.Range(0, 40).Select(_ => ctx.Service.GetAsync(UaPopular)).ToArray();
        cts.Cancel();
        await Assert.ThrowsAsync<OperationCanceledException>(() => first);
        var results = await Task.WhenAll(tasks);
        Assert.All(results, x => Assert.Equal("ready", x.Status));
        Assert.Single(results.Select(x => x.SnapshotId).Distinct());
        Assert.Single(ctx.Handler.Requests);
    }

    [Fact]
    public async Task Cache_shared_by_sequential_server_instances()
    {
        var ctx = new Harness();
        var first = await ctx.Service.GetAsync(UaPopular);
        var secondInstance = new ChartService(ctx.Feed, ctx.Cache, Options.Create(ctx.Options), ctx.Clock,
            NullLogger<ChartService>.Instance);
        var second = await secondInstance.GetAsync(UaPopular);
        Assert.Equal(first.SnapshotId, second.SnapshotId);
        Assert.Single(ctx.Handler.Requests);
    }

    [Fact]
    public async Task Background_refresh_only_recently_active_coordinates()
    {
        var options = Defaults();
        options.ActiveMinutes = 180;
        var ctx = new Harness(options);
        await ctx.Service.GetAsync(UaPopular);
        ctx.Clock.Advance(TimeSpan.FromMinutes(120));
        await ctx.Service.RefreshActiveAsync();
        Assert.Equal(2, ctx.Handler.Requests.Count);
        ctx.Clock.Advance(TimeSpan.FromMinutes(120));
        await ctx.Service.RefreshActiveAsync();
        Assert.Equal(2, ctx.Handler.Requests.Count);
    }

    [Fact]
    public async Task Oversize_or_malformed_feed_fails_closed()
    {
        var ctx = new Harness();
        ctx.Handler.PayloadOverride = new string('A', 1024 * 1024 + 1);
        Assert.Equal("unavailable", (await ctx.Service.GetAsync(UaPopular)).Status);
        ctx.Handler.PayloadOverride = "{";
        Assert.Equal("unavailable", (await ctx.Service.GetAsync(UaViral)).Status);
        Assert.Equal(2, ctx.Handler.Requests.Count);
    }

    [Theory]
    [InlineData("http://chart.example.test/{region}/{kind}")]
    [InlineData("https://{region}.example.test/{kind}")]
    [InlineData("https://user:pass@chart.example.test/{region}/{kind}")]
    [InlineData("https://localhost/{region}/{kind}")]
    [InlineData("https://chart.example.test:444/{region}/{kind}")]
    [InlineData("https://chart.example.test/{kind}")]
    public async Task Unsafe_or_incomplete_configuration_never_requests_network(string template)
    {
        var options = Defaults();
        options.Popular.EndpointTemplate = template;
        var ctx = new Harness(options);
        Assert.Equal("unavailable", (await ctx.Service.GetAsync(PlPopular)).Status);
        Assert.Equal("unavailable", (await ctx.Service.GetAsync(UaPopular)).Status);
        Assert.Empty(ctx.Handler.Requests);
    }

    [Theory]
    [InlineData("https://www.youtube.com/watch?v=abcdefghijk", true)]
    [InlineData("https://music.youtube.com/watch?v=abcdefghijk", true)]
    [InlineData("https://www.youtube.com/shorts/abcdefghijk", true)]
    [InlineData("https://www.youtube.com/watch?v=abcdefghijk&v=abcdefghijl", false)]
    [InlineData("https://www.youtube.com/redirect?q=https://evil.test", false)]
    [InlineData("https://www.youtube.com.evil.test/watch?v=abcdefghijk", false)]
    [InlineData("https://www.tiktok.com/music/synthetic-1234567890", true)]
    [InlineData("https://www.tiktok.com/@artist/video/12345", false)]
    [InlineData("https://open.spotify.com/track/1234567890123456789012", true)]
    [InlineData("https://music.apple.com/ua/song/synthetic/12345", true)]
    [InlineData("https://music.apple.com/ua/album/synthetic/12345?i=67890", true)]
    [InlineData("https://music.apple.com/ua/album/synthetic/12345", false)]
    [InlineData("https://soundcloud.com/synthetic-artist/synthetic-song", true)]
    [InlineData("https://audius.co/synthetic-artist/synthetic-song", true)]
    [InlineData("https://www.jamendo.com/track/123456/synthetic-song", true)]
    [InlineData("https://www.last.fm/music/Fixture+Artist/_/Fixture+Song", true)]
    [InlineData("https://musicbrainz.org/recording/12345678-1234-1234-1234-123456789abc", true)]
    [InlineData("https://listenbrainz.org/track/12345678-1234-1234-1234-123456789abc", true)]
    [InlineData("https://www.last.fm/music/artist/_/a%2Fb", false)]
    [InlineData("https://user@www.youtube.com/watch?v=abcdefghijk", false)]
    [InlineData("https://www.youtube.com:444/watch?v=abcdefghijk", false)]
    public void Content_url_policy(string url, bool expected)
    {
        Assert.Equal(expected, ChartLinks.IsOfficialContentPage(new Uri(url)));
    }

    [Theory]
    [InlineData("https://www.youtube.com/watch?v=abcdefghijk&feature=share", "https://www.youtube.com/watch?v=abcdefghijk")]
    [InlineData("https://www.tiktok.com/music/test-1234567890?lang=en", "https://www.tiktok.com/music/test-1234567890")]
    [InlineData("https://music.apple.com/ua/album/test/123?i=456&utm_source=fixture", "https://music.apple.com/ua/album/test/123?i=456")]
    [InlineData("https://www.last.fm/music/Test+Artist/_/Test+Song?utm_campaign=fixture", "https://www.last.fm/music/Test+Artist/_/Test+Song")]
    public void Canonical_content_link_keeps_only_required_id(string original, string expected) =>
        Assert.Equal(expected, ChartLinks.CanonicalContentPage(new Uri(original)));

    [Fact]
    public async Task Configured_feed_is_authorized_and_uses_no_silent_provider_fallback()
    {
        var options = Defaults();
        options.Popular.BearerToken = "synthetic-test-token";
        options.LastFm.Enabled = true;
        options.LastFm.ApiKey = "synthetic-test-key";
        var ctx = new Harness(options);
        var last = new LastFmChartFeed(ctx.Factory, Microsoft.Extensions.Options.Options.Create(options), ctx.Clock);
        var selected = new ConfiguredChartFeed(ctx.Feed, last, new ListenBrainzChartFeed(ctx.Factory, Options.Create(options), ctx.Clock), Options.Create(options));
        Assert.True(selected.IsConfigured(UaPopular));
        var response = await selected.FetchAsync(UaPopular, CancellationToken.None);
        Assert.NotNull(response);
        Assert.Equal("Bearer", ctx.Handler.Requests.Single().Authorization);
        Assert.Equal("/charts/UA/popular", ctx.Handler.Requests.Single().Path);
        ctx.Handler.Status = HttpStatusCode.ServiceUnavailable;
        Assert.Null(await selected.FetchAsync(UaPopular, CancellationToken.None));
        Assert.Equal(2, ctx.Handler.Requests.Count);
        Assert.All(ctx.Handler.Requests, request => Assert.Equal("/charts/UA/popular", request.Path));
    }
    [Fact]
    public async Task LastFm_requires_explicit_enable_and_preserves_native_regional_and_global_order()
    {
        var options = Defaults();
        options.Popular.Enabled = false;
        options.LastFm.ApiKey = "synthetic-test-key";
        var ctx = new Harness(options);
        var last = new LastFmChartFeed(ctx.Factory, Options.Create(options), ctx.Clock);
        Assert.False(last.IsConfigured(UaPopular));
        Assert.Null(await last.FetchAsync(UaPopular, CancellationToken.None));
        Assert.Empty(ctx.Handler.Requests);

        options.LastFm.Enabled = true;
        ctx.Handler.PayloadOverride = """
        {"tracks":{"track":[{"name":"Synthetic 2","artist":{"name":"Fixture Artist"},"url":"http://www.last.fm/music/Fixture+Artist/_/Synthetic+2","@attr":{"rank":"1"}},
        {"name":"Synthetic 1","artist":{"name":"Other Fixture"},"url":"https://www.last.fm/music/Other+Fixture/_/Synthetic+1","@attr":{"rank":"2"}}],
        "@attr":{"country":"Ukraine"}}}
        """;
        Assert.False(last.IsConfigured(UaViral));
        var regional = await last.FetchAsync(UaPopular, CancellationToken.None);
        Assert.NotNull(regional);
        Assert.Equal("UA", regional!.Region);
        Assert.Equal("Last.fm weekly country chart (retrieved)", regional.Source);
        Assert.Equal("Synthetic 2", regional.Items[0].Title);
        Assert.StartsWith("https://", regional.Items[0].Url);
        Assert.Contains("country=Ukraine", ctx.Handler.Requests.Last().Path);
        Assert.Contains("method=geo.gettoptracks", ctx.Handler.Requests.Last().Path);
        var wrongCountry = await last.FetchAsync(PlPopular, CancellationToken.None);
        Assert.Null(wrongCountry);

        ctx.Handler.PayloadOverride = """
        {"tracks":{"track":[{"name":"Synthetic 2","artist":{"name":"Fixture Artist"},"url":"https://www.last.fm/music/Fixture+Artist/_/Synthetic+2"}]}}
        """;
        var global = await last.FetchAsync(GlobalPopular, CancellationToken.None);
        Assert.NotNull(global);
        Assert.Equal("Last.fm global chart (retrieved)", global!.Source);
        Assert.Contains("method=chart.gettoptracks", ctx.Handler.Requests.Last().Path);
        Assert.DoesNotContain("country=", ctx.Handler.Requests.Last().Path);
        ctx.Clock.Advance(TimeSpan.FromHours(2));
        var laterGlobal = await last.FetchAsync(GlobalPopular, CancellationToken.None);
        Assert.Equal(global.SnapshotId, laterGlobal!.SnapshotId);
        Assert.NotEqual(global.UpdatedAt, laterGlobal.UpdatedAt);
    }

    [Fact]
    public async Task ListenBrainz_is_opt_in_global_only_and_refreshes_one_shared_ordered_snapshot()
    {
        var config = new ChartsOptions();
        var ctx = new Harness(config);
        var options = Options.Create(config);
        var feed = new ListenBrainzChartFeed(ctx.Factory, options, ctx.Clock);
        var selected = new ConfiguredChartFeed(ctx.Feed, new LastFmChartFeed(ctx.Factory, options, ctx.Clock), feed, options);
        Assert.False(selected.IsConfigured(GlobalPopular));
        config.ListenBrainzEnabled = true;
        Assert.False(selected.IsConfigured(UaPopular));
        Assert.False(selected.IsConfigured(new ChartKey("GLOBAL", "viral")));
        Assert.True(selected.IsConfigured(GlobalPopular));
        var service = new ChartService(selected, ctx.Cache, options, ctx.Clock, NullLogger<ChartService>.Instance);
        var sample = """
        {"payload":{"range":"week","offset":0,"count":3,"from_ts":1797206400,"to_ts":1797811200,"last_updated":1798347767,
        "recordings":[{"listen_count":15,"artist_name":"Test","track_name":"First","recording_mbid":"00000000-0000-4000-8000-000000000001"},
        {"listen_count":13,"artist_name":"Test","track_name":"No ID"},
        {"listen_count":10,"artist_name":"Test","track_name":"Third","recording_mbid":"00000000-0000-4000-8000-000000000003"}]}}
        """;
        ctx.Handler.PayloadOverride = sample;
        var first = await service.GetAsync(GlobalPopular);
        Assert.Equal("ready", first.Status);
        Assert.Equal(new[] { 1, 3 }, first.Items.Select(i => i.Rank));
        Assert.Equal("https://musicbrainz.org/recording/00000000-0000-4000-8000-000000000003", first.Items.Last().Url);
        Assert.Equal(DateTimeOffset.FromUnixTimeSeconds(1798347767), first.UpdatedAt);
        Assert.Equal(first.SnapshotId, (await service.GetAsync(GlobalPopular)).SnapshotId);
        Assert.Equal("/1/stats/sitewide/recordings?range=week&count=50", ctx.Handler.Requests.Single().Path);
        Assert.Null(ctx.Handler.Requests.Single().Authorization);
        ctx.Clock.Advance(config.Refresh);
        ctx.Handler.PayloadOverride = sample.Replace("First", "Updated");
        await service.RefreshActiveAsync();
        var second = await service.GetAsync(GlobalPopular);
        Assert.NotEqual(first.SnapshotId, second.SnapshotId);
        Assert.Equal(2, ctx.Handler.Requests.Count);
        ctx.Clock.Advance(config.Refresh);
        ctx.Handler.Status = HttpStatusCode.TooManyRequests;
        await service.RefreshActiveAsync();
        Assert.Equal("stale", (await service.GetAsync(GlobalPopular)).Status);
        ctx.Handler.Status = HttpStatusCode.OK;
        foreach (var invalid in new[] { sample.Replace("week", "month"), sample.Replace(":15,", ":1,"),
                     sample.Replace("1798347767", "1998347767"), sample.Replace("offset\":0", "offset\":1") })
        {
            ctx.Handler.PayloadOverride = invalid;
            Assert.Null(await feed.FetchAsync(GlobalPopular, CancellationToken.None));
        }
        ctx.Clock.Advance(TimeSpan.FromDays(15));
        ctx.Handler.PayloadOverride = sample;
        Assert.Equal("unavailable", (await service.GetAsync(GlobalPopular)).Status);
    }

    private static ChartsOptions Defaults() => new()
    {
        Popular = new()
        {
            Enabled = true,
            EndpointTemplate = "https://charts.example.test/charts/{region}/{kind}",
            Source = "Synthetic chart provider",
            LinkHosts = ["www.youtube.com"],
            ItemSources = ["Fixture"],
            ArtworkHosts = ["images.example.test"]
        },
        Viral = new()
        {
            Enabled = true,
            EndpointTemplate = "https://charts.example.test/charts/{region}/{kind}",
            Source = "Synthetic viral chart provider",
            LinkHosts = ["www.youtube.com"],
            ItemSources = ["Fixture"],
            ArtworkHosts = []
        }
    };

    private sealed class ManualClock : TimeProvider
    {
        private DateTimeOffset _now = new(2026, 12, 30, 12, 0, 0, TimeSpan.Zero);
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan delta) => _now = _now.Add(delta);
    }

    private sealed class Harness
    {
        public ManualClock Clock { get; } = new();
        public ChartsOptions Options { get; }
        public StubHandler Handler { get; }
        public StubFactory Factory { get; }
        public LicensedChartFeed Feed { get; }
        public ChartService Service { get; }
        public IDistributedCache Cache { get; }
        public DateTimeOffset UpdatedAt { get; set; }
        public string Label { get; set; } = "Synthetic fixture song";

        public Harness(ChartsOptions? options = null)
        {
            Options = options ?? Defaults();
            UpdatedAt = Clock.GetUtcNow();
            Handler = new StubHandler(req =>
            {
                var segments = req.RequestUri!.AbsolutePath.Split('/');
                var region = segments[^2];
                var kind = segments[^1];
                var source = kind == "viral" ? Options.Viral.Source : Options.Popular.Source;
                return JsonSerializer.Serialize(new
                {
                    region,
                    kind,
                    source,
                    updatedAt = UpdatedAt,
                    items = Rows(2, Label)
                }, new JsonSerializerOptions(JsonSerializerDefaults.Web));
            });
            Factory = new StubFactory(Handler);
            Feed = new LicensedChartFeed(Factory, Microsoft.Extensions.Options.Options.Create(Options), Clock);
            Cache = new MemoryDistributedCache(Microsoft.Extensions.Options.Options.Create(new MemoryDistributedCacheOptions()));
            Service = new ChartService(Feed, Cache, Microsoft.Extensions.Options.Options.Create(Options),
                Clock, NullLogger<ChartService>.Instance);
        }

        public static IEnumerable<ChartItemDto> Rows(int count, string label = "Synthetic fixture song") =>
            Enumerable.Range(1, count).Select(n =>
                new ChartItemDto(n, $"{label} {n}", $"Synthetic artist {n}",
                    $"https://www.youtube.com/watch?v={n:00000000000}", "Fixture", null));
    }

    private sealed class StubFactory(StubHandler handler) : IHttpClientFactory
    {
        public HttpClient CreateClient(string name) => new(handler, disposeHandler: false);
    }

    private sealed class StubHandler(Func<HttpRequestMessage, string> payload) : HttpMessageHandler
    {
        public ConcurrentQueue<(string Path, string? Authorization)> Requests { get; } = new();
        public TaskCompletionSource Started { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);
        public TimeSpan Delay { get; set; }
        public HttpStatusCode Status { get; set; } = HttpStatusCode.OK;
        public string? PayloadOverride { get; set; }

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            Requests.Enqueue((request.RequestUri!.PathAndQuery, request.Headers.Authorization?.Scheme));
            Started.TrySetResult();
            if (Delay > TimeSpan.Zero) await Task.Delay(Delay, cancellationToken);
            return new HttpResponseMessage(Status)
            {
                Content = new StringContent(PayloadOverride ?? payload(request), Encoding.UTF8, "application/json")
            };
        }
    }
}
