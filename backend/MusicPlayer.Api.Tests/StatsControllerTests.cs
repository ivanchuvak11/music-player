using System.Reflection;
using System.Security.Claims;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;
using MusicPlayer.Api.Controllers;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Stats;
using MusicPlayer.Api.Models;

namespace MusicPlayer.Api.Tests;

public class StatsControllerTests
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

    private static StatsController CreateAdminController(AppDbContext db, string email = "admin@example.com")
    {
        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["Stats:AdminEmails"] = "admin@example.com"
            })
            .Build();

        var controller = new StatsController(db, config)
        {
            ControllerContext = new ControllerContext
            {
                HttpContext = new DefaultHttpContext
                {
                    User = new ClaimsPrincipal(new ClaimsIdentity(new[]
                    {
                        new Claim(ClaimTypes.Email, email)
                    }, "TestAuth"))
                }
            }
        };
        return controller;
    }

    [Fact]
    public async Task GetSystemReport_returns_forbid_when_admin_emails_not_configured()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var controller = new StatsController(db)
        {
            ControllerContext = new ControllerContext
            {
                HttpContext = new DefaultHttpContext
                {
                    User = new ClaimsPrincipal(new ClaimsIdentity(new[]
                    {
                        new Claim(ClaimTypes.Email, "user@example.com")
                    }, "TestAuth"))
                }
            }
        };

        var result = await controller.GetSystemReport("week");
        Assert.IsType<ForbidResult>(result);
    }

    [Fact]
    public async Task GetSystemReport_returns_forbid_for_non_admin_user()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var controller = CreateAdminController(db, email: "regular@example.com");
        var result = await controller.GetSystemReport("week");
        Assert.IsType<ForbidResult>(result);
    }

    [Fact]
    public void GetSystemReport_has_authorize_attribute_and_no_allow_anonymous()
    {
        var method = typeof(StatsController).GetMethod(nameof(StatsController.GetSystemReport));
        Assert.NotNull(method);
        Assert.NotNull(method.GetCustomAttribute<AuthorizeAttribute>());
        Assert.Null(method.GetCustomAttribute<AllowAnonymousAttribute>());
    }

    [Fact]
    public async Task GetSystemReport_source_distribution_includes_both_playlist_and_favorite_tracks()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var user = new User { Username = "stats", Email = "stats@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        var playlist = new Playlist { Name = "Private Mix", UserId = user.Id };
        db.Playlists.Add(playlist);
        await db.SaveChangesAsync();

        db.PlaylistTracks.Add(new PlaylistTrack
        {
            PlaylistId = playlist.Id,
            Source = "soundcloud",
            ExternalId = "sc-1",
            Title = "SC Track",
            Artist = "Artist SC"
        });

        for (var i = 1; i <= 9; i++)
        {
            db.FavoriteTracks.Add(new FavoriteTrack
            {
                UserId = user.Id,
                Source = "youtube",
                ExternalId = $"yt-{i}",
                Title = $"YT Track {i}",
                Artist = "Artist YT"
            });
        }

        await db.SaveChangesAsync();

        var controller = CreateAdminController(db);
        var result = await controller.GetSystemReport("week");

        var ok = Assert.IsType<OkObjectResult>(result);
        var report = Assert.IsType<SystemReportDto>(ok.Value);

        Assert.Equal(1, report.TotalPlaylistTracks);
        Assert.Equal(9, report.TotalFavoriteTracks);
        Assert.Equal(2, report.PlatformSourceDistribution.Count);

        var yt = report.PlatformSourceDistribution.Single(s => s.Source == "youtube");
        var sc = report.PlatformSourceDistribution.Single(s => s.Source == "soundcloud");

        Assert.Equal(9, yt.Count);
        Assert.Equal(90.0, yt.Percentage);
        Assert.Equal(1, sc.Count);
        Assert.Equal(10.0, sc.Percentage);
    }

    [Fact]
    public async Task GetSystemReport_handles_favorites_only_without_division_by_zero()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var user = new User { Username = "favonly", Email = "favonly@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        for (var i = 1; i <= 5; i++)
        {
            db.FavoriteTracks.Add(new FavoriteTrack
            {
                UserId = user.Id,
                Source = "youtube",
                ExternalId = $"yt-{i}",
                Title = $"YT Track {i}",
                Artist = "Artist"
            });
        }

        await db.SaveChangesAsync();

        var controller = CreateAdminController(db);
        var result = await controller.GetSystemReport("all");

        var ok = Assert.IsType<OkObjectResult>(result);
        var report = Assert.IsType<SystemReportDto>(ok.Value);

        var yt = Assert.Single(report.PlatformSourceDistribution);
        Assert.Equal("youtube", yt.Source);
        Assert.Equal(5, yt.Count);
        Assert.Equal(100.0, yt.Percentage);
    }

    [Fact]
    public async Task GetPublicOverview_does_not_expose_private_playlists_as_public()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var user = new User { Username = "priv", Email = "priv@example.com", PasswordHash = "hash" };
        db.Users.Add(user);
        await db.SaveChangesAsync();

        var playlist = new Playlist { Name = "Secret Playlist", UserId = user.Id };
        db.Playlists.Add(playlist);
        await db.SaveChangesAsync();

        db.PlaylistTracks.Add(new PlaylistTrack
        {
            PlaylistId = playlist.Id,
            Source = "soundcloud",
            ExternalId = "secret-1",
            Title = "Secret Song",
            Artist = "Secret Artist"
        });
        await db.SaveChangesAsync();

        var controller = new StatsController(db);
        var result = controller.GetPublicOverview();

        var ok = Assert.IsType<OkObjectResult>(result);
        var overview = Assert.IsType<PublicOverviewDto>(ok.Value);

        Assert.Equal(0, overview.TotalPublicPlaylistsCount);
        Assert.Equal(0, overview.TotalPublicTracksCount);
    }
}
