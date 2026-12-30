using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.RateLimiting;
using MusicPlayer.Api.DTOs.Charts;
using MusicPlayer.Api.Services.Charts;

namespace MusicPlayer.Api.Controllers;

[ApiController]
[Route("api/charts")]
[AllowAnonymous]
[EnableRateLimiting("search")]
public sealed class ChartsController(ChartService charts) : ControllerBase
{
    [HttpGet]
    [ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
    [ProducesResponseType(typeof(ChartSnapshotDto), StatusCodes.Status200OK)]
    [ProducesResponseType(StatusCodes.Status400BadRequest)]
    public async Task<IActionResult> Get([FromQuery] string region = "GLOBAL",
        [FromQuery] string kind = "popular", CancellationToken cancellationToken = default)
    {
        if (!ChartKey.TryParse(region, kind, out var key))
            return BadRequest(new { message = "Use an ISO 3166-1 alpha-2 region or GLOBAL and kind popular or viral." });

        return Ok(await charts.GetAsync(key, cancellationToken));
    }
}
