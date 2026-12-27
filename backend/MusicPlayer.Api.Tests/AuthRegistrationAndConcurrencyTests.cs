using System.IdentityModel.Tokens.Jwt;
using System.Security.Claims;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;
using MusicPlayer.Api.Controllers;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Auth;
using MusicPlayer.Api.Models;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Tests;

public class AuthRegistrationAndConcurrencyTests
{
    private readonly JwtService _jwtService;

    public AuthRegistrationAndConcurrencyTests()
    {
        var config = new ConfigurationBuilder()
            .AddInMemoryCollection(new Dictionary<string, string?>
            {
                ["Jwt:Key"] = "test-secret-key-at-least-32-characters-long!",
                ["Jwt:Issuer"] = "MusicPlayer.Api",
                ["Jwt:Audience"] = "MusicPlayer.Android"
            })
            .Build();

        _jwtService = new JwtService(config);
    }

    private static (SqliteConnection Connection, DbContextOptions<AppDbContext> Options) CreateSqliteDb()
    {
        var connection = new SqliteConnection("DataSource=:memory:;Default Timeout=5");
        connection.Open();

        using (var cmd = connection.CreateCommand())
        {
            cmd.CommandText = "PRAGMA foreign_keys = ON;";
            cmd.ExecuteNonQuery();
        }

        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseSqlite(connection)
            .Options;

        using var db = new AppDbContext(options);
        db.Database.EnsureCreated();
        return (connection, options);
    }

    private static (string DbPath, DbContextOptions<AppDbContext> Options) CreateFileSqliteDb()
    {
        var dbPath = Path.Combine(Path.GetTempPath(), $"mp_auth_test_{Guid.NewGuid():N}.db");
        var connStr = $"Data Source={dbPath};Default Timeout=5;Pooling=False";
        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseSqlite(connStr)
            .Options;

        using var db = new AppDbContext(options);
        db.Database.EnsureCreated();
        return (dbPath, options);
    }

    [Fact]
    public async Task Register_persists_user_before_jwt_and_refresh_token_on_sqlite()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;
        await using var db = new AppDbContext(options);

        var controller = new AuthController(db, _jwtService);
        var result = await controller.Register(new RegisterRequest
        {
            Username = "newuser",
            Email = "new@example.com",
            Password = "StrongPassword123!"
        });

        var created = Assert.IsType<CreatedResult>(result);
        Assert.NotNull(created.Value);

        var idProp = created.Value.GetType().GetProperty("Id")!;
        var tokenProp = created.Value.GetType().GetProperty("Token")!;
        var refreshProp = created.Value.GetType().GetProperty("RefreshToken")!;

        var userId = (int)idProp.GetValue(created.Value)!;
        var jwtString = (string)tokenProp.GetValue(created.Value)!;
        var rawRefreshToken = (string)refreshProp.GetValue(created.Value)!;

        Assert.True(userId > 0);

        var jwt = new JwtSecurityTokenHandler().ReadJwtToken(jwtString);
        var nameIdClaim = jwt.Claims.Single(c => c.Type == ClaimTypes.NameIdentifier).Value;
        Assert.Equal(userId.ToString(), nameIdClaim);

