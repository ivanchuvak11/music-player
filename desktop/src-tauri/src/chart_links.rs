// External chart content is opened by explicit user click only. This native
// validation independently protects the Tauri command from arbitrary JS inputs.
use url::Url;

fn is_digits(value: &str) -> bool {
    !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit())
}
fn video_id(value: &str) -> bool {
    value.len() == 11 && value.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}
fn simple_slug(value: &str) -> bool {
    value.bytes().next().is_some_and(|b| b.is_ascii_alphanumeric())
        && value.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b))
        && !matches!(value.to_ascii_lowercase().as_str(), "sets" | "discover" | "stream" | "oauth" | "redirect")
}
fn country(value: &str) -> bool {
    value.len() == 2 && value.bytes().all(|b| b.is_ascii_lowercase())
}
fn uuid(value: &str) -> bool {
    if value.len() != 36 { return false; }
    value.bytes().enumerate().all(|(i,b)| if [8,13,18,23].contains(&i) { b == b'-' } else { b.is_ascii_hexdigit() })
}
fn decoded_path(path: &str) -> Option<String> {
    let mut decoded = Vec::with_capacity(path.len());
    let mut i = 0;
    let bytes = path.as_bytes();
    while i < bytes.len() {
        if bytes[i] == b'%' {
            let hex = std::str::from_utf8(bytes.get(i+1..i+3)?).ok()?;
            decoded.push(u8::from_str_radix(hex,16).ok()?);
            i += 3;
        } else {
            decoded.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(decoded).ok()
}
fn only_param<'a>(query: &'a [(String, String)], name: &str) -> Option<&'a str> {
    if query.len() == 1 && query[0].0 == name { Some(query[0].1.as_str()) } else { None }
}
fn safe_chart_content_url(input: &str) -> Option<Url> {
    if input.len() > 2048 || input.chars().any(|c| c.is_whitespace() || c.is_control() || c == '\\') {
        return None;
    }
    let url = Url::parse(input).ok()?;
    if url.scheme() != "https" || url.port().is_some() || !url.username().is_empty()
        || url.password().is_some() || url.fragment().is_some() {
        return None;
    }
    let p = url.path();
    let path_lower = p.to_ascii_lowercase();
    if p.starts_with("//") || path_lower.as_bytes().windows(3).any(|w| {
        if w[0] != b'%' { return false; }
        let hex = std::str::from_utf8(&w[1..]).ok().and_then(|v| u8::from_str_radix(v,16).ok());
        matches!(hex, Some(0..=31 | 0x25 | 0x2f | 0x5c | 0x7f))
    }) { return None; }
    // Permit at most one trailing slash, reject doubled or empty segments.
    let bare = p.strip_prefix('/')?;
    let path = bare.strip_suffix('/').unwrap_or(bare);
    let parts: Vec<_> = path.split('/').collect();
    let decoded = decoded_path(path)?;
    if decoded.split('/').any(|s| s.is_empty() || s.eq_ignore_ascii_case("download") ||
        s.eq_ignore_ascii_case("redirect") || s.eq_ignore_ascii_case("api") ||
        [".exe",".msi",".zip",".apk",".bat",".cmd",".ps1",".com",".scr",".dll"].iter()
            .any(|&ext| s.to_ascii_lowercase().ends_with(ext))) { return None; }
    let query: Vec<_> = url.query_pairs().map(|(key,value)| (key.into_owned(),value.into_owned())).collect();
    let no_query = url.query().is_none() || url.query() == Some("");
    let allowed = match (url.host_str()?, parts.as_slice()) {
        ("youtube.com" | "www.youtube.com" | "music.youtube.com" | "m.youtube.com", ["watch"]) =>
            p == "/watch" && only_param(&query, "v").is_some_and(video_id),
        ("youtube.com" | "www.youtube.com" | "music.youtube.com" | "m.youtube.com", ["shorts", id]) =>
            no_query && video_id(id),
        ("youtu.be", [id]) => no_query && video_id(id),
        ("tiktok.com" | "www.tiktok.com", ["music", slug]) =>
            no_query && slug.rsplit_once('-').is_some_and(|(left, right)| !left.is_empty() && (5..=30).contains(&right.len()) && is_digits(right)),
        ("open.spotify.com", ["track", id]) =>
            no_query && id.len() == 22 && id.bytes().all(|b| b.is_ascii_alphanumeric()),
        ("music.apple.com", [region, "song", _, id]) =>
            no_query && country(region) && is_digits(id),
        ("music.apple.com", [region, "album", _, id]) =>
            country(region) && is_digits(id) && only_param(&query, "i").is_some_and(is_digits),
        ("soundcloud.com" | "www.soundcloud.com" | "audius.co" | "www.audius.co", [artist, track]) => no_query && simple_slug(artist) && simple_slug(track),
        ("last.fm" | "www.last.fm", ["music", _, "_", _]) => no_query,
        ("jamendo.com" | "www.jamendo.com", ["track", id] | ["track", id, _]) => no_query && is_digits(id),
        ("listenbrainz.org", ["track", id]) => no_query && uuid(id),
        ("musicbrainz.org", ["recording", id]) => no_query && uuid(id),
        ("deezer.com" | "www.deezer.com", ["track", id]) => no_query && is_digits(id),
        ("deezer.com" | "www.deezer.com", [region, "track", id]) => no_query && country(region) && is_digits(id),
        ("shazam.com" | "www.shazam.com", ["track", id] | ["track", id, _]) => no_query && is_digits(id),
        _ => false,
    };
    allowed.then_some(url)
}

