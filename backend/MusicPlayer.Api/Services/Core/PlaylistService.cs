using Microsoft.EntityFrameworkCore;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Playlists;
using MusicPlayer.Api.Models;

namespace MusicPlayer.Api.Services;

public enum PlaylistMutationStatus
{
    Success,
    NotFound,
    BadRequest,
    Conflict
}

public sealed record PlaylistMutationResult<T>(
    PlaylistMutationStatus Status,
    T? Value = default,
    string? ErrorMessage = null);

public sealed record PagedResult<T>(IReadOnlyList<T> Items, int TotalCount);

public sealed record PlaylistSummaryView(int Id, string Name, DateTime CreatedAt, int TrackCount);

public sealed record PlaylistCreatedView(int Id, string Name, DateTime CreatedAt);

public sealed record PlaylistTrackView(
    int Id,
    string Source,
    string ExternalId,
    string Title,
    string Artist,
    string? ArtworkUrl,
    long? DurationMs,
    DateTime AddedAt);

public sealed record PlaylistDetailView(
    int Id,
    string Name,
    DateTime CreatedAt,
    IReadOnlyList<PlaylistTrackView> Tracks,
    int TotalTracks);

public class PlaylistService
{
    private static readonly HashSet<string> AllowedSources = new(StringComparer.OrdinalIgnoreCase)
    {
        "audius",
        "youtube",
        "soundcloud",
        "jamendo"
    };

    private readonly AppDbContext _db;

    public PlaylistService(AppDbContext db)
    {
        _db = db;
    }

    public async Task<PagedResult<PlaylistSummaryView>> GetPlaylistsAsync(int userId, int? limit, int? offset)
    {
        var effectiveOffset = Math.Max(0, offset ?? 0);
        var effectiveLimit = Math.Clamp(limit ?? 500, 1, 500);

        var baseQuery = _db.Playlists
            .AsNoTracking()
            .Where(p => p.UserId == userId);

        var totalCount = await baseQuery.CountAsync();
        var items = await baseQuery
            .OrderByDescending(p => p.CreatedAt)
            .Skip(effectiveOffset)
            .Take(effectiveLimit)
            .Select(p => new PlaylistSummaryView(p.Id, p.Name, p.CreatedAt, p.Tracks.Count))
            .ToListAsync();

        return new PagedResult<PlaylistSummaryView>(items, totalCount);
    }

    public async Task<PlaylistDetailView?> GetPlaylistAsync(int userId, int playlistId, int? trackLimit, int? trackOffset)
    {
        var effectiveOffset = Math.Max(0, trackOffset ?? 0);
        var effectiveLimit = Math.Clamp(trackLimit ?? 500, 1, 500);

        var playlistMeta = await _db.Playlists
            .AsNoTracking()
            .Where(p => p.Id == playlistId && p.UserId == userId)
            .Select(p => new { p.Id, p.Name, p.CreatedAt })
            .SingleOrDefaultAsync();

        if (playlistMeta is null)
            return null;

        var tracksQuery = _db.PlaylistTracks
            .AsNoTracking()
            .Where(t => t.PlaylistId == playlistId);

        var totalTracks = await tracksQuery.CountAsync();
        var tracks = await tracksQuery
            .OrderBy(t => t.AddedAt)
            .Skip(effectiveOffset)
            .Take(effectiveLimit)
            .Select(t => new PlaylistTrackView(
                t.Id,
                t.Source,
                t.ExternalId,
                t.Title,
                t.Artist,
                t.ArtworkUrl,
                t.DurationMs,
                t.AddedAt))
            .ToListAsync();

        return new PlaylistDetailView(
            playlistMeta.Id,
            playlistMeta.Name,
            playlistMeta.CreatedAt,
            tracks,
            totalTracks);
    }

