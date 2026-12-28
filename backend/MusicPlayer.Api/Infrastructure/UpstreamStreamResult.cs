using System.Buffers;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Net.Http.Headers;

namespace MusicPlayer.Api.Infrastructure;

public sealed partial class UpstreamStreamResult : IActionResult
{
    public const int DefaultReadTimeoutSeconds = 30;
    private const int MaxPlaylistBytes = 2 * 1024 * 1024;
    private const int CopyBufferSize = 64 * 1024;

    private readonly HttpResponseMessage _upstreamResponse;
    private readonly TimeSpan _readTimeout;

    public UpstreamStreamResult(
        HttpResponseMessage upstreamResponse,
        TimeSpan? readTimeout = null)
    {
        _upstreamResponse = upstreamResponse;
        _readTimeout = readTimeout ?? TimeSpan.FromSeconds(DefaultReadTimeoutSeconds);
    }

    public async Task ExecuteResultAsync(ActionContext context)
    {
        using (_upstreamResponse)
        {
            var response = context.HttpContext.Response;
            var cancellationToken = context.HttpContext.RequestAborted;

            response.StatusCode = (int)_upstreamResponse.StatusCode;

            CopyHeader(_upstreamResponse.Content.Headers.ContentType, value =>
                response.ContentType = value.ToString());
            CopyHeader(_upstreamResponse.Content.Headers.ContentRange, value =>
                response.Headers[HeaderNames.ContentRange] = value.ToString());

            if (_upstreamResponse.Headers.AcceptRanges.Count > 0)
            {
                response.Headers[HeaderNames.AcceptRanges] =
                    _upstreamResponse.Headers.AcceptRanges.ToArray();
            }

            if (_upstreamResponse.Headers.ETag is not null)
            {
                response.Headers[HeaderNames.ETag] =
                    _upstreamResponse.Headers.ETag.ToString();
            }

            var requestUri = _upstreamResponse.RequestMessage?.RequestUri;
            if (requestUri is { IsAbsoluteUri: true } && IsHlsPlaylist(_upstreamResponse, requestUri))
            {
                var playlistText = await ReadPlaylistTextAsync(
                    _upstreamResponse,
                    _readTimeout,
                    cancellationToken);
                var rewritten = RewriteHlsPlaylist(playlistText, requestUri);
                var bytes = Encoding.UTF8.GetBytes(rewritten);

                response.ContentLength = bytes.Length;
                await response.Body.WriteAsync(bytes, cancellationToken);
                return;
            }

            CopyHeader(_upstreamResponse.Content.Headers.ContentLength, value =>
                response.ContentLength = value);

            if (_upstreamResponse.Content.Headers.ContentEncoding.Count > 0)
            {
                response.Headers[HeaderNames.ContentEncoding] =
                    _upstreamResponse.Content.Headers.ContentEncoding.ToArray();
            }

            await using var stream = await _upstreamResponse.Content
                .ReadAsStreamAsync(cancellationToken);

            await CopyWithReadTimeoutAsync(stream, response.Body, _readTimeout, cancellationToken);
        }
    }

    public static string RewriteHlsPlaylist(string content, Uri baseUri)
    {
        if (string.IsNullOrEmpty(content) || !baseUri.IsAbsoluteUri)
            return content;

        var lines = content.Replace("\r\n", "\n", StringComparison.Ordinal).Split('\n');
        var sb = new StringBuilder(content.Length + 256);

        for (var i = 0; i < lines.Length; i++)
        {
            var rawLine = lines[i];
            var trimmed = rawLine.Trim();

            if (string.IsNullOrEmpty(trimmed))
            {
                sb.Append(rawLine);
            }
            else if (trimmed.StartsWith('#'))
            {
                if (trimmed.StartsWith("#EXT-X-", StringComparison.OrdinalIgnoreCase) &&
                    trimmed.Contains("URI=\"", StringComparison.OrdinalIgnoreCase))
                {
                    sb.Append(UriAttributeRegex().Replace(rawLine, match =>
                    {
                        var attrPrefix = match.Groups[1].Value;
                        var uriValue = match.Groups[2].Value;
                        var resolved = ResolveHlsUri(uriValue, baseUri);
                        return $"{attrPrefix}{resolved}\"";
                    }));
                }
                else
                {
                    sb.Append(rawLine);
                }
            }
            else
            {
                sb.Append(ResolveHlsUri(trimmed, baseUri));
            }

            if (i < lines.Length - 1)
                sb.Append('\n');
        }

        return sb.ToString();
    }