#[tauri::command]
pub fn open_chart_link(window: tauri::WebviewWindow, link: String) -> Result<(), String> {
    if window.label() != "main" { return Err("Invalid chart window".into()); }
    let url = safe_chart_content_url(&link).ok_or("Invalid chart link")?;
    #[cfg(target_os = "windows")]
    {
        crate::desktop_update::shell_open(std::ffi::OsStr::new(url.as_str()))
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = url;
        Err("Open this chart in a browser".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn opens_only_official_content_paths() {
        for url in [
            "https://www.youtube.com/watch?v=fixture0001",
            "https://music.youtube.com/shorts/fixture0002",
            "https://www.tiktok.com/music/fixture-song-123456",
            "https://open.spotify.com/track/ABCDEFGHIJKLMNOPQRSTUV",
            "https://music.apple.com/ua/song/fixture-song/100",
            "https://music.apple.com/ua/album/fixture/100?i=101",
            "https://soundcloud.com/fixture-artist/fixture-song",
            "https://jamendo.com/track/100/fixture-song",
            "https://musicbrainz.org/recording/00000000-0000-0000-0000-000000000001",
        ] { assert!(safe_chart_content_url(url).is_some(), "{url}"); }
        for url in [
            "javascript:alert(1)",
            "http://www.tiktok.com/music/fixture-song-123",
            "https://www.youtube.com.evil.example/watch?v=fixture0001",
            "https://www.youtube.com@evil.example/watch?v=fixture0001",
            "https://user@www.youtube.com/watch?v=fixture0001",
            "https://www.youtube.com:8443/watch?v=fixture0001",
            "https://www.youtube.com/redirect?q=https://evil.example",
            "https://www.youtube.com/watch?v=fixture0001&v=fixture0002",
            "https://www.youtube.com/watch?v=fixture0001&url=https://evil.example",
            "https://soundcloud.com/fixture-artist/file.exe",
            "https://soundcloud.com/redirect/fixture-song",
            "https://soundcloud.com/%72edirect/fixture-song",
            "https://soundcloud.com/fixture-artist/file%2Eexe",
            "https://soundcloud.com/fixture-artist/%2Fdownload",
            "https://www.tiktok.com/music/fixture-song-123#anything",
            "https://unknown.example/fixture-song",
        ] { assert!(safe_chart_content_url(url).is_none(), "{url}"); }
    }
}
