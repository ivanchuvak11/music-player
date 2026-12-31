using System.Text;
using System.Security.Claims;
using System.Threading.RateLimiting;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.HttpOverrides;
using Microsoft.AspNetCore.RateLimiting;
using Microsoft.EntityFrameworkCore;
using Microsoft.IdentityModel.Tokens;
using MusicPlayer.Api.Data;
using MusicPlayer.Api.Infrastructure;
using MusicPlayer.Api.Services;
using MusicPlayer.Api.Services.Charts;

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddEndpointsApiExplorer();
builder.Services.AddProblemDetails();
builder.Services.AddExceptionHandler<ApiExceptionHandler>();

builder.Services.AddDbContext<AppDbContext>(options =>
{
    var conn = builder.Configuration.GetConnectionString("DefaultConnection") ?? "";
    if (conn.StartsWith("Data Source=", StringComparison.OrdinalIgnoreCase) || conn.EndsWith(".db", StringComparison.OrdinalIgnoreCase))
    {
        options.UseSqlite(conn);
    }
    else
    {
        options.UseNpgsql(conn);
    }
});

builder.Services.AddControllers();
builder.Services.AddCors(options =>
{
    options.AddDefaultPolicy(policy =>
    {
        policy.AllowAnyOrigin()
              .AllowAnyHeader()
              .AllowAnyMethod();
    });
});

var jwtKey = builder.Configuration["Jwt:Key"];
StartupSecurity.ValidateJwtKey(jwtKey, builder.Environment);

var jwtIssuer = builder.Configuration["Jwt:Issuer"]
    ?? throw new InvalidOperationException("JWT Issuer is not configured.");

var jwtAudience = builder.Configuration["Jwt:Audience"]
    ?? throw new InvalidOperationException("JWT Audience is not configured.");

builder.Services.Configure<ForwardedHeadersOptions>(options =>
    StartupSecurity.ConfigureForwardedHeaders(options, builder.Configuration));

builder.Services
    .AddAuthentication(JwtBearerDefaults.AuthenticationScheme)
    .AddJwtBearer(options =>
    {
        options.TokenValidationParameters = new TokenValidationParameters
        {
            ValidateIssuer = true,
            ValidateAudience = true,
            ValidateLifetime = true,
            ValidateIssuerSigningKey = true,

            ValidIssuer = jwtIssuer,
            ValidAudience = jwtAudience,
            IssuerSigningKey = new SymmetricSecurityKey(
                Encoding.UTF8.GetBytes(jwtKey!)),

            ClockSkew = TimeSpan.Zero
        };
    });

