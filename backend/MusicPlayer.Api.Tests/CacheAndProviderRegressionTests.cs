using System.Collections.Concurrent;
using System.Net;
using System.Text;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Caching.Distributed;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.FileProviders;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging.Abstractions;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.Infrastructure;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Tests;

public class CacheAndProviderRegressionTests
{
    [Fact]
    public async Task CacheService_coalesces_10_concurrent_requests_into_single_factory_call()
    {
        var distributedCache = new ThreadSafeDistributedCache();
        var calls = 0;

        var tasks = Enumerable.Range(0, 10).Select(async _ =>
        {
            var scopedCache = new CacheService(distributedCache, NullLogger<CacheService>.Instance);
            return await scopedCache.GetOrCreateAsync(
                "hot-key",
                TimeSpan.FromMinutes(5),
                async () =>
                {
                    Interlocked.Increment(ref calls);
                    await Task.Delay(50);
                    return "computed-value";
                });
        });

        var results = await Task.WhenAll(tasks);

        Assert.Equal(1, calls);
        Assert.All(results, r => Assert.Equal("computed-value", r));
    }

    [Fact]
    public async Task CacheService_does_not_invoke_factory_when_token_already_cancelled()
    {
        var distributedCache = new ThreadSafeDistributedCache();
        var cache = new CacheService(distributedCache, NullLogger<CacheService>.Instance);
        var called = false;
        using var cts = new CancellationTokenSource();
        cts.Cancel();

        await Assert.ThrowsAsync<OperationCanceledException>(() =>
            cache.GetOrCreateAsync(
                "cancelled-key",
                TimeSpan.FromMinutes(5),
                () =>
                {
                    called = true;
                    return Task.FromResult("value");
                },
                cts.Token));

        Assert.False(called);
    }

    [Fact]
    public async Task CoverService_coalesces_concurrent_requests_and_does_not_fallback_on_cancellation()
    {
        var distributedCache = new ThreadSafeDistributedCache();
        var itunesCalls = 0;
        var deezerCalls = 0;

        using var handler = new DelegateHandler(async (req, ct) =>
        {
            if (req.RequestUri!.Host.Contains("itunes.apple.com", StringComparison.OrdinalIgnoreCase))
            {
                Interlocked.Increment(ref itunesCalls);
                await Task.Delay(60, ct);
                return new HttpResponseMessage(HttpStatusCode.OK)
                {
                    Content = new StringContent(
                        """{"results":[{"artworkUrl100":"https://is1.mzstatic.com/100x100bb.jpg","artistName":"Queen","trackName":"Song"}]}""",
                        Encoding.UTF8,
                        "application/json")
                };
            }

            Interlocked.Increment(ref deezerCalls);
            return new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent("""{"data":[]}""", Encoding.UTF8, "application/json")
            };
        });

        using var httpClient = new HttpClient(handler);
        var concurrentTasks = Enumerable.Range(0, 12).Select(_ =>
        {
            var cache = new CacheService(distributedCache, NullLogger<CacheService>.Instance);
            var service = new CoverService(httpClient, cache, NullLogger<CoverService>.Instance);
            return service.GetCoverAsync("Queen", "Bohemian");
        });

        var covers = await Task.WhenAll(concurrentTasks);
        Assert.Equal(1, itunesCalls);
        Assert.Equal(0, deezerCalls);
        Assert.All(covers, c => Assert.NotNull(c));

