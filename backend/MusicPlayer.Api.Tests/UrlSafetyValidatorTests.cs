using MusicPlayer.Api.Infrastructure;

namespace MusicPlayer.Api.Tests;

public class UrlSafetyValidatorTests
{
    [Theory]
    [InlineData("file:///etc/passwd")]
    [InlineData("javascript:alert(1)")]
    [InlineData("http://127.0.0.1/a")]
    [InlineData("http://localhost/a")]
    [InlineData("http://10.0.0.1/a")]
    [InlineData("http://169.254.169.254/latest/meta-data/")]
    [InlineData("http://[::1]/a")]
    [InlineData("http://[::ffff:127.0.0.1]/a")]
    [InlineData("http://postgres:5432")]
    [InlineData("https://user:pass@cdn.example/a.mp3")]
    [InlineData("")]
    [InlineData("not-a-url")]
    public void IsSafeExternalHttpUrl_rejects_unsafe_urls(string url)
    {
        var result = UrlSafetyValidator.IsSafeExternalHttpUrl(url, out var parsed);
        Assert.False(result);
        Assert.Null(parsed);
    }

    [Theory]
    [InlineData("https://cdn.example/audio.mp3")]
    [InlineData("https://is1-ssl.mzstatic.com/image.jpg")]
    [InlineData("http://stream.example.com/live.mp3")]
    public void IsSafeExternalHttpUrl_accepts_safe_external_urls(string url)
    {
        var result = UrlSafetyValidator.IsSafeExternalHttpUrl(url, out var parsed);
        Assert.True(result);
        Assert.NotNull(parsed);
    }
}
