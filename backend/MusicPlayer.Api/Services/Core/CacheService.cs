using System.Collections.Concurrent;
using System.Runtime.CompilerServices;
using System.Text.Json;
using Microsoft.Extensions.Caching.Distributed;

namespace MusicPlayer.Api.Services;

public class CacheService
{
    private static readonly JsonSerializerOptions JsonOptions = new(
        JsonSerializerDefaults.Web);

    private static readonly ConditionalWeakTable<IDistributedCache, ConcurrentDictionary<string, RefCountedSemaphore>> CacheLocks = new();

    private readonly IDistributedCache _cache;
    private readonly ILogger<CacheService> _logger;

    public CacheService(
        IDistributedCache cache,
        ILogger<CacheService> logger)
    {
        _cache = cache;
        _logger = logger;
    }

    public async Task<T> GetOrCreateAsync<T>(
        string key,
        TimeSpan absoluteExpiration,
        Func<Task<T>> factory,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var (hit, cached) = await TryReadAsync<T>(key, cancellationToken);
        if (hit)
            return cached!;

        var locks = CacheLocks.GetOrCreateValue(_cache);
        var gate = AcquireGate(locks, key);
        try
        {
            await gate.Semaphore.WaitAsync(cancellationToken);
            try
            {
                cancellationToken.ThrowIfCancellationRequested();

                (hit, cached) = await TryReadAsync<T>(key, cancellationToken);
                if (hit)
                    return cached!;

                cancellationToken.ThrowIfCancellationRequested();
                var freshValue = await factory();

                if (freshValue is not null && freshValue is not System.Collections.ICollection { Count: 0 })
                {
                    await SetAsync(key, freshValue, absoluteExpiration, cancellationToken);
                }

                return freshValue;
            }
            finally
            {
                gate.Semaphore.Release();
            }
        }
        finally
        {
            ReleaseGate(locks, key, gate);
        }
    }

    public async Task SetAsync<T>(
        string key,
        T value,
        TimeSpan absoluteExpiration,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        if (value is null)
            return;

        try
        {
            var serializedValue = JsonSerializer.Serialize(
                value,
                JsonOptions);

            await _cache.SetStringAsync(
                key,
                serializedValue,
                new DistributedCacheEntryOptions
                {
                    AbsoluteExpirationRelativeToNow = absoluteExpiration
                },
                cancellationToken);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (Exception ex)
        {
            _logger.LogWarning(
                ex,
                "Unable to write cache entry {CacheKey}.",
                key);
        }
    }

    public async Task RemoveAsync(
        string key,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        try
        {
            await _cache.RemoveAsync(key, cancellationToken);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (Exception ex)
        {
            _logger.LogWarning(
                ex,
                "Unable to remove cache entry {CacheKey}.",
                key);
        }
    }

    private async Task<(bool Hit, T? Value)> TryReadAsync<T>(
        string key,
        CancellationToken cancellationToken)
    {
        try
        {
            var cachedValue = await _cache.GetStringAsync(
                key,
                cancellationToken);

            if (!string.IsNullOrWhiteSpace(cachedValue))
            {
                var value = JsonSerializer.Deserialize<T>(
                    cachedValue,
                    JsonOptions);

                if (value is not null)
                    return (true, value);
            }
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (Exception ex)
        {
            _logger.LogWarning(
                ex,
                "Unable to read cache entry {CacheKey}.",
                key);
        }

        return (false, default);
    }

    private static RefCountedSemaphore AcquireGate(
        ConcurrentDictionary<string, RefCountedSemaphore> locks,
        string key)
    {
        while (true)
        {
            var gate = locks.GetOrAdd(key, _ => new RefCountedSemaphore());
            lock (gate)
            {
                if (!gate.Removed)
                {
                    gate.RefCount++;
                    return gate;
                }
            }
        }
    }

    private static void ReleaseGate(
        ConcurrentDictionary<string, RefCountedSemaphore> locks,
        string key,
        RefCountedSemaphore gate)
    {
        lock (gate)
        {
            gate.RefCount--;
            if (gate.RefCount == 0)
            {
                gate.Removed = true;
                locks.TryRemove(new KeyValuePair<string, RefCountedSemaphore>(key, gate));
                gate.Semaphore.Dispose();
            }
        }
    }

    private sealed class RefCountedSemaphore
    {
        public SemaphoreSlim Semaphore { get; } = new(1, 1);
        public int RefCount { get; set; }
        public bool Removed { get; set; }
    }
}
