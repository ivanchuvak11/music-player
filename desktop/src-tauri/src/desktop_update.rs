//! Desktop updates are explicit, versioned and restricted to the official repository.
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::io::Read;
use std::time::Duration;
use tauri::{AppHandle, Manager, WebviewWindow};

const REPO: &str = "ivanchuvak11/music-player";
const MAX_INSTALLER: u64 = 64 * 1024 * 1024;
const MAX_METADATA: u64 = 1024 * 1024;
static INSTALL_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
    size: u64,
    digest: Option<String>,
    state: String,
}

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    draft: bool,
    prerelease: bool,
    assets: Vec<Asset>,
}

fn version_parts(v: &str) -> Option<(u64, u64, u64)> {
    let mut p = v.split('.');
    let mut next = || -> Option<u64> {
        let s = p.next()?;
        if s.is_empty() || (s.len() > 1 && s.starts_with('0')) || !s.bytes().all(|c| c.is_ascii_digit()) {
            return None;
        }
        s.parse().ok()
    };
    let result = (next()?, next()?, next()?);
    if p.next().is_some() { None } else { Some(result) }
}

fn installer_name(version: &str) -> String {
    format!("Music.Player.PC_{version}_x64-setup.exe")
}

fn installer_url(version: &str) -> String {
    format!("https://github.com/{REPO}/releases/download/pc-v{version}/{}", installer_name(version))
}

fn verified_asset(version: &str, release: &Release) -> Option<(u64, String)> {
    if release.draft || release.prerelease || release.tag_name != format!("pc-v{version}") {
        return None;
    }
    release.assets.iter().find_map(|a| {
        let digest = a.digest.as_deref()?.strip_prefix("sha256:")?;
        if a.name == installer_name(version) && a.browser_download_url == installer_url(version)
            && a.state == "uploaded" && a.size > 0 && a.size <= MAX_INSTALLER
            && digest.len() == 64 && digest.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
            Some((a.size, digest.to_owned()))
        } else { None }
    })
}

fn allowed_redirect(url: &reqwest::Url) -> bool {
    url.scheme() == "https" && url.port().is_none()
        && url.username().is_empty() && url.password().is_none()
        && matches!(url.host_str(), Some("github.com" | "release-assets.githubusercontent.com" | "objects.githubusercontent.com"))
}

fn matches_digest(bytes: &[u8], expected: &str) -> bool {
    format!("{:x}", Sha256::digest(bytes)) == expected
}

#[cfg(target_os = "windows")]
pub(crate) fn shell_open(target: &std::ffi::OsStr) -> Result<(), String> {
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::UI::Shell::ShellExecuteW;
    use windows_sys::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;
    let target: Vec<u16> = target.encode_wide().chain(Some(0)).collect();
    let open: Vec<u16> = "open".encode_utf16().chain(Some(0)).collect();
    // Use Windows shell approval / SmartScreen rather than directly spawning an internet executable.
    let result = unsafe {
        ShellExecuteW(std::ptr::null_mut(), open.as_ptr(), target.as_ptr(),
            std::ptr::null(), std::ptr::null(), SW_SHOWNORMAL)
    } as isize;
    if result <= 32 { Err(format!("Windows не відкрив файл (код {result})")) } else { Ok(()) }
}

