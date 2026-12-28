using System.Net;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Net.Http.Headers;

namespace MusicPlayer.Api.Infrastructure;

public static class UpstreamStatusMapper
{
    public static int ToClientStatus(HttpStatusCode upstreamStatus)
    {
        return upstreamStatus switch
        {
            HttpStatusCode.NotFound => StatusCodes.Status404NotFound,
            HttpStatusCode.RequestedRangeNotSatisfiable =>
                StatusCodes.Status416RangeNotSatisfiable,
            HttpStatusCode.RequestTimeout or HttpStatusCode.GatewayTimeout =>
                StatusCodes.Status504GatewayTimeout,
            HttpStatusCode.TooManyRequests or HttpStatusCode.ServiceUnavailable =>
                StatusCodes.Status503ServiceUnavailable,
            _ => StatusCodes.Status502BadGateway
        };
    }

    public static IActionResult CreateErrorResult(
        HttpResponseMessage response,
        HttpResponse httpResponse,
        string message)
    {
        using (response)
        {
            var statusCode = ToClientStatus(response.StatusCode);

            if (response.StatusCode == HttpStatusCode.RequestedRangeNotSatisfiable &&
                response.Content.Headers.ContentRange is not null)
            {
                httpResponse.Headers[HeaderNames.ContentRange] =
                    response.Content.Headers.ContentRange.ToString();
            }

            return new ObjectResult(new { message })
            {
                StatusCode = statusCode
            };
        }
    }
}