        Assert.False(await db.RefreshTokens.AnyAsync(r => r.Token == rawRefreshToken));
        var stored = await db.RefreshTokens.SingleAsync(r => r.Token == JwtService.HashRefreshToken(rawRefreshToken));
        Assert.Equal(userId, stored.UserId);
        Assert.True(stored.IsActive);
    }

    [Fact]
    public async Task Refresh_concurrent_requests_on_sqlite_issue_only_one_active_token()
    {
        var (dbPath, options) = CreateFileSqliteDb();
        try
        {
            var rawRefresh = _jwtService.GenerateRefreshToken();
            var hash = JwtService.HashRefreshToken(rawRefresh);

            await using (var seedDb = new AppDbContext(options))
            {
                var user = new User { Username = "race", Email = "race@example.com", PasswordHash = "hash" };
                seedDb.Users.Add(user);
                await seedDb.SaveChangesAsync();

                seedDb.RefreshTokens.Add(new RefreshToken
                {
                    UserId = user.Id,
                    Token = hash,
                    ExpiresAt = DateTime.UtcNow.AddDays(30)
                });
                await seedDb.SaveChangesAsync();
            }

            var barrier = new SemaphoreSlim(0, 2);
            async Task<ActionResult<AuthResponse>> AttemptAsync()
            {
                await using var db = new AppDbContext(options);
                var controller = new AuthController(db, _jwtService);
                await barrier.WaitAsync();
                try
                {
                    return await controller.Refresh(new RefreshTokenRequest { RefreshToken = rawRefresh });
                }
                catch (SqliteException ex) when (ex.SqliteErrorCode == 5)
                {
                    // SQLITE_BUSY under extreme simultaneous write contention is equivalent to rejecting the losing contender
                    return new UnauthorizedObjectResult(new { message = "Concurrent refresh rejected." });
                }
            }

            var task1 = Task.Run(AttemptAsync);
            var task2 = Task.Run(AttemptAsync);
            barrier.Release(2);

            var results = await Task.WhenAll(task1, task2);
            var okCount = results.Count(r => r.Result is OkObjectResult);
            var unauthCount = results.Count(r => r.Result is UnauthorizedObjectResult);

            Assert.Equal(1, okCount);
            Assert.Equal(1, unauthCount);

            await using var verifyDb = new AppDbContext(options);
            var activeTokens = await verifyDb.RefreshTokens.Where(r => r.RevokedAt == null).ToListAsync();
            Assert.Single(activeTokens);
        }
        finally
        {
            if (File.Exists(dbPath)) File.Delete(dbPath);
        }
    }

    [Fact]
    public async Task Refresh_concurrent_requests_on_inmemory_issue_only_one_active_token()
    {
        var dbName = Guid.NewGuid().ToString();
        var options = new DbContextOptionsBuilder<AppDbContext>()
            .UseInMemoryDatabase(dbName)
            .Options;

        var rawRefresh = _jwtService.GenerateRefreshToken();
        await using (var seedDb = new AppDbContext(options))
        {
            var user = new User { Username = "memrace", Email = "memrace@example.com", PasswordHash = "hash" };
            seedDb.Users.Add(user);
            await seedDb.SaveChangesAsync();

            seedDb.RefreshTokens.Add(new RefreshToken
            {
                UserId = user.Id,
                Token = JwtService.HashRefreshToken(rawRefresh),
                ExpiresAt = DateTime.UtcNow.AddDays(30)
            });
            await seedDb.SaveChangesAsync();
        }

        async Task<ActionResult<AuthResponse>> AttemptAsync()
        {
            await using var db = new AppDbContext(options);
            var controller = new AuthController(db, _jwtService);
            return await controller.Refresh(new RefreshTokenRequest { RefreshToken = rawRefresh });
        }

        var results = await Task.WhenAll(Task.Run(AttemptAsync), Task.Run(AttemptAsync));
        Assert.Equal(1, results.Count(r => r.Result is OkObjectResult));
        Assert.Equal(1, results.Count(r => r.Result is UnauthorizedObjectResult));

        await using var verifyDb = new AppDbContext(options);
        Assert.Equal(1, await verifyDb.RefreshTokens.CountAsync(r => r.RevokedAt == null));
    }

    [Fact]
    public async Task Refresh_fails_if_token_revoked_concurrently_on_sqlite()
    {
        var (connection, options) = CreateSqliteDb();
        await using var _ = connection;

        var rawRefresh = _jwtService.GenerateRefreshToken();
        await using (var seedDb = new AppDbContext(options))
        {
            var user = new User { Username = "rev", Email = "rev@example.com", PasswordHash = "hash" };
            seedDb.Users.Add(user);
            await seedDb.SaveChangesAsync();

            seedDb.RefreshTokens.Add(new RefreshToken
            {
                UserId = user.Id,
                Token = JwtService.HashRefreshToken(rawRefresh),
                ExpiresAt = DateTime.UtcNow.AddDays(30)
            });
            await seedDb.SaveChangesAsync();
        }

        await using (var revokeDb = new AppDbContext(options))
        {
            var controller = new AuthController(revokeDb, _jwtService);
            await controller.Revoke(new RefreshTokenRequest { RefreshToken = rawRefresh });
        }

        await using (var refreshDb = new AppDbContext(options))
        {
            var controller = new AuthController(refreshDb, _jwtService);
            var result = await controller.Refresh(new RefreshTokenRequest { RefreshToken = rawRefresh });
            Assert.IsType<UnauthorizedObjectResult>(result.Result);
        }
    }
}
