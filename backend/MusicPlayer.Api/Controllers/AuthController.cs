using System.Collections.Concurrent;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.RateLimiting;
using Microsoft.EntityFrameworkCore;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.DTOs.Auth;
using MusicPlayer.Api.Models;
using MusicPlayer.Api.Services;

namespace MusicPlayer.Api.Controllers;

[ApiController]
[Route("api/[controller]")]
[EnableRateLimiting("auth")]
public class AuthController : ControllerBase
{
    private static readonly ConcurrentDictionary<string, SemaphoreSlim> NonRelationalRefreshLocks = new();

    private readonly AppDbContext _db;
    private readonly JwtService _jwtService;
    private readonly PasswordHasher<User> _passwordHasher = new();

    public AuthController(
        AppDbContext db,
        JwtService jwtService)
    {
        _db = db;
        _jwtService = jwtService;
    }

    [HttpPost("register")]
    public async Task<IActionResult> Register(RegisterRequest request)
    {
        var username = request.Username?.Trim() ?? string.Empty;
        var email = request.Email?.Trim().ToLowerInvariant() ?? string.Empty;
        var password = request.Password ?? string.Empty;

        if (string.IsNullOrWhiteSpace(username) ||
            string.IsNullOrWhiteSpace(email) ||
            string.IsNullOrWhiteSpace(password))
        {
            return BadRequest(new
            {
                message = "Username, email and password are required."
            });
        }

        if (password.Length < 8)
        {
            return BadRequest(new
            {
                message = "Password must be at least 8 characters long."
            });
        }

        var alreadyExists = await _db.Users
            .AnyAsync(u => u.Email == email);

        if (alreadyExists)
        {
            return Conflict(new
            {
                message = "User with this email already exists."
            });
        }

        var user = new User
        {
            Username = username,
            Email = email
        };

        user.PasswordHash = _passwordHasher.HashPassword(
            user,
            password);

        await using var transaction = _db.Database.IsRelational()
            ? await _db.Database.BeginTransactionAsync()
            : null;

        _db.Users.Add(user);

        try
        {
            await _db.SaveChangesAsync();
        }
        catch (DbUpdateException ex) when (ex.IsUniqueConstraintViolation())
        {
            return Conflict(new
            {
                message = "User with this email already exists."
            });
        }

        var token = _jwtService.GenerateAccessToken(user);
        var refreshToken = _jwtService.GenerateRefreshToken();

        _db.RefreshTokens.Add(new RefreshToken
        {
            UserId = user.Id,
            Token = JwtService.HashRefreshToken(refreshToken),
            ExpiresAt = DateTime.UtcNow.AddDays(30)
        });

        await _db.SaveChangesAsync();

        if (transaction is not null)
        {
            await transaction.CommitAsync();
        }

        return Created(
            "/api/users/me",
            new
            {
                user.Id,
                user.Username,
                user.Email,
                user.CreatedAt,
                Token = token,
                AccessToken = token,
                RefreshToken = refreshToken,
                ExpiresIn = _jwtService.GetAccessTokenExpirationSeconds()
            });
    }

    [HttpPost("login")]
    public async Task<ActionResult<AuthResponse>> Login(LoginRequest request)
    {
        var email = request.Email?.Trim().ToLowerInvariant() ?? string.Empty;
        var password = request.Password ?? string.Empty;

        if (string.IsNullOrWhiteSpace(email) || string.IsNullOrWhiteSpace(password))
        {
            return Unauthorized(new
            {
                message = "Invalid email or password."
            });
        }

        var user = await _db.Users
            .SingleOrDefaultAsync(u => u.Email == email);

        if (user is null)
        {
            return Unauthorized(new
            {
                message = "Invalid email or password."
            });
        }

        var result = _passwordHasher.VerifyHashedPassword(
            user,
            user.PasswordHash,
            password);

        if (result == PasswordVerificationResult.Failed)
        {
            return Unauthorized(new
            {
                message = "Invalid email or password."
            });
        }

        var token = _jwtService.GenerateAccessToken(user);
        var refreshToken = _jwtService.GenerateRefreshToken();

        _db.RefreshTokens.Add(new RefreshToken
        {
            UserId = user.Id,
            Token = JwtService.HashRefreshToken(refreshToken),
            ExpiresAt = DateTime.UtcNow.AddDays(30)
        });

        await _db.SaveChangesAsync();

        return Ok(new AuthResponse
        {
            Token = token,
            RefreshToken = refreshToken,
            ExpiresIn = _jwtService.GetAccessTokenExpirationSeconds(),
            UserId = user.Id,
            Username = user.Username,
            Email = user.Email
        });
    }

