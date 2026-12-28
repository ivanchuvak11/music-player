using System.Security.Claims;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.DependencyInjection;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Playlists;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Controllers;

[ApiController]
[Route("api/[controller]")]
[Authorize]
public class PlaylistsController : ControllerBase
{
    private readonly PlaylistService _playlistService;

    [ActivatorUtilitiesConstructor]
    public PlaylistsController(PlaylistService playlistService)
    {
        _playlistService = playlistService;
    }

    public PlaylistsController(AppDbContext db) : this(new PlaylistService(db))
    {
    }

    private int? GetCurrentUserId()
    {
        var value = User.FindFirstValue(ClaimTypes.NameIdentifier);
        return int.TryParse(value, out var userId) ? userId : null;
    }

    // GET /api/playlists
    [HttpGet]
    public async Task<IActionResult> GetPlaylists(
        [FromQuery] int? limit = null,
        [FromQuery] int? offset = null)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var result = await _playlistService.GetPlaylistsAsync(userId.Value, limit, offset);
        if (Response is not null)
        {
            Response.Headers["X-Total-Count"] = result.TotalCount.ToString();
        }

        return Ok(result.Items.Select(p => new
        {
            p.Id,
            p.Name,
            p.CreatedAt,
            p.TrackCount
        }));
    }

    // GET /api/playlists/5
    [HttpGet("{id:int}")]
    public async Task<IActionResult> GetPlaylist(
        int id,
        [FromQuery] int? trackLimit = null,
        [FromQuery] int? trackOffset = null)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var detail = await _playlistService.GetPlaylistAsync(userId.Value, id, trackLimit, trackOffset);
        if (detail is null)
            return NotFound(new { message = "Playlist not found." });

        if (Response is not null)
        {
            Response.Headers["X-Total-Count"] = detail.TotalTracks.ToString();
        }

        return Ok(new
        {
            detail.Id,
            detail.Name,
            detail.CreatedAt,
            Tracks = detail.Tracks.Select(t => new
            {
                t.Id,
                t.Source,
                t.ExternalId,
                t.Title,
                t.Artist,
                t.ArtworkUrl,
                t.DurationMs,
                t.AddedAt
            })
        });
    }

    // POST /api/playlists
    [HttpPost]
    public async Task<IActionResult> CreatePlaylist(CreatePlaylistRequest request)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var result = await _playlistService.CreatePlaylistAsync(userId.Value, request);
        if (result.Status == PlaylistMutationStatus.BadRequest)
            return BadRequest(new { message = result.ErrorMessage });

        var playlist = result.Value!;
        return CreatedAtAction(
            nameof(GetPlaylist),
            new { id = playlist.Id },
            new
            {
                playlist.Id,
                playlist.Name,
                playlist.CreatedAt
            });
    }

    // POST /api/playlists/5/tracks
    [HttpPost("{id:int}/tracks")]
    public async Task<IActionResult> AddTrack(int id, AddTrackRequest request)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var result = await _playlistService.AddTrackAsync(userId.Value, id, request);
        return result.Status switch
        {
            PlaylistMutationStatus.NotFound => NotFound(new { message = result.ErrorMessage }),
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
                result.Value.AddedAt
            })
        };
    }

    // DELETE /api/playlists/5/tracks/10
    [HttpDelete("{playlistId:int}/tracks/{trackId:int}")]
    public async Task<IActionResult> RemoveTrack(int playlistId, int trackId)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var removed = await _playlistService.RemoveTrackAsync(userId.Value, playlistId, trackId);
        return removed
            ? NoContent()
            : NotFound(new { message = "Track not found." });
    }

    // DELETE /api/playlists/5
    [HttpDelete("{id:int}")]
    public async Task<IActionResult> DeletePlaylist(int id)
    {
        var userId = GetCurrentUserId();
        if (userId is null)
            return Unauthorized();

        var deleted = await _playlistService.DeletePlaylistAsync(userId.Value, id);
        return deleted
            ? NoContent()
            : NotFound(new { message = "Playlist not found." });
    }
}