        // Verify cancellation does not fall back to Deezer
        var cancelCache = new CacheService(new ThreadSafeDistributedCache(), NullLogger<CacheService>.Instance);
        using var cancelHandler = new DelegateHandler(async (req, ct) =>
        {
            if (req.RequestUri!.Host.Contains("deezer.com", StringComparison.OrdinalIgnoreCase))
            {
                Interlocked.Increment(ref deezerCalls);
            }
            await Task.Delay(500, ct);
            return new HttpResponseMessage(HttpStatusCode.OK);
        });
        using var cancelClient = new HttpClient(cancelHandler);
        var cancelService = new CoverService(cancelClient, cancelCache, NullLogger<CoverService>.Instance);
        using var cts = new CancellationTokenSource(40);

        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            cancelService.GetCoverAsync("Artist", "CancelTest", cancellationToken: cts.Token));
        Assert.Equal(0, deezerCalls);
    }

    [Fact]
    public async Task RadioBrowserService_distinct_queries_do_not_collide_in_cache()
    {
        var calls = new ConcurrentBag<string>();
        using var handler = new DelegateHandler((req, _) =>
        {
            calls.Add(req.RequestUri!.Query);
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent("[]", Encoding.UTF8, "application/json")
            });
        });

        using var httpClient = new HttpClient(handler)
        {
            BaseAddress = new Uri("https://de1.api.radio-browser.info/")
        };
        var cache = new CacheService(new ThreadSafeDistributedCache(), NullLogger<CacheService>.Instance);
        var service = new RadioBrowserService(httpClient, cache);

        await service.SearchAsync("", countryCode: "UA", genre: null, limit: 10);
        await service.SearchAsync("_", countryCode: "UA", genre: null, limit: 10);
        await service.SearchAsync("a:country=ua", countryCode: null, genre: null, limit: 10);
        await service.SearchAsync("a", countryCode: "UA", genre: null, limit: 10);

        Assert.Equal(4, calls.Count);
    }

    [Fact]
    public async Task JamendoService_uses_fallback_client_id_when_unconfigured()
    {
        Uri? requestedUri = null;
        using var handler = new DelegateHandler((req, _) =>
        {
            requestedUri = req.RequestUri;
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    """{"headers":{"status":"success"},"results":[]}""",
                    Encoding.UTF8,
                    "application/json")
            });
        });

        using var httpClient = new HttpClient(handler)
        {
            BaseAddress = new Uri("https://api.jamendo.com/v3.0/")
        };
        var config = new ConfigurationBuilder().Build();
        var cache = new CacheService(new ThreadSafeDistributedCache(), NullLogger<CacheService>.Instance);
        var service = new JamendoService(httpClient, config, cache);

        var tracks = await service.SearchAsync("lofi", limit: 5);

        Assert.Empty(tracks);
        Assert.NotNull(requestedUri);
        Assert.Contains("client_id=b6747d04", requestedUri.Query);
    }

    [Fact]
    public void StartupSecurity_rejects_default_jwt_in_production_and_skips_demo_seeding()
    {
        var prodEnv = new FakeHostEnvironment(Environments.Production);
        var devEnv = new FakeHostEnvironment(Environments.Development);

        Assert.Throws<InvalidOperationException>(() =>
            StartupSecurity.ValidateJwtKey(StartupSecurity.KnownInsecureDefaultJwtKey, prodEnv));
        Assert.Throws<InvalidOperationException>(() =>
            StartupSecurity.ValidateJwtKey("short-key", prodEnv));

        StartupSecurity.ValidateJwtKey("this-is-a-secure-random-key-with-more-than-32-chars!", prodEnv);
        StartupSecurity.ValidateJwtKey(StartupSecurity.KnownInsecureDefaultJwtKey, devEnv);

        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseInMemoryDatabase(Guid.NewGuid().ToString())
            .Options;

        using (var db = new AppDbContext(options))
        {
            StartupSecurity.SeedDemoUserIfDevelopment(db, prodEnv, NullLogger.Instance);
            Assert.Empty(db.Users);

            StartupSecurity.SeedDemoUserIfDevelopment(db, devEnv, NullLogger.Instance);
            Assert.Contains(db.Users, u => u.Email == StartupSecurity.DemoUserEmail);
        }
    }

    private sealed class FakeHostEnvironment(string environmentName) : IHostEnvironment
    {
        public string EnvironmentName { get; set; } = environmentName;
        public string ApplicationName { get; set; } = "MusicPlayer.Api.Tests";
        public string ContentRootPath { get; set; } = AppContext.BaseDirectory;
        public IFileProvider ContentRootFileProvider { get; set; } = new NullFileProvider();
    }

    private sealed class DelegateHandler(
        Func<HttpRequestMessage, CancellationToken, Task<HttpResponseMessage>> sender) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
            => sender(request, cancellationToken);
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
