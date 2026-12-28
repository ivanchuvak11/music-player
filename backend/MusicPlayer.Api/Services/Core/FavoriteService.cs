using Microsoft.EntityFrameworkCore;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Favorites;
using MusicPlayer.Api.Models;

namespace MusicPlayer.Api.Services;

public sealed record FavoriteTrackView(
    int Id,
    string Source,
    string ExternalId,
    string Title,
    string Artist,
    string? ArtworkUrl,
    long? DurationMs,
    DateTime CreatedAt);

public class FavoriteService
{
    private static readonly HashSet<string> AllowedSources = new(StringComparer.OrdinalIgnoreCase)
    {
        "audius",
        "youtube",
        "soundcloud",
        "jamendo"
    };

    private readonly AppDbContext _db;

    public FavoriteService(AppDbContext db)
    {
        _db = db;
    }

    public async Task<PagedResult<FavoriteTrackView>> GetFavoriteTracksAsync(int userId, int? limit, int? offset)
    {
        var effectiveOffset = Math.Max(0, offset ?? 0);
        var effectiveLimit = Math.Clamp(limit ?? 500, 1, 500);

        var baseQuery = _db.FavoriteTracks
            .AsNoTracking()
            .Where(f => f.UserId == userId);

        var totalCount = await baseQuery.CountAsync();
        var tracks = await baseQuery
            .OrderByDescending(f => f.CreatedAt)
            .Skip(effectiveOffset)
            .Take(effectiveLimit)
            .Select(f => new FavoriteTrackView(
                f.Id,
                f.Source,
                f.ExternalId,
                f.Title,
                f.Artist,
                f.ArtworkUrl,
                f.DurationMs,
                f.CreatedAt))
            .ToListAsync();

        return new PagedResult<FavoriteTrackView>(tracks, totalCount);
    }

    public async Task<PlaylistMutationResult<FavoriteTrackView>> AddFavoriteTrackAsync(int userId, AddFavoriteTrackRequest request)
    {
        var source = request.Source?.Trim().ToLowerInvariant() ?? string.Empty;
        var externalId = request.ExternalId?.Trim() ?? string.Empty;
        var title = request.Title?.Trim() ?? string.Empty;
        var artist = request.Artist?.Trim() ?? string.Empty;

        if (!AllowedSources.Contains(source))
        {
            return new PlaylistMutationResult<FavoriteTrackView>(
                PlaylistMutationStatus.BadRequest,
                ErrorMessage: "Source must be audius, youtube, soundcloud or jamendo.");
        }

        if (string.IsNullOrWhiteSpace(externalId) || string.IsNullOrWhiteSpace(title))
        {
            return new PlaylistMutationResult<FavoriteTrackView>(
                PlaylistMutationStatus.BadRequest,
                ErrorMessage: "ExternalId and Title are required.");
        }

        var alreadyExists = await _db.FavoriteTracks.AnyAsync(f =>
            f.UserId == userId &&
            f.Source == source &&
            f.ExternalId == externalId);

        if (alreadyExists)
        {
            return new PlaylistMutationResult<FavoriteTrackView>(
                PlaylistMutationStatus.Conflict,
                ErrorMessage: "Track is already in favorites.");
        }

        var favorite = new FavoriteTrack
        {
            UserId = userId,
            Source = source,
            ExternalId = externalId,
            Title = title,
            Artist = artist,
            ArtworkUrl = request.ArtworkUrl,
            DurationMs = request.DurationMs
        };

        _db.FavoriteTracks.Add(favorite);

        try
        {
            await _db.SaveChangesAsync();
        }
        catch (DbUpdateException ex) when (ex.IsUniqueConstraintViolation())
        {
            return new PlaylistMutationResult<FavoriteTrackView>(
                PlaylistMutationStatus.Conflict,
                ErrorMessage: "Track is already in favorites.");
        }

        return new PlaylistMutationResult<FavoriteTrackView>(
            PlaylistMutationStatus.Success,
            new FavoriteTrackView(
                favorite.Id,
                favorite.Source,
                favorite.ExternalId,
                favorite.Title,
                favorite.Artist,
                favorite.ArtworkUrl,
                favorite.DurationMs,
                favorite.CreatedAt));
    }

    public async Task<bool> RemoveFavoriteTrackAsync(int userId, int favoriteId)
    {
        var favorite = await _db.FavoriteTracks
            .SingleOrDefaultAsync(f => f.Id == favoriteId && f.UserId == userId);

        if (favorite is null)
            return false;

        _db.FavoriteTracks.Remove(favorite);
        await _db.SaveChangesAsync();
        return true;
    }
}
