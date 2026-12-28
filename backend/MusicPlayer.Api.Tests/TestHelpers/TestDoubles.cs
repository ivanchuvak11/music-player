using System.Collections.Concurrent;
using Microsoft.Extensions.Caching.Distributed;

namespace MusicPlayer.Api.Tests.TestHelpers;

public sealed class ThreadSafeMemoryDistributedCache : IDistributedCache
{
    private readonly ConcurrentDictionary<string, byte[]> _storage = new();

    public byte[]? Get(string key) => _storage.TryGetValue(key, out var val) ? val : null;
    public Task<byte[]?> GetAsync(string key, CancellationToken token = default) => Task.FromResult(Get(key));
    public void Refresh(string key) { }
    public Task RefreshAsync(string key, CancellationToken token = default) => Task.CompletedTask;
    public void Remove(string key) => _storage.TryRemove(key, out _);

    public Task RemoveAsync(string key, CancellationToken token = default)
    {
        _storage.TryRemove(key, out _);
        return Task.CompletedTask;
    }

    public void Set(string key, byte[] value, DistributedCacheEntryOptions options) => _storage[key] = value;

    public Task SetAsync(string key, byte[] value, DistributedCacheEntryOptions options, CancellationToken token = default)
    {
        _storage[key] = value;
        return Task.CompletedTask;
    }
}

public sealed class DelegateHttpMessageHandler : HttpMessageHandler
{
    private readonly Func<HttpRequestMessage, CancellationToken, Task<HttpResponseMessage>> _handler;

    public DelegateHttpMessageHandler(Func<HttpRequestMessage, CancellationToken, Task<HttpResponseMessage>> handler)
    {
        _handler = handler;
    }

    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        => _handler(request, cancellationToken);
}

public sealed class FixedHttpClientFactory : IHttpClientFactory
{
    private readonly Func<string, HttpClient> _factory;

    public FixedHttpClientFactory(Func<string, HttpClient> factory)
    {
        _factory = factory;
    }

    public HttpClient CreateClient(string name) => _factory(name);
}
