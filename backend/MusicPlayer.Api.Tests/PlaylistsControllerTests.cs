using System.Security.Claims;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using MusicPlayer.Api.Controllers;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Playlists;
using MusicPlayer.Api.Models;

namespace MusicPlayer.Api.Tests;

public class PlaylistsControllerTests
{
    private static (SqliteConnection Connection, DbContextOptions<AppDbContext> Options) CreateSqliteDb()
    {
        var connection = new SqliteConnection("DataSource=:memory:");
        connection.Open();

        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseSqlite(connection)
            .Options;

        using var db = new AppDbContext(options);
        db.Database.EnsureCreated();
        return (connection, options);
    }

    private static PlaylistsController CreateControllerForUser(AppDbContext db, int userId)
    {
        return new PlaylistsController(db)
        {
            ControllerContext = new ControllerContext
            {
                HttpContext = new DefaultHttpContext
                {
                    User = new ClaimsPrincipal(new ClaimsIdentity(new[]
                    {
                        new Claim(ClaimTypes.NameIdentifier, userId.ToString())
                    }, "TestAuth"))
                }
            }
        };
    }

    [Fact]
    public async Task Owner_can_create_fetch_add_and_remove_tracks()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var user = new User { Username = "owner", Email = "owner@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        var controller = CreateControllerForUser(db, user.Id);

        var createResult = await controller.CreatePlaylist(new CreatePlaylistRequest { Name = "Road Trip" });
        var created = Assert.IsType<CreatedAtActionResult>(createResult);
        var playlistId = Assert.Single(await db.Playlists.ToListAsync()).Id;
        Assert.NotNull(created.Value);

        var addResult = await controller.AddTrack(playlistId, new AddTrackRequest
        {
            Source = "youtube",
            ExternalId = "dQw4w9WgXcQ",
            Title = "Test Track",
            Artist = "Test Artist",
            DurationMs = 212000
        });
        Assert.IsType<OkObjectResult>(addResult);

        var listResult = await controller.GetPlaylists();
        Assert.IsType<OkObjectResult>(listResult);
        Assert.Equal("1", controller.Response.Headers["X-Total-Count"].ToString());

        var trackId = Assert.Single(await db.PlaylistTracks.ToListAsync()).Id;
        var getResult = await controller.GetPlaylist(playlistId);
        Assert.IsType<OkObjectResult>(getResult);

        var removeTrackResult = await controller.RemoveTrack(playlistId, trackId);
        Assert.IsType<NoContentResult>(removeTrackResult);
        Assert.Empty(await db.PlaylistTracks.ToListAsync());
    }

    [Fact]
    public async Task Another_user_cannot_read_modify_or_delete_someone_elses_playlist()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var userA = new User { Username = "userA", Email = "a@example.com", PasswordHash = "hash" };
        var userB = new User { Username = "userB", Email = "b@example.com", PasswordHash = "hash" };
        db.Users.AddRange(userA, userB);
        await db.SaveChangesAsync();

        var playlistA = new Playlist { Name = "Private A", UserId = userA.Id };
        db.Playlists.Add(playlistA);
        await db.SaveChangesAsync();

        var trackA = new PlaylistTrack
        {
            PlaylistId = playlistA.Id,
            Source = "soundcloud",
            ExternalId = "sc-123",
            Title = "Song A",
            Artist = "Artist A"
        };
        db.PlaylistTracks.Add(trackA);
        await db.SaveChangesAsync();

        var controllerB = CreateControllerForUser(db, userB.Id);

        Assert.IsType<NotFoundObjectResult>(await controllerB.GetPlaylist(playlistA.Id));
        Assert.IsType<NotFoundObjectResult>(await controllerB.AddTrack(playlistA.Id, new AddTrackRequest
        {
            Source = "youtube",
            ExternalId = "evil1234567",
            Title = "Injected",
            Artist = "Attacker"
        }));
        Assert.IsType<NotFoundObjectResult>(await controllerB.RemoveTrack(playlistA.Id, trackA.Id));
        Assert.IsType<NotFoundObjectResult>(await controllerB.DeletePlaylist(playlistA.Id));

        Assert.True(await db.Playlists.AnyAsync(p => p.Id == playlistA.Id));
        Assert.Single(await db.PlaylistTracks.Where(t => t.PlaylistId == playlistA.Id).ToListAsync());
    }
}
