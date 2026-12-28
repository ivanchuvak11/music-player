using System.Collections.Concurrent;
using System.Net;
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
using MusicPlayer.Api.DTOs.Radio;
using MusicPlayer.Api.Infrastructure;
using MusicPlayer.Api.Models;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Tests;

public class SecondPassAuditRegressionTests
{
    [Fact]
    public async Task AudiusService_does_not_cache_transient_503_as_empty_list()
    {
        var calls = 0;
        var cache = new CacheService(new MemoryDistributedCacheStub(), NullLogger<CacheService>.Instance);
        using var handler = new StubHandler(_ =>
        {
            var attempt = Interlocked.Increment(ref calls);
            if (attempt == 1)
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.ServiceUnavailable));
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    """{"data":[{"id":"a1","title":"Recovered Track","user":{"name":"Artist"},"duration":120}]}""",
                    Encoding.UTF8,
                    "application/json")
            });
        });

        using var http = new HttpClient(handler) { BaseAddress = new Uri("https://api.audius.co/v1/") };
        var service = new AudiusService(http, new ConfigurationBuilder().Build(), cache);

        await Assert.ThrowsAsync<HttpRequestException>(() => service.SearchAsync("lofi", 5));
        var second = await service.SearchAsync("lofi", 5);

        Assert.Single(second);
        Assert.Equal("a1", second[0].ExternalId);
        Assert.Equal(2, calls);
    }

    [Fact]
    public async Task JamendoService_does_not_cache_error_and_respects_limit()
    {
        var calls = 0;
        var cache = new CacheService(new MemoryDistributedCacheStub(), NullLogger<CacheService>.Instance);
        using var handler = new StubHandler(_ =>
        {
            var attempt = Interlocked.Increment(ref calls);
            if (attempt == 1)
            {
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.TooManyRequests));
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    """
                    {
                      "headers": {"status": "success"},
                      "results": [
                        {"id": "1", "name": "T1", "artist_name": "A1", "audio": "https://cdn/1.mp3", "duration": 100},
                        {"id": "2", "name": "T2", "artist_name": "A2", "audio": "https://cdn/2.mp3", "duration": 100},
                        {"id": "3", "name": "T3", "artist_name": "A3", "audio": "https://cdn/3.mp3", "duration": 100}
                      ]
                    }
                    """,
                    Encoding.UTF8,
                    "application/json")
            });
        });

        using var http = new HttpClient(handler) { BaseAddress = new Uri("https://api.jamendo.com/v3.0/") };
        var service = new JamendoService(http, new ConfigurationBuilder().Build(), cache);

        await Assert.ThrowsAsync<HttpRequestException>(() => service.SearchAsync("rock", 2));
        var second = await service.SearchAsync("rock", 2);

        Assert.Equal(2, second.Count);
        Assert.Equal(2, calls);
    }

    [Fact]
    public async Task ApiExceptionHandler_returns_true_without_throwing_when_response_has_started()
    {
        var handler = new ApiExceptionHandler(NullLogger<ApiExceptionHandler>.Instance);
        var context = new DefaultHttpContext();
        context.Features.Set<Microsoft.AspNetCore.Http.Features.IHttpResponseFeature>(new StartedResponseFeature());

        var handled = await handler.TryHandleAsync(
            context,
            new TimeoutException("Upstream audio read timed out"),
            CancellationToken.None);

        Assert.True(handled);
    }

    [Fact]
    public async Task RadioController_AddFavorite_rejects_non_http_stream_and_truncates_long_tags()
    {
        var dbOptions = new DbContextOptionsBuilder<AppDbContext>()
            .UseInMemoryDatabase($"radio_audit_{Guid.NewGuid()}")
            .Options;
        await using var db = new AppDbContext(dbOptions);
        var user = new User { Username = "tester", Email = "t@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        var longTags = new string('x', 850);
        using var radioHandler = new StubHandler(req =>
        {
            var id = req.RequestUri!.AbsolutePath.Split('/').Last();
            var streamUrl = id == "bad-scheme" ? "file:///etc/passwd" : "https://stream.example.com/live.mp3";
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(
                    $$"""[{"stationuuid":"{{id}}","name":"Station","url_resolved":"{{streamUrl}}","favicon":"javascript:alert(1)","country":"{{new string('c', 200)}}","tags":"{{longTags}}"}]""",
                    Encoding.UTF8,
                    "application/json")
            });
        });
        using var http = new HttpClient(radioHandler) { BaseAddress = new Uri("https://de1.api.radio-browser.info/") };
        var radioService = new RadioBrowserService(http, new CacheService(new MemoryDistributedCacheStub(), NullLogger<CacheService>.Instance));

        var controller = new RadioController(db, radioService)
        {
            ControllerContext = new ControllerContext
            {
                HttpContext = new DefaultHttpContext
                {
                    User = new ClaimsPrincipal(new ClaimsIdentity(
                        new[] { new Claim(ClaimTypes.NameIdentifier, user.Id.ToString()) },
                        "Test"))
                }
            }
        };

        var badResult = await controller.AddFavorite(new AddFavoriteRadioRequest { StationId = "bad-scheme" }, CancellationToken.None);
        Assert.IsType<BadRequestObjectResult>(badResult);

        var okResult = await controller.AddFavorite(new AddFavoriteRadioRequest { StationId = "good-station" }, CancellationToken.None);
        Assert.IsType<OkObjectResult>(okResult);

        var saved = await db.FavoriteRadioStations.SingleAsync();
        Assert.Equal("https://stream.example.com/live.mp3", saved.StreamUrl);
        Assert.Null(saved.LogoUrl);
        Assert.Equal(128, saved.Country!.Length);
        Assert.Equal(500, saved.Genre!.Length);
    }

    private sealed class StartedResponseFeature : Microsoft.AspNetCore.Http.Features.IHttpResponseFeature
    {
        public int StatusCode { get; set; } = 200;
        public string? ReasonPhrase { get; set; }
        public IHeaderDictionary Headers { get; set; } = new HeaderDictionary();
        public Stream Body { get; set; } = new MemoryStream();
        public bool HasStarted => true;
        public void OnStarting(Func<object, Task> callback, object state) { }
        public void OnCompleted(Func<object, Task> callback, object state) { }
    }

    private sealed class StubHandler(Func<HttpRequestMessage, Task<HttpResponseMessage>> handler) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
            => handler(request);
    }

    private sealed class MemoryDistributedCacheStub : IDistributedCache
    {
        private readonly ConcurrentDictionary<string, byte[]> _store = new();
        public byte[]? Get(string key) => _store.TryGetValue(key, out var v) ? v : null;
        public Task<byte[]?> GetAsync(string key, CancellationToken token = default) => Task.FromResult(Get(key));
        public void Refresh(string key) { }
        public Task RefreshAsync(string key, CancellationToken token = default) => Task.CompletedTask;
        public void Remove(string key) => _store.TryRemove(key, out _);
        public Task RemoveAsync(string key, CancellationToken token = default)
        {
            Remove(key);
            return Task.CompletedTask;
        }
        public void Set(string key, byte[] value, DistributedCacheEntryOptions options) => _store[key] = value;
        public Task SetAsync(string key, byte[] value, DistributedCacheEntryOptions options, CancellationToken token = default)
        {
            Set(key, value, options);
            return Task.CompletedTask;
        }
    }
}