    private static string ResolveHlsUri(string rawUri, Uri baseUri)
    {
        if (string.IsNullOrWhiteSpace(rawUri))
            return rawUri;

        if (rawUri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
            rawUri.StartsWith("https://", StringComparison.OrdinalIgnoreCase) ||
            rawUri.StartsWith("skd://", StringComparison.OrdinalIgnoreCase) ||
            rawUri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
        {
            return rawUri;
        }

        return Uri.TryCreate(baseUri, rawUri, out var resolved)
            ? resolved.AbsoluteUri
            : rawUri;
    }

    private static bool IsHlsPlaylist(HttpResponseMessage response, Uri requestUri)
    {
        var mediaType = response.Content.Headers.ContentType?.MediaType;
        if (!string.IsNullOrWhiteSpace(mediaType) &&
            (string.Equals(mediaType, "application/vnd.apple.mpegurl", StringComparison.OrdinalIgnoreCase) ||
             string.Equals(mediaType, "application/x-mpegurl", StringComparison.OrdinalIgnoreCase) ||
             string.Equals(mediaType, "audio/mpegurl", StringComparison.OrdinalIgnoreCase)))
        {
            return true;
        }

        return requestUri.AbsolutePath.EndsWith(".m3u8", StringComparison.OrdinalIgnoreCase);
    }

    private static async Task<string> ReadPlaylistTextAsync(
        HttpResponseMessage response,
        TimeSpan readTimeout,
        CancellationToken cancellationToken)
    {
        await using var rawStream = await response.Content.ReadAsStreamAsync(cancellationToken);
        Stream effectiveStream = rawStream;

        var encodings = response.Content.Headers.ContentEncoding;
        if (encodings.Any(e => string.Equals(e, "gzip", StringComparison.OrdinalIgnoreCase)))
        {
            effectiveStream = new GZipStream(rawStream, CompressionMode.Decompress, leaveOpen: true);
        }
        else if (encodings.Any(e => string.Equals(e, "deflate", StringComparison.OrdinalIgnoreCase)))
        {
            effectiveStream = new DeflateStream(rawStream, CompressionMode.Decompress, leaveOpen: true);
        }

        await using var disposeEffective = effectiveStream == rawStream ? null : effectiveStream;
        using var memory = new MemoryStream();
        var buffer = ArrayPool<byte>.Shared.Rent(16 * 1024);
        try
        {
            while (true)
            {
                using var readCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                readCts.CancelAfter(readTimeout);

                int bytesRead;
                try
                {
                    bytesRead = await effectiveStream.ReadAsync(
                        buffer.AsMemory(0, buffer.Length),
                        readCts.Token);
                }
                catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
                {
                    throw new TimeoutException("Timed out reading upstream HLS playlist.");
                }

                if (bytesRead == 0)
                    break;

                if (memory.Length + bytesRead > MaxPlaylistBytes)
                {
                    throw new InvalidOperationException("Upstream HLS playlist exceeded maximum allowed size.");
                }

                memory.Write(buffer, 0, bytesRead);
            }
        }
        finally
        {
            ArrayPool<byte>.Shared.Return(buffer);
        }

        return Encoding.UTF8.GetString(memory.ToArray());
    }

    private static async Task CopyWithReadTimeoutAsync(
        Stream source,
        Stream destination,
        TimeSpan readTimeout,
        CancellationToken cancellationToken)
    {
        var buffer = ArrayPool<byte>.Shared.Rent(CopyBufferSize);
        try
        {
            while (true)
            {
                using var readCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                readCts.CancelAfter(readTimeout);

                int bytesRead;
                try
                {
                    bytesRead = await source.ReadAsync(
                        buffer.AsMemory(0, buffer.Length),
                        readCts.Token);
                }
                catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
                {
                    throw new TimeoutException("Timed out reading from upstream audio stream.");
                }

                if (bytesRead == 0)
                    break;

                await destination.WriteAsync(
                    buffer.AsMemory(0, bytesRead),
                    cancellationToken);
            }
        }
        finally
        {
            ArrayPool<byte>.Shared.Return(buffer);
        }
    }

    private static void CopyHeader<T>(T? value, Action<T> copy)
        where T : class
    {
        if (value is not null)
            copy(value);
    }

    private static void CopyHeader(long? value, Action<long> copy)
    {
        if (value.HasValue)
            copy(value.Value);
    }

    [GeneratedRegex("(URI=\")([^\"]+)\"", RegexOptions.IgnoreCase)]
    private static partial Regex UriAttributeRegex();
}