    public async Task<PlaylistMutationResult<PlaylistCreatedView>> CreatePlaylistAsync(int userId, CreatePlaylistRequest request)
    {
        var name = request.Name?.Trim() ?? string.Empty;
        if (string.IsNullOrWhiteSpace(name))
        {
            return new PlaylistMutationResult<PlaylistCreatedView>(
                PlaylistMutationStatus.BadRequest,
                ErrorMessage: "Playlist name is required.");
        }

        var playlist = new Playlist
        {
            Name = name,
            UserId = userId
        };

        _db.Playlists.Add(playlist);
        await _db.SaveChangesAsync();

        return new PlaylistMutationResult<PlaylistCreatedView>(
            PlaylistMutationStatus.Success,
            new PlaylistCreatedView(playlist.Id, playlist.Name, playlist.CreatedAt));
    }

    public async Task<PlaylistMutationResult<PlaylistTrackView>> AddTrackAsync(int userId, int playlistId, AddTrackRequest request)
    {
        var playlist = await _db.Playlists
            .SingleOrDefaultAsync(p => p.Id == playlistId && p.UserId == userId);

        if (playlist is null)
        {
            return new PlaylistMutationResult<PlaylistTrackView>(
                PlaylistMutationStatus.NotFound,
                ErrorMessage: "Playlist not found.");
        }

        var source = request.Source?.Trim().ToLowerInvariant() ?? string.Empty;
        if (!AllowedSources.Contains(source))
        {
            return new PlaylistMutationResult<PlaylistTrackView>(
                PlaylistMutationStatus.BadRequest,
                ErrorMessage: "Source must be audius, youtube, soundcloud or jamendo.");
        }

        var externalId = request.ExternalId?.Trim() ?? string.Empty;
        var title = request.Title?.Trim() ?? string.Empty;
        var artist = request.Artist?.Trim() ?? string.Empty;

        if (string.IsNullOrWhiteSpace(externalId) || string.IsNullOrWhiteSpace(title))
        {
            return new PlaylistMutationResult<PlaylistTrackView>(
                PlaylistMutationStatus.BadRequest,
                ErrorMessage: "ExternalId and Title are required.");
        }

        var alreadyExists = await _db.PlaylistTracks.AnyAsync(t =>
            t.PlaylistId == playlistId &&
            t.Source == source &&
            t.ExternalId == externalId);

        if (alreadyExists)
        {
            return new PlaylistMutationResult<PlaylistTrackView>(
                PlaylistMutationStatus.Conflict,
                ErrorMessage: "Track is already in this playlist.");
        }

        var track = new PlaylistTrack
        {
            PlaylistId = playlistId,
            Source = source,
            ExternalId = externalId,
            Title = title,
            Artist = artist,
            ArtworkUrl = request.ArtworkUrl,
            DurationMs = request.DurationMs
        };

        _db.PlaylistTracks.Add(track);

        try
        {
            await _db.SaveChangesAsync();
        }
        catch (DbUpdateException ex) when (ex.IsUniqueConstraintViolation())
        {
            return new PlaylistMutationResult<PlaylistTrackView>(
                PlaylistMutationStatus.Conflict,
                ErrorMessage: "Track is already in this playlist.");
        }

        return new PlaylistMutationResult<PlaylistTrackView>(
            PlaylistMutationStatus.Success,
            new PlaylistTrackView(
                track.Id,
                track.Source,
                track.ExternalId,
                track.Title,
                track.Artist,
                track.ArtworkUrl,
                track.DurationMs,
                track.AddedAt));
    }

    public async Task<bool> RemoveTrackAsync(int userId, int playlistId, int trackId)
    {
        var track = await _db.PlaylistTracks
            .SingleOrDefaultAsync(t =>
                t.Id == trackId &&
                t.PlaylistId == playlistId &&
                t.Playlist.UserId == userId);

        if (track is null)
            return false;

        _db.PlaylistTracks.Remove(track);
        await _db.SaveChangesAsync();
        return true;
    }

    public async Task<bool> DeletePlaylistAsync(int userId, int playlistId)
    {
        var playlist = await _db.Playlists
            .SingleOrDefaultAsync(p => p.Id == playlistId && p.UserId == userId);

        if (playlist is null)
            return false;

        _db.Playlists.Remove(playlist);
        await _db.SaveChangesAsync();
        return true;
    }
}