#[cfg(target_os = "windows")]
fn download_and_start(version: &str) -> Result<(), String> {
    let _lock = INSTALL_LOCK.try_lock().map_err(|_| "Оновлення вже виконується".to_string())?;
    let metadata_client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(20))
        .redirect(reqwest::redirect::Policy::none())
        .user_agent("MusicPlayerPC-Updater")
        .build().map_err(|e| e.to_string())?;
    let metadata_url = format!("https://api.github.com/repos/{REPO}/releases/tags/pc-v{version}");
    let response = metadata_client.get(metadata_url)
        .header("Accept", "application/vnd.github+json")
        .send().and_then(|r| r.error_for_status()).map_err(|e| format!("GitHub: {e}"))?;
    let mut metadata = Vec::new();
    response.take(MAX_METADATA + 1).read_to_end(&mut metadata).map_err(|e| e.to_string())?;
    if metadata.len() as u64 > MAX_METADATA { return Err("Завеликі дані релізу".into()); }
    let release: Release = serde_json::from_slice(&metadata).map_err(|e| e.to_string())?;
    let (size, digest) = verified_asset(version, &release)
        .ok_or_else(|| "Не знайдено перевірений інсталятор для цієї версії".to_string())?;
    let client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(120))
        .redirect(reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() < 5 && allowed_redirect(attempt.url()) {
                attempt.follow()
            } else {
                attempt.error("Unexpected update redirect")
            }
        }))
        .user_agent("MusicPlayerPC-Updater")
        .build().map_err(|e| e.to_string())?;
    let response = client.get(installer_url(version))
        .send().and_then(|r| r.error_for_status()).map_err(|e| format!("Завантаження: {e}"))?;
    let mut bytes = Vec::new();
    response.take(size + 1).read_to_end(&mut bytes).map_err(|e| e.to_string())?;
    if bytes.len() as u64 != size || !matches_digest(&bytes, &digest) {
        return Err("Розмір або SHA-256 інсталятора не збігається. Встановлення скасовано.".into());
    }

    // A fresh private temporary directory prevents reuse of a stale or replaced file.
    let dir = tempfile::Builder::new().prefix("music-player-update-").tempdir().map_err(|e| e.to_string())?;
    let file = dir.path().join(installer_name(version));
    std::fs::write(&file, &bytes).map_err(|e| e.to_string())?;
    // Retain Mark of the Web for Windows security checks on the downloaded installer.
    let mut zone = file.as_os_str().to_os_string();
    zone.push(":Zone.Identifier");
    std::fs::write(std::path::PathBuf::from(zone),
        format!("[ZoneTransfer]\r\nZoneId=3\r\nHostUrl={}\r\n", installer_url(version)))
        .map_err(|e| format!("Не вдалося позначити завантажений файл: {e}"))?;
    shell_open(file.as_os_str())?;
    let _ = dir.keep();
    Ok(())
}

#[tauri::command]
pub async fn install_desktop_update(window: WebviewWindow, app: AppHandle, version: String) -> Result<(), String> {
    if window.label() != "main" { return Err("Оновлення доступне тільки в головному вікні".into()); }
    let current = &app.package_info().version;
    let target = version_parts(&version).ok_or_else(|| "Некоректний номер версії".to_string())?;
    if target <= (current.major, current.minor, current.patch) {
        return Err("Ця версія не новіша за встановлену".into());
    }
    #[cfg(target_os = "windows")]
    {
        tauri::async_runtime::spawn_blocking(move || download_and_start(&version))
            .await.map_err(|e| e.to_string())??;
        app.exit(0);
        Ok(())
    }
    #[cfg(not(target_os = "windows"))]
    Err("Встановлення підтримується тільки у Windows".into())
}

#[tauri::command]
pub fn open_desktop_releases(window: WebviewWindow) -> Result<(), String> {
    if window.label() != "main" { return Err("Недоступно".into()); }
    #[cfg(target_os = "windows")]
    {
        shell_open(std::ffi::OsStr::new(&format!("https://github.com/{REPO}/releases")))
    }
    #[cfg(not(target_os = "windows"))]
    Err("Відкрийте сайт GitHub у браузері".into())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn versions_are_strict() {
        assert_eq!(version_parts("1.10.2"), Some((1,10,2)));
        for invalid in ["0.1", "0.1.02", "0.1.2-rc", "../0.1.2", "0.1.2/anything", "0.1.+2"] {
            assert_eq!(version_parts(invalid), None);
        }
    }
    #[test]
    fn digest_and_redirect_are_restricted() {
        assert!(matches_digest(b"abc", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        assert!(!matches_digest(b"xyz", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        assert!(allowed_redirect(&reqwest::Url::parse("https://release-assets.githubusercontent.com/test").unwrap()));
        for bad in ["http://github.com", "https://github.com.evil.test", "https://evil.test", "https://github.com:8443"] {
            assert!(!allowed_redirect(&reqwest::Url::parse(bad).unwrap()));
        }
    }
}