builder.Services.AddHttpClient<RadioBrowserService>(client =>
{
    client.BaseAddress =
        new Uri("https://de1.api.radio-browser.info/");

    client.DefaultRequestHeaders.UserAgent.ParseAdd(
        "MusicPlayerAndroid/1.0");
    client.Timeout = TimeSpan.FromSeconds(15);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient<AudiusService>(client =>
{
    client.BaseAddress = new Uri("https://api.audius.co/v1/");
    client.Timeout = TimeSpan.FromSeconds(15);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient<SoundCloudService>(client =>
{
    client.BaseAddress = new Uri("https://api-v2.soundcloud.com/");
    client.DefaultRequestHeaders.UserAgent.ParseAdd(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
    client.Timeout = TimeSpan.FromSeconds(20);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient("SoundCloudAuth", client =>
{
    client.DefaultRequestHeaders.UserAgent.ParseAdd(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
    client.Timeout = TimeSpan.FromSeconds(15);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient<JamendoService>(client =>
{
    client.BaseAddress = new Uri("https://api.jamendo.com/v3.0/");
    client.Timeout = TimeSpan.FromSeconds(15);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient<YouTubeService>(client =>
{
    client.Timeout = TimeSpan.FromSeconds(30);
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

builder.Services.AddHttpClient<CoverService>(client =>
{
    client.Timeout = TimeSpan.FromSeconds(10);
    client.DefaultRequestHeaders.UserAgent.ParseAdd("MusicPlayerAndroid/1.0");
}).ConfigurePrimaryHttpMessageHandler(UrlSafetyValidator.CreateSafeSocketsHttpHandler);

var redisConn = builder.Configuration.GetConnectionString("Redis") ?? "localhost:6379";
var useRedisCache = false;
var normalizedRedisConfig = redisConn;

if (Uri.TryCreate(redisConn, UriKind.Absolute, out var redisUri) &&
    (redisUri.Scheme.Equals("redis", StringComparison.OrdinalIgnoreCase) ||
     redisUri.Scheme.Equals("rediss", StringComparison.OrdinalIgnoreCase)))
{
    var hostPort = redisUri.IsDefaultPort ? $"{redisUri.Host}:6379" : $"{redisUri.Host}:{redisUri.Port}";
    var sslPart = redisUri.Scheme.Equals("rediss", StringComparison.OrdinalIgnoreCase) ? ",ssl=true" : "";
    var passwordPart = string.Empty;
    if (!string.IsNullOrEmpty(redisUri.UserInfo))
    {
        var colonIdx = redisUri.UserInfo.IndexOf(':');
        var rawPass = colonIdx >= 0 ? redisUri.UserInfo[(colonIdx + 1)..] : redisUri.UserInfo;
        if (!string.IsNullOrEmpty(rawPass))
        {
            passwordPart = $",password={Uri.UnescapeDataString(rawPass)}";
        }
    }
    normalizedRedisConfig = $"{hostPort}{passwordPart}{sslPart},abortConnect=false";
}
else if (!redisConn.Contains("abortConnect", StringComparison.OrdinalIgnoreCase))
{
    normalizedRedisConfig = $"{redisConn},abortConnect=false";
}

if (!builder.Environment.IsDevelopment())
{
    useRedisCache = !string.IsNullOrWhiteSpace(builder.Configuration.GetConnectionString("Redis"));
}
else
{
    try
    {
        var parsedHostPort = normalizedRedisConfig.Split(',')[0].Trim();
        var hostPart = parsedHostPort;
        var portPart = 6379;
        var lastColon = parsedHostPort.LastIndexOf(':');
        if (lastColon > 0 && int.TryParse(parsedHostPort[(lastColon + 1)..], out var parsedPort))
        {
            hostPart = parsedHostPort[..lastColon].Trim('[', ']');
            portPart = parsedPort;
        }
        using var tcp = new System.Net.Sockets.TcpClient();
        var connectTask = tcp.ConnectAsync(hostPart, portPart);
        if (connectTask.Wait(TimeSpan.FromMilliseconds(300)))
        {
            useRedisCache = tcp.Connected;
        }
    }
    catch
    {
        useRedisCache = false;
    }
}

if (useRedisCache)
{
    builder.Services.AddStackExchangeRedisCache(options =>
    {
        options.Configuration = normalizedRedisConfig;
        options.InstanceName = "MusicPlayer:";
    });
}
else
{
    builder.Services.AddDistributedMemoryCache();
}

builder.Services.AddAuthorization();
builder.Services.AddRateLimiter(options =>
{
    options.RejectionStatusCode = StatusCodes.Status429TooManyRequests;

    options.GlobalLimiter = PartitionedRateLimiter.Create<HttpContext, string>(context =>
        RateLimitPartition.GetFixedWindowLimiter(
            context.Connection.RemoteIpAddress?.ToString() ?? "unknown",
            _ => new FixedWindowRateLimiterOptions
            {
                PermitLimit = 300,
                Window = TimeSpan.FromMinutes(1),
                QueueLimit = 0,
                AutoReplenishment = true
            }));

    options.AddPolicy("auth", context =>
        RateLimitPartition.GetFixedWindowLimiter(
            context.Connection.RemoteIpAddress?.ToString() ?? "unknown",
            _ => new FixedWindowRateLimiterOptions
            {
                PermitLimit = 10,
                Window = TimeSpan.FromMinutes(1),
                QueueLimit = 0,
                AutoReplenishment = true
            }));

    options.AddPolicy("search", context =>
        RateLimitPartition.GetFixedWindowLimiter(
            context.User.FindFirstValue(ClaimTypes.NameIdentifier) ??
            context.Connection.RemoteIpAddress?.ToString() ??
            "unknown",
            _ => new FixedWindowRateLimiterOptions
            {
                PermitLimit = 60,
                Window = TimeSpan.FromMinutes(1),
                QueueLimit = 0,
                AutoReplenishment = true
            }));

    options.AddPolicy("stream", context =>
        RateLimitPartition.GetFixedWindowLimiter(
            context.User.FindFirstValue(ClaimTypes.NameIdentifier) ??
            context.Connection.RemoteIpAddress?.ToString() ??
            "unknown",
            _ => new FixedWindowRateLimiterOptions
            {
                PermitLimit = 120,
                Window = TimeSpan.FromMinutes(1),
                QueueLimit = 0,
                AutoReplenishment = true
            }));

    options.AddPolicy("covers", context =>
        RateLimitPartition.GetFixedWindowLimiter(
            context.User.FindFirstValue(ClaimTypes.NameIdentifier) ??
            context.Connection.RemoteIpAddress?.ToString() ??
            "unknown",
            _ => new FixedWindowRateLimiterOptions
            {
                PermitLimit = 60,
                Window = TimeSpan.FromMinutes(1),
                QueueLimit = 0,
                AutoReplenishment = true
            }));
});


builder.Services.Configure<ChartsOptions>(builder.Configuration.GetSection("Charts"));
builder.Services.AddSingleton<TimeProvider>(TimeProvider.System);
builder.Services.AddHttpClient(LicensedChartFeed.HttpClientName, client =>
{
    client.Timeout = TimeSpan.FromSeconds(12);
}).RemoveAllLoggers().ConfigurePrimaryHttpMessageHandler(() =>
{
    var handler = UrlSafetyValidator.CreateSafeSocketsHttpHandler();
    handler.AllowAutoRedirect = false;
    handler.UseProxy = false;
    handler.MaxResponseHeadersLength = 32;
    return handler;
});
builder.Services.AddSingleton<LicensedChartFeed>();
builder.Services.AddSingleton<LastFmChartFeed>();
builder.Services.AddSingleton<ListenBrainzChartFeed>();
builder.Services.AddSingleton<IChartFeed, ConfiguredChartFeed>();
builder.Services.AddSingleton<ChartService>();
builder.Services.AddHostedService<ChartRefreshWorker>();

builder.Services.AddScoped<JwtService>();
builder.Services.AddScoped<CacheService>();
builder.Services.AddScoped<PlaylistService>();
builder.Services.AddScoped<FavoriteService>();
builder.Services.AddSingleton<SoundCloudTokenProvider>();
builder.Services.AddSingleton<YouTubeCookieProvider>();

var app = builder.Build();

app.UseForwardedHeaders();
app.UseExceptionHandler();

var autoMigrate = builder.Configuration.GetValue("Database:AutoMigrate", true);
if (autoMigrate)
{
    try
    {
        using var scope = app.Services.CreateScope();
        var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();
        if (db.Database.IsRelational() && await db.Database.CanConnectAsync())
        {
            await db.Database.MigrateAsync();
        }
    }
    catch (Exception ex)
    {
        var logger = app.Services.GetRequiredService<ILogger<Program>>();
        logger.LogError(ex, "Automatic database migration failed.");
    }
}

if (builder.Configuration.GetValue("HttpsRedirection:Enabled", false))
{
    app.UseHttpsRedirection();
}

app.UseCors();
app.UseAuthentication();
app.UseRateLimiter();
app.UseAuthorization();

if (app.Environment.IsDevelopment())
{
    using var scope = app.Services.CreateScope();
    var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();
    StartupSecurity.SeedDemoUserIfDevelopment(db, app.Environment, app.Logger);
}

app.MapControllers();

app.Run();

