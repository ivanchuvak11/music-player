using System.Net;
using System.Text;
using Microsoft.AspNetCore.HttpOverrides;
using Microsoft.AspNetCore.Identity;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.Models;

namespace MusicPlayer.Api.Infrastructure;

public static class StartupSecurity
{
    public const string KnownInsecureDefaultJwtKey = "local-development-secret-key-for-music-player-api-2026";
    public const string DemoUserEmail = "ivan@example.com";

    public static void ValidateJwtKey(string? jwtKey, IHostEnvironment environment)
    {
        if (string.IsNullOrWhiteSpace(jwtKey))
        {
            throw new InvalidOperationException("JWT Key is not configured.");
        }

        if (environment.IsDevelopment())
        {
            return;
        }

        if (Encoding.UTF8.GetByteCount(jwtKey) < 32)
        {
            throw new InvalidOperationException("JWT Key must be at least 32 bytes in non-Development environments.");
        }

        if (string.Equals(jwtKey, KnownInsecureDefaultJwtKey, StringComparison.Ordinal))
        {
            throw new InvalidOperationException("Default development JWT Key cannot be used in non-Development environments.");
        }
    }

    public static void SeedDemoUserIfDevelopment(
        AppDbContext db,
        IHostEnvironment environment,
        ILogger logger)
    {
        if (!environment.IsDevelopment())
        {
            return;
        }

        try
        {
            db.Database.EnsureCreated();

            if (!db.Users.Any(u => u.Email == DemoUserEmail))
            {
                var hasher = new PasswordHasher<User>();
                var demoUser = new User
                {
                    Username = "ivan",
                    Email = DemoUserEmail,
                    CreatedAt = DateTime.UtcNow
                };
                demoUser.PasswordHash = hasher.HashPassword(demoUser, "Test12345");
                db.Users.Add(demoUser);
                db.SaveChanges();
            }
        }
        catch (Exception ex)
        {
            logger.LogWarning(ex, "Database auto-creation or seeding skipped: {Message}", ex.Message);
        }
    }

    public static void ConfigureForwardedHeaders(
        ForwardedHeadersOptions options,
        IConfiguration configuration)
    {
        options.ForwardedHeaders = ForwardedHeaders.XForwardedFor | ForwardedHeaders.XForwardedProto;
        options.ForwardLimit = 1;

        var configuredProxies = configuration["ForwardedHeaders:KnownProxies"];
        var configuredNetworks = configuration["ForwardedHeaders:KnownNetworks"];
        var hasExplicitConfig = !string.IsNullOrWhiteSpace(configuredProxies) ||
                                !string.IsNullOrWhiteSpace(configuredNetworks);

        if (!string.IsNullOrWhiteSpace(configuredProxies))
        {
            foreach (var raw in configuredProxies.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                if (IPAddress.TryParse(raw, out var ip))
                {
                    options.KnownProxies.Add(ip);
                }
            }
        }

        if (!string.IsNullOrWhiteSpace(configuredNetworks))
        {
            foreach (var raw in configuredNetworks.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                if (TryParseCidr(raw, out var network))
                {
                    options.KnownNetworks.Add(network);
                }
            }
        }

        var trustPrivateNetworks = configuration.GetValue("ForwardedHeaders:TrustPrivateNetworks", true);
        if (!hasExplicitConfig && trustPrivateNetworks)
        {
            options.KnownNetworks.Add(new Microsoft.AspNetCore.HttpOverrides.IPNetwork(IPAddress.Parse("10.0.0.0"), 8));
            options.KnownNetworks.Add(new Microsoft.AspNetCore.HttpOverrides.IPNetwork(IPAddress.Parse("172.16.0.0"), 12));
            options.KnownNetworks.Add(new Microsoft.AspNetCore.HttpOverrides.IPNetwork(IPAddress.Parse("192.168.0.0"), 16));
        }
    }

    private static bool TryParseCidr(
        string value,
        out Microsoft.AspNetCore.HttpOverrides.IPNetwork network)
    {
        network = null!;
        var parts = value.Split('/', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        if (parts.Length != 2)
        {
            return false;
        }

        if (!IPAddress.TryParse(parts[0], out var prefix) || !int.TryParse(parts[1], out var prefixLength))
        {
            return false;
        }

        var maxPrefix = prefix.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork ? 32 : 128;
        if (prefixLength < 0 || prefixLength > maxPrefix)
        {
            return false;
        }

        network = new Microsoft.AspNetCore.HttpOverrides.IPNetwork(prefix, prefixLength);
        return true;
    }
}
