using System.Collections.Concurrent;
using System.Text.Json;
using Microsoft.Extensions.Caching.Distributed;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Options;
using MusicPlayer.Api.DTOs.Charts;

namespace MusicPlayer.Api.Services.Charts;

// One case-normalized chart coordinate produces one shared immutable snapshot.
// The distributed cache (Redis in configured deployments) stores each whole snapshot
// atomically; the per-key gate avoids duplicate calls within each API process.
public sealed class ChartService
{
    private const string KeyPrefix = "charts:v1:";
    private static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    private readonly IChartFeed _feed;
    private readonly IDistributedCache _cache;
    private readonly ChartsOptions _options;
    private readonly TimeProvider _clock;
    private readonly ILogger<ChartService> _logger;
    private readonly ConcurrentDictionary<ChartKey, Entry> _entries = new();
    private readonly SemaphoreSlim _fetchBudget = new(4, 4);

    public ChartService(IChartFeed feed, IDistributedCache cache, IOptions<ChartsOptions> options,
        TimeProvider clock, ILogger<ChartService> logger)
    {
        _feed = feed;
        _cache = cache;
        _options = options.Value;
        _clock = clock;
        _logger = logger;
    }

    public async Task<ChartSnapshotDto> GetAsync(ChartKey key, CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (!ChartKey.TryParse(key.Region, key.Kind, out var canonical) || canonical != key ||
            !_feed.IsConfigured(key))
            return ChartKey.Unavailable(key);

        var entry = _entries.GetOrAdd(key, _ => new Entry());
        Volatile.Write(ref entry.LastActiveTicks, _clock.GetUtcNow().UtcTicks);
        return await GetCoreAsync(key, entry, cancellationToken);
    }

    // Periodic refresh only for recently requested chart coordinates.
    // The finite ISO region/kind keyspace bounds the number of retained entries.
    public async Task RefreshActiveAsync(CancellationToken cancellationToken = default)
    {
        var cutoff = _clock.GetUtcNow().Subtract(_options.ActiveAge).UtcTicks;
        var active = _entries.Where(pair => Volatile.Read(ref pair.Value.LastActiveTicks) >= cutoff);
        await Parallel.ForEachAsync(active,
            new ParallelOptions { MaxDegreeOfParallelism = 4, CancellationToken = cancellationToken },
            async (pair, ct) =>
            {
                if (_feed.IsConfigured(pair.Key))
                    await GetCoreAsync(pair.Key, pair.Value, ct);
            });
    }

    private async Task<ChartSnapshotDto> GetCoreAsync(ChartKey key, Entry entry, CancellationToken cancellationToken)
    {
        await entry.Gate.WaitAsync(cancellationToken);
        try
        {
            var cacheKey = $"{KeyPrefix}{_feed.CacheScope(key)}:{key.Kind}:{key.Region}";
            var now = _clock.GetUtcNow();
            var shared = await ReadAsync(cacheKey, cancellationToken);
            var stored = shared is null || entry.Stored?.NextAttempt > shared.NextAttempt
                ? entry.Stored
                : shared;
            // Configuration is immutable for this service instance; cache scope changes
            // require restart. Never use data from another key, even under cache corruption.
            if (stored is not null &&
                (stored.Snapshot.Region != key.Region || stored.Snapshot.Kind != key.Kind))
                stored = null;

            var usable = HasUsableData(stored?.Snapshot, now);
            if (stored is not null && now < stored.NextAttempt)
            {
                entry.Stored = stored;
                return usable ? stored.Snapshot : ChartKey.Unavailable(key);
            }

            ChartSnapshotDto? fresh = null;
            try
            {
                await _fetchBudget.WaitAsync(cancellationToken);
                try
                {
                    // The initiating client may navigate away. Do not poison
                    // the successful snapshot or discard it for other consumers.
                    using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(12));
                    fresh = await _feed.FetchAsync(key, timeout.Token);
                }
                finally
                {
                    _fetchBudget.Release();
                }
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
            {
                throw; // cancellation while waiting for the fetch budget
            }
            catch (Exception)
            {
                // The upstream URL/token/response might contain private configuration.
                // Log only the finite, validated chart coordinate.
                _logger.LogWarning("Chart refresh failed for {Region}/{Kind}.", key.Region, key.Kind);
            }

            now = _clock.GetUtcNow();
            if (HasUsableData(fresh, now) && fresh!.Region == key.Region && fresh.Kind == key.Kind &&
                fresh.Status == "ready" &&
                (!usable || fresh.UpdatedAt >= stored!.Snapshot.UpdatedAt))
            {
                stored = new StoredChart(fresh, now + _options.Refresh);
            }
            else
            {
                // Don't label a stale/expired/offline result as popular music.
                var snapshot = HasUsableData(stored?.Snapshot, now)
                    ? stored!.Snapshot with { Status = "stale" }
                    : ChartKey.Unavailable(key);
                stored = new StoredChart(snapshot, now + _options.Retry);
            }

            entry.Stored = stored;
            // Writing the latest successful or stale snapshot is independent of
            // the original caller's lifecycle. The cache owns the whole value.
            using var writeTimeout = new CancellationTokenSource(TimeSpan.FromSeconds(3));
            await WriteAsync(cacheKey, key.Kind, stored, writeTimeout.Token);
            cancellationToken.ThrowIfCancellationRequested();
            return stored.Snapshot;
        }
        finally
        {
            entry.Gate.Release();
        }
    }

