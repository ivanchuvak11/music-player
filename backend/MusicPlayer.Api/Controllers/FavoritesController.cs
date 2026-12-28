using System.Security.Claims;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.DependencyInjection;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Favorites;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Controllers;

[ApiController]
[Route("api/favorites")]
[Authorize]
public class FavoritesController : ControllerBase
{
    private readonly FavoriteService _favoriteService;

    [ActivatorUtilitiesConstructor]
    public FavoritesController(FavoriteService favoriteService)
    {
        _favoriteService = favoriteService;
    }

    public FavoritesController(AppDbContext db) : this(new FavoriteService(db))
    {
    }

    private int? GetCurrentUserId()
    {
        var value = User.FindFirstValue(ClaimTypes.NameIdentifier);
        return int.TryParse(value, out var userId) ? userId : null;
    }

    // GET /api/favorites/tracks
    [HttpGet("tracks")]
    public async Task<IActionResult> GetFavoriteTracks(
        [FromQuery] int? limit = null,
        [FromQuery] int? offset = null)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var result = await _favoriteService.GetFavoriteTracksAsync(userId.Value, limit, offset);
        if (Response is not null)
        {
            Response.Headers["X-Total-Count"] = result.TotalCount.ToString();
        }

        return Ok(result.Items.Select(f => new
        {
            f.Id,
            f.Source,
            f.ExternalId,
            f.Title,
            f.Artist,
            f.ArtworkUrl,
            f.DurationMs,
            f.CreatedAt
        }));
    }

    // POST /api/favorites/tracks
    [HttpPost("tracks")]
    public async Task<IActionResult> AddFavoriteTrack(AddFavoriteTrackRequest request)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var result = await _favoriteService.AddFavoriteTrackAsync(userId.Value, request);
        return result.Status switch
        {
            PlaylistMutationStatus.BadRequest => BadRequest(new { message = result.ErrorMessage }),
            PlaylistMutationStatus.Conflict => Conflict(new { message = result.ErrorMessage }),
            _ => Ok(new
            {
                result.Value!.Id,
                result.Value.Source,
                result.Value.ExternalId,
                result.Value.Title,
                result.Value.Artist,
                result.Value.ArtworkUrl,
                result.Value.DurationMs,
                result.Value.CreatedAt
            })
        };
    }

    // DELETE /api/favorites/tracks/5
    [HttpDelete("tracks/{id:int}")]
    public async Task<IActionResult> RemoveFavoriteTrack(int id)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var removed = await _favoriteService.RemoveFavoriteTrackAsync(userId.Value, id);
        return removed
            ? NoContent()
            : NotFound(new { message = "Favorite track not found." });
    }
}
