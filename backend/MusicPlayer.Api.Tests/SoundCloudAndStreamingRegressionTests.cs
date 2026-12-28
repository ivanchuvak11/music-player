using System.Collections.Concurrent;
using System.Net;
using System.Net.Http.Headers;
using System.Security.Claims;
using System.Text;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Caching.Distributed;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.Logging.Abstractions;
using MusicPlayer.Api.Controllers;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.Infrastructure;
using MusicPlayer.Api.Models;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Tests;

public class SoundCloudAndStreamingRegressionTests
{
    [Theory]
    [InlineData(HttpStatusCode.TooManyRequests)]
    [InlineData(HttpStatusCode.ServiceUnavailable)]
    public async Task SoundCloudService_search_propagates_429_and_503_instead_of_empty_list(HttpStatusCode status)
    {
        using var handler = new DelegateHandler((_, _) =>
            Task.FromResult(new HttpResponseMessage(status)
            {
                Content = new StringContent("error", Encoding.UTF8, "text/plain")
            }));
        var service = CreateSoundCloudService(handler, out _);

        var ex = await Assert.ThrowsAsync<HttpRequestException>(() => service.SearchAsync("lofi", limit: 5));
        Assert.Equal(status, ex.StatusCode);
    }

    [Fact]
    public async Task SoundCloudService_search_propagates_cancellation()
    {
        using var handler = new DelegateHandler((_, _) =>
            Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)));
        var service = CreateSoundCloudService(handler, out _);
        using var cts = new CancellationTokenSource();
        cts.Cancel();

        await Assert.ThrowsAsync<OperationCanceledException>(() => service.SearchAsync("lofi", limit: 5, cts.Token));
    }

    [Fact]
    public async Task SoundCloudService_search_enforces_limit_and_uses_full_duration_for_snip()
    {
        var json = """
        {
          "collection": [
            {"id":1,"title":"T1","policy":"SNIP","duration":30000,"full_duration":215000,"user":{"username":"A1"}},
            {"id":2,"title":"T2","policy":"ALLOW","duration":180000,"user":{"username":"A2"}},
            {"id":3,"title":"T3","policy":"ALLOW","duration":190000,"user":{"username":"A3"}}
          ]
        }
        """;

        using var handler = new DelegateHandler((_, _) =>
            Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            }));
        var service = CreateSoundCloudService(handler, out _);

        var results = await service.SearchAsync("test", limit: 2);

        Assert.Equal(2, results.Count);
        Assert.Equal(215000, results[0].DurationMs);
        Assert.Equal(180000, results[1].DurationMs);
    }

    [Fact]
    public async Task SoundCloudService_stream_does_not_return_drm_only_stream()
    {
        var trackJson = """
        {
          "id": 99,
          "media": {
            "transcodings": [
              {"url":"https://api-v2.soundcloud.com/media/sc/drm/stream/hls","format":{"protocol":"ctr-encrypted-hls","mime_type":"audio/mpegurl"}}
            ]
          }
        }
        """;

        var drmResolveCalled = false;
        using var handler = new DelegateHandler((req, _) =>
        {
            if (req.RequestUri!.AbsolutePath.Contains("/tracks/99"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent(trackJson, Encoding.UTF8, "application/json")
                });
            }

            drmResolveCalled = true;
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent("""{"url":"https://cdn.example/drm.m3u8"}""", Encoding.UTF8, "application/json")
            });
        });

        var service = CreateSoundCloudService(handler, out _);
        using var response = await service.GetStreamAsync("99", rangeHeader: null);

        Assert.Equal(HttpStatusCode.NotFound, response.StatusCode);
        Assert.False(drmResolveCalled);
    }

    [Fact]
    public async Task SoundCloudService_stream_falls_back_from_progressive_to_hls()
    {
        var trackJson = """
        {
          "id": 100,
          "media": {
            "transcodings": [
              {"url":"https://api-v2.soundcloud.com/media/sc/prog/stream/progressive","format":{"protocol":"progressive","mime_type":"audio/mpeg"}},
              {"url":"https://api-v2.soundcloud.com/media/sc/hls/stream/hls","format":{"protocol":"hls","mime_type":"audio/mpegurl"}}
            ]
          }
        }
        """;

        using var handler = new DelegateHandler((req, _) =>
        {
            var url = req.RequestUri!.ToString();
            if (url.Contains("/tracks/100"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent(trackJson, Encoding.UTF8, "application/json")
                });
            }
            if (url.Contains("/prog/"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.NotFound));
            }
            if (url.Contains("/hls/"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent("""{"url":"https://cdn.example/playlist.m3u8"}""", Encoding.UTF8, "application/json")
                });
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent("#EXTM3U\nseg1.m4s\n", Encoding.UTF8, "application/vnd.apple.mpegurl")
            });
        });

        var service = CreateSoundCloudService(handler, out _);
        using var response = await service.GetStreamAsync("100", rangeHeader: null);

        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
    }

    [Theory]
    [InlineData(HttpStatusCode.TooManyRequests)]
    [InlineData(HttpStatusCode.ServiceUnavailable)]
    public async Task SoundCloudService_stream_preserves_429_and_503_and_disposes_error_responses(HttpStatusCode status)
    {
        var trackingContent = new TrackingDisposedContent("upstream-error");
        using var handler = new DelegateHandler((_, _) =>
            Task.FromResult(new HttpResponseMessage(status) { Content = trackingContent }));

        var service = CreateSoundCloudService(handler, out _);
        using var response = await service.GetStreamAsync("42", rangeHeader: null);

        Assert.Equal(status, response.StatusCode);
        Assert.True(trackingContent.IsDisposed);
    }

    [Fact]
    public async Task SoundCloudService_stream_caches_refreshed_url_after_403()
    {
        var resolveCalls = 0;
        var trackJson = """
        {
          "id": 77,
          "media": {
            "transcodings": [
              {"url":"https://api-v2.soundcloud.com/media/sc/77/stream/progressive","format":{"protocol":"progressive","mime_type":"audio/mpeg"}}
            ]
          }
        }
        """;

        using var handler = new DelegateHandler((req, _) =>
        {
            var url = req.RequestUri!.ToString();
            if (url.Contains("/tracks/77"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent(trackJson, Encoding.UTF8, "application/json")
                });
            }
            if (url.Contains("/media/sc/77/"))
            {
                var n = Interlocked.Increment(ref resolveCalls);
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent($$"""{"url":"https://cdn.example/audio_v{{n}}.mp3"}""", Encoding.UTF8, "application/json")
                });
            }
            if (url.Contains("audio_v1.mp3"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.Forbidden));
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new ByteArrayContent([1, 2, 3])
            });
        });

        var service = CreateSoundCloudService(handler, out _);

        using var first = await service.GetStreamAsync("77", rangeHeader: null);
        Assert.Equal(HttpStatusCode.OK, first.StatusCode);
        Assert.Equal(2, resolveCalls);

        // Next call must reuse cached audio_v2.mp3 without resolving again
        using var second = await service.GetStreamAsync("77", rangeHeader: null);
        Assert.Equal(HttpStatusCode.OK, second.StatusCode);
        Assert.Equal(2, resolveCalls);
    }

    [Fact]
    public async Task SoundCloudTokenProvider_invalidates_configured_client_id_on_401_and_scrapes_fresh()
    {
        var scrapedClientId = "abcdef0123456789abcdef0123456789";
        using var handler = new DelegateHandler((req, _) =>
        {
            if (req.RequestUri!.Host == "soundcloud.com")
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent("""<script src="https://a-v2.sndcdn.com/assets/app.js"></script>""", Encoding.UTF8, "text/html")
                });
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent($$"""var x={client_id:"{{scrapedClientId}}"};""", Encoding.UTF8, "application/javascript")
            });
        });

        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["SoundCloud:ClientId"] = "stale-configured-id"
            })
            .Build();

        var provider = new SoundCloudTokenProvider(new StubHttpClientFactory(handler), config);

        Assert.Equal("stale-configured-id", await provider.GetClientIdAsync());
        provider.InvalidateClientId();
        Assert.Equal(scrapedClientId, await provider.GetClientIdAsync());
    }

    [Fact]
    public async Task UpstreamStreamResult_preserves_content_encoding_rewrites_relative_hls_and_enforces_read_timeout()
    {
        // 1. Content-Encoding preserved on 206 pass-through
        var encodedContent = new ByteArrayContent([10, 20, 30]);
        encodedContent.Headers.ContentType = new MediaTypeHeaderValue("audio/mpeg");
        encodedContent.Headers.ContentEncoding.Add("gzip");
        encodedContent.Headers.ContentRange = new ContentRangeHeaderValue(0, 2, 100);
        var encodedUpstream = new HttpResponseMessage(HttpStatusCode.PartialContent)
        {
            Content = encodedContent
        };

        var ctx1 = new DefaultHttpContext();
        ctx1.Response.Body = new MemoryStream();
        await new UpstreamStreamResult(encodedUpstream).ExecuteResultAsync(new ActionContext { HttpContext = ctx1 });
        Assert.Equal("gzip", ctx1.Response.Headers.ContentEncoding.ToString());
        Assert.Equal("bytes 0-2/100", ctx1.Response.Headers.ContentRange.ToString());

        // 2. Relative HLS URIs rewritten
        var playlist = """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=NONE,URI="unused.key"
            seg0.m4s
            https://other.cdn/abs.m4s
            """;
        var hlsUpstream = new HttpResponseMessage(HttpStatusCode.OK)
        {
            RequestMessage = new HttpRequestMessage(HttpMethod.Get, "https://cdn.example/tracks/42/playlist.m3u8"),
            Content = new StringContent(playlist, Encoding.UTF8, "application/vnd.apple.mpegurl")
        };

        var ctx2 = new DefaultHttpContext();
        ctx2.Response.Body = new MemoryStream();
        await new UpstreamStreamResult(hlsUpstream).ExecuteResultAsync(new ActionContext { HttpContext = ctx2 });
        var rewritten = Encoding.UTF8.GetString(((MemoryStream)ctx2.Response.Body).ToArray());

        Assert.Contains("URI=\"https://cdn.example/tracks/42/init.mp4\"", rewritten);
        Assert.Contains("URI=\"https://cdn.example/tracks/42/unused.key\"", rewritten);
        Assert.Contains("https://cdn.example/tracks/42/seg0.m4s", rewritten);
        Assert.Contains("https://other.cdn/abs.m4s", rewritten);

        // 3. Stalled body stream aborts on read timeout
        var stalledUpstream = new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StreamContent(new StalledReadStream())
        };
        stalledUpstream.Content.Headers.ContentType = new MediaTypeHeaderValue("audio/mpeg");

        var ctx3 = new DefaultHttpContext();
        ctx3.Response.Body = new MemoryStream();
        await Assert.ThrowsAsync<TimeoutException>(() =>
            new UpstreamStreamResult(stalledUpstream, TimeSpan.FromMilliseconds(100))
                .ExecuteResultAsync(new ActionContext { HttpContext = ctx3 }));
    }

    [Fact]
    public async Task SoundCloudController_preserves_content_range_on_416_response()
    {
        var trackJson = """
        {
          "id": 55,
          "media": {
            "transcodings": [
              {"url":"https://api-v2.soundcloud.com/media/sc/55/stream/progressive","format":{"protocol":"progressive","mime_type":"audio/mpeg"}}
            ]
          }
        }
        """;

        using var handler = new DelegateHandler((req, _) =>
        {
            var url = req.RequestUri!.ToString();
            if (url.Contains("/tracks/55"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent(trackJson, Encoding.UTF8, "application/json")
                });
            }
            if (url.Contains("/media/sc/55/"))
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent("""{"url":"https://cdn.example/55.mp3"}""", Encoding.UTF8, "application/json")
                });
            }
            var rangeResp = new HttpResponseMessage(HttpStatusCode.RequestedRangeNotSatisfiable)
            {
                Content = new StringContent("")
            };
            rangeResp.Content.Headers.ContentRange = new ContentRangeHeaderValue(12345);
            return Task.FromResult(rangeResp);
        });

        var service = CreateSoundCloudService(handler, out _);
        var controller = new SoundCloudController(service)
        {
            ControllerContext = new ControllerContext { HttpContext = new DefaultHttpContext() }
        };
        controller.Request.Headers.Range = "bytes=99999-";

        var result = await controller.Stream("55", CancellationToken.None);

        var obj = Assert.IsType<ObjectResult>(result);
        Assert.Equal(StatusCodes.Status416RangeNotSatisfiable, obj.StatusCode);
        Assert.Equal("bytes */12345", controller.Response.Headers.ContentRange.ToString());
    }

    [Fact]
    public async Task FavoritesController_supports_pagination_and_sets_total_count_header()
    {
        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseInMemoryDatabase(Guid.NewGuid().ToString())
            .Options;

        await using var db = new AppDbContext(options);
        var user = new User { Username = "pager", Email = "pager@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        for (var i = 1; i <= 5; i++)
        {
            db.FavoriteTracks.Add(new FavoriteTrack
            {
                UserId = user.Id,
                Source = "youtube",
                ExternalId = $"yt-{i}",
                Title = $"Track {i}",
                Artist = "Artist",
                CreatedAt = DateTime.UtcNow.AddMinutes(i)
            });
        }
        await db.SaveChangesAsync();

        var httpContext = new DefaultHttpContext
        {
            User = new ClaimsPrincipal(new ClaimsIdentity(
            [
                new Claim(ClaimTypes.NameIdentifier, user.Id.ToString())
            ], "Test"))
        };

        var controller = new FavoritesController(db)
        {
            ControllerContext = new ControllerContext { HttpContext = httpContext }
        };

        var result = await controller.GetFavoriteTracks(limit: 2, offset: 1);
        var ok = Assert.IsType<OkObjectResult>(result);
        var items = Assert.IsAssignableFrom<IEnumerable<object>>(ok.Value).ToList();

        Assert.Equal(2, items.Count);
        Assert.Equal("5", httpContext.Response.Headers["X-Total-Count"].ToString());
    }

    private static SoundCloudService CreateSoundCloudService(HttpMessageHandler handler, out IDistributedCache cacheOut)
    {
        var factory = new StubHttpClientFactory(handler);
        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["SoundCloud:ClientId"] = "test-client-id-1234567890123456"
            })
            .Build();
        var tokenProvider = new SoundCloudTokenProvider(factory, config);
        cacheOut = new ThreadSafeDistributedCache();
        var cache = new CacheService(cacheOut, NullLogger<CacheService>.Instance);
        var client = new HttpClient(handler, disposeHandler: false)
        {
            BaseAddress = new Uri("https://api-v2.soundcloud.com/")
        };
        return new SoundCloudService(client, factory, tokenProvider, cache, NullLogger<SoundCloudService>.Instance);
    }

    private sealed class StubHttpClientFactory(HttpMessageHandler handler) : IHttpClientFactory
    {
        public HttpClient CreateClient(string name) => new(handler, disposeHandler: false);
    }

    private sealed class DelegateHandler(
        Func<HttpRequestMessage, CancellationToken, Task<HttpResponseMessage>> sender) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
            => sender(request, cancellationToken);
    }

    private sealed class TrackingDisposedContent(string body) : StringContent(body)
    {
        public bool IsDisposed { get; private set; }
        protected override void Dispose(bool disposing)
        {
            IsDisposed = true;
            base.Dispose(disposing);
        }
    }

    private sealed class StalledReadStream : Stream
    {
        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override void Flush() { }
        public override int Read(byte[] buffer, int offset, int count) => throw new NotSupportedException();
        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default)
        {
            await Task.Delay(Timeout.Infinite, cancellationToken);
            return 0;
        }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    private sealed class ThreadSafeDistributedCache : IDistributedCache
    {
        private readonly ConcurrentDictionary<string, byte[]> _storage = new();
        public byte[]? Get(string key) => _storage.TryGetValue(key, out var val) ? val : null;
        public Task<byte[]?> GetAsync(string key, CancellationToken token = default) => Task.FromResult(Get(key));
        public void Refresh(string key) { }
        public Task RefreshAsync(string key, CancellationToken token = default) => Task.CompletedTask;
        public void Remove(string key) => _storage.TryRemove(key, out _);
        public Task RemoveAsync(string key, CancellationToken token = default) { Remove(key); return Task.CompletedTask; }
        public void Set(string key, byte[] value, DistributedCacheEntryOptions options) => _storage[key] = value;
        public Task SetAsync(string key, byte[] value, DistributedCacheEntryOptions options, CancellationToken token = default) { Set(key, value, options); return Task.CompletedTask; }
    }
}