    private bool HasUsableData(ChartSnapshotDto? snapshot, DateTimeOffset now) =>
        snapshot is not null && snapshot.Status is "ready" or "stale" &&
        snapshot.UpdatedAt.HasValue && now - snapshot.UpdatedAt.Value < _options.MaxSourceAge(snapshot.Kind) &&
        snapshot.UpdatedAt.Value <= now.AddMinutes(5) &&
        snapshot.SnapshotId is not null && snapshot.Source is not null &&
        snapshot.Items.Count is > 0 and <= 50;

    private async Task<StoredChart?> ReadAsync(string key, CancellationToken cancellationToken)
    {
        try
        {
            var raw = await _cache.GetStringAsync(key, cancellationToken);
            return raw is null ? null : JsonSerializer.Deserialize<StoredChart>(raw, Json);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (Exception)
        {
            _logger.LogWarning("Shared chart cache unavailable; using process-local snapshot.");
            return null;
        }
    }

    private async Task WriteAsync(string key, string kind, StoredChart stored, CancellationToken cancellationToken)
    {
        try
        {
            await _cache.SetStringAsync(key, JsonSerializer.Serialize(stored, Json),
                new DistributedCacheEntryOptions
                {
                    AbsoluteExpirationRelativeToNow = Expiration(stored, kind)
                }, cancellationToken);
        }
        catch (Exception)
        {
            _logger.LogWarning("Shared chart cache write failed; using process-local snapshot.");
        }
    }

    private TimeSpan Expiration(StoredChart stored, string kind)
    {
        // Expiration is tied to the actual source timestamp, not to retries.
        // Retrying an outage must not extend retention of stale chart metadata.
        if (stored.Snapshot.UpdatedAt is not { } updated)
            return _options.Retry;
        var remaining = updated + _options.MaxSourceAge(kind) - _clock.GetUtcNow();
        return remaining > TimeSpan.Zero ? remaining : TimeSpan.FromSeconds(1);
    }

    private sealed record StoredChart(ChartSnapshotDto Snapshot, DateTimeOffset NextAttempt);

    private sealed class Entry
    {
        public SemaphoreSlim Gate { get; } = new(1, 1);
        public long LastActiveTicks;
        public StoredChart? Stored;
    }
}

public sealed class ChartRefreshWorker(ChartService charts, ILogger<ChartRefreshWorker> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromMinutes(1));
        try
        {
            while (await timer.WaitForNextTickAsync(stoppingToken))
            {
                try
                {
                    await charts.RefreshActiveAsync(stoppingToken);
                }
                catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested)
                {
                    break;
                }
                catch (Exception)
                {
                    logger.LogWarning("Background chart refresh was interrupted; will retry.");
                }
            }
        }
        catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested)
        {
            // Normal host shutdown.
        }
    }
}