    [HttpPost("refresh")]
    public async Task<ActionResult<AuthResponse>> Refresh(RefreshTokenRequest request)
    {
        if (request is null || string.IsNullOrWhiteSpace(request.RefreshToken))
        {
            return BadRequest(new
            {
                message = "Refresh token is required."
            });
        }

        var tokenString = request.RefreshToken.Trim();
        var tokenHash = JwtService.HashRefreshToken(tokenString);

        if (_db.Database.IsRelational())
        {
            await using var transaction = await _db.Database.BeginTransactionAsync();

            var storedToken = await _db.RefreshTokens
                .AsNoTracking()
                .Include(r => r.User)
                .SingleOrDefaultAsync(r => r.Token == tokenHash || r.Token == tokenString);

            if (storedToken is null || !storedToken.IsActive)
            {
                return Unauthorized(new
                {
                    message = "Invalid or expired refresh token."
                });
            }

            var now = DateTime.UtcNow;
            var updatedRows = await _db.RefreshTokens
                .Where(r => r.Id == storedToken.Id && r.RevokedAt == null && r.ExpiresAt > now)
                .ExecuteUpdateAsync(setters => setters.SetProperty(r => r.RevokedAt, now));

            if (updatedRows != 1)
            {
                return Unauthorized(new
                {
                    message = "Invalid or expired refresh token."
                });
            }

            var newAccessToken = _jwtService.GenerateAccessToken(storedToken.User);
            var newRefreshToken = _jwtService.GenerateRefreshToken();

            _db.RefreshTokens.Add(new RefreshToken
            {
                UserId = storedToken.UserId,
                Token = JwtService.HashRefreshToken(newRefreshToken),
                ExpiresAt = now.AddDays(30)
            });

            await _db.SaveChangesAsync();
            await transaction.CommitAsync();

            return Ok(new AuthResponse
            {
                Token = newAccessToken,
                RefreshToken = newRefreshToken,
                ExpiresIn = _jwtService.GetAccessTokenExpirationSeconds(),
                UserId = storedToken.User.Id,
                Username = storedToken.User.Username,
                Email = storedToken.User.Email
            });
        }

        var sem = NonRelationalRefreshLocks.GetOrAdd(tokenHash, _ => new SemaphoreSlim(1, 1));
        await sem.WaitAsync();
        try
        {
            var storedToken = await _db.RefreshTokens
                .Include(r => r.User)
                .SingleOrDefaultAsync(r => r.Token == tokenHash || r.Token == tokenString);

            if (storedToken is null || !storedToken.IsActive)
            {
                return Unauthorized(new
                {
                    message = "Invalid or expired refresh token."
                });
            }

            var now = DateTime.UtcNow;
            storedToken.RevokedAt = now;

            var newAccessToken = _jwtService.GenerateAccessToken(storedToken.User);
            var newRefreshToken = _jwtService.GenerateRefreshToken();

            _db.RefreshTokens.Add(new RefreshToken
            {
                UserId = storedToken.UserId,
                Token = JwtService.HashRefreshToken(newRefreshToken),
                ExpiresAt = now.AddDays(30)
            });

            await _db.SaveChangesAsync();

            return Ok(new AuthResponse
            {
                Token = newAccessToken,
                RefreshToken = newRefreshToken,
                ExpiresIn = _jwtService.GetAccessTokenExpirationSeconds(),
                UserId = storedToken.User.Id,
                Username = storedToken.User.Username,
                Email = storedToken.User.Email
            });
        }
        finally
        {
            sem.Release();
        }
    }

    [HttpPost("revoke")]
    public async Task<IActionResult> Revoke(RefreshTokenRequest request)
    {
        if (request is null || string.IsNullOrWhiteSpace(request.RefreshToken))
        {
            return BadRequest(new
            {
                message = "Refresh token is required."
            });
        }

        var tokenString = request.RefreshToken.Trim();
        var tokenHash = JwtService.HashRefreshToken(tokenString);

        if (_db.Database.IsRelational())
        {
            var now = DateTime.UtcNow;
            await _db.RefreshTokens
                .Where(r => (r.Token == tokenHash || r.Token == tokenString) && r.RevokedAt == null)
                .ExecuteUpdateAsync(setters => setters.SetProperty(r => r.RevokedAt, now));
        }
        else
        {
            var sem = NonRelationalRefreshLocks.GetOrAdd(tokenHash, _ => new SemaphoreSlim(1, 1));
            await sem.WaitAsync();
            try
            {
                var storedToken = await _db.RefreshTokens
                    .SingleOrDefaultAsync(r => r.Token == tokenHash || r.Token == tokenString);

                if (storedToken is not null && storedToken.IsActive)
                {
                    storedToken.RevokedAt = DateTime.UtcNow;
                    await _db.SaveChangesAsync();
                }
            }
            finally
            {
                sem.Release();
            }
        }

        return Ok(new
        {
            message = "Token revoked successfully."
        });
    }
}
