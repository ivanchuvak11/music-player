mod stream_proxy;
mod desktop_update;
mod chart_links;

use once_cell::sync::Lazy;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{self, Read};
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Sender};
use std::sync::Mutex;
use std::thread;
use std::time::{Duration, Instant};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, PhysicalPosition, State, WindowEvent};
use tauri_plugin_global_shortcut::{GlobalShortcutExt, Shortcut, ShortcutState};

#[cfg(target_os = "windows")]
use std::os::windows::process::CommandExt;

#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x08000000;

const MAX_YT_CACHE_ENTRIES: usize = 150;
const YT_DLP_TIMEOUT: Duration = Duration::from_secs(45);

struct ProxyState {
    port: u16,
}

struct IslandStateFlags {
    hotkey_registered: AtomicBool,
    island_positioned: AtomicBool,
}

impl Default for IslandStateFlags {
    fn default() -> Self {
        Self {
            hotkey_registered: AtomicBool::new(false),
            island_positioned: AtomicBool::new(false),
        }
    }
}

#[derive(Default)]
struct ShortcutRegistry {
    map: Mutex<HashMap<String, String>>,
}

static YT_CACHE: Lazy<Mutex<HashMap<String, (String, Instant)>>> =
    Lazy::new(|| Mutex::new(HashMap::new()));

static YT_IN_FLIGHT: Lazy<Mutex<HashMap<String, Vec<Sender<Result<String, String>>>>>> =
    Lazy::new(|| Mutex::new(HashMap::new()));

static YT_DLP_LOCK: Lazy<Mutex<()>> = Lazy::new(|| Mutex::new(()));

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct KeybindsPayload {
    toggle_island: String,
}

#[derive(Debug, Clone, Serialize)]
struct HotkeyEvent {
    action: String,
}

#[tauri::command]
fn get_proxy_port(state: State<'_, ProxyState>) -> u16 {
    state.port
}

#[tauri::command]
fn get_hotkey_status(flags: State<'_, IslandStateFlags>) -> bool {
    flags.hotkey_registered.load(Ordering::SeqCst)
}

fn find_existing_yt_dlp() -> Option<PathBuf> {
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            let bundled = dir.join(if cfg!(target_os = "windows") { "yt-dlp.exe" } else { "yt-dlp" });
            if bundled.exists() {
                return Some(bundled);
            }
        }
    }

    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
        let app_bin = PathBuf::from(&local_app_data)
            .join("MusicPlayerPC")
            .join("bin")
            .join("yt-dlp.exe");
        if app_bin.exists() {
            return Some(app_bin);
        }

        let winget_packages = PathBuf::from(&local_app_data)
            .join("Microsoft")
            .join("WinGet")
            .join("Packages");
        if winget_packages.exists() {
            if let Ok(entries) = fs::read_dir(&winget_packages) {
                for entry in entries.flatten() {
                    let name = entry.file_name().to_string_lossy().to_lowercase();
                    if name.starts_with("yt-dlp.yt-dlp") {
                        let candidate = entry.path().join("yt-dlp.exe");
                        if candidate.exists() {
                            return Some(candidate);
                        }
                    }
                }
            }
        }

        let winget_link = PathBuf::from(&local_app_data)
            .join("Microsoft")
            .join("WinGet")
            .join("Links")
            .join("yt-dlp.exe");
        if winget_link.exists() {
            return Some(winget_link);
        }
    }

    let mut probe = Command::new("yt-dlp");
    probe.arg("--version");
    #[cfg(target_os = "windows")]
    probe.creation_flags(CREATE_NO_WINDOW);
    if probe.output().map(|o| o.status.success()).unwrap_or(false) {
        return Some(PathBuf::from("yt-dlp"));
    }

    None
}

fn ensure_yt_dlp_path() -> Result<PathBuf, String> {
    if let Some(path) = find_existing_yt_dlp() {
        return Ok(path);
    }

    let _guard = YT_DLP_LOCK.lock().map_err(|_| "yt-dlp lock error".to_string())?;
    if let Some(path) = find_existing_yt_dlp() {
        return Ok(path);
    }

    #[cfg(target_os = "windows")]
    {
        let local_app_data = std::env::var("LOCALAPPDATA")
            .map_err(|_| "LOCALAPPDATA is not set".to_string())?;
        let bin_dir = PathBuf::from(local_app_data).join("MusicPlayerPC").join("bin");
        fs::create_dir_all(&bin_dir).map_err(|e| format!("Cannot create bin dir: {e}"))?;

        let target = bin_dir.join("yt-dlp.exe");
        let tmp = bin_dir.join(format!("yt-dlp.exe.{}.tmp", std::process::id()));

        let client = reqwest::blocking::Client::builder()
            .connect_timeout(Duration::from_secs(15))
            .timeout(Duration::from_secs(90))
            .user_agent("MusicPlayerPC/0.1")
            .build()
            .map_err(|e| format!("HTTP client error: {e}"))?;

        let mut resp = client
            .get("https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe")
            .send()
            .map_err(|e| format!("Failed to download yt-dlp.exe: {e}"))?;

        if !resp.status().is_success() {
            return Err(format!("yt-dlp download failed: HTTP {}", resp.status()));
        }

        let written = {
            let mut file = File::create(&tmp).map_err(|e| format!("Cannot write tmp file: {e}"))?;
            io::copy(&mut resp, &mut file).map_err(|e| format!("Download stream error: {e}"))?
        };

        // Basic binary integrity guard before executing
        let mut header = [0u8; 2];
        let valid_pe = written > 1_000_000
            && File::open(&tmp)
                .and_then(|mut f| f.read_exact(&mut header))
                .map(|_| header == [0x4D, 0x5A]) // MZ header
                .unwrap_or(false);

        if !valid_pe {
            let _ = fs::remove_file(&tmp);
            return Err("Downloaded yt-dlp.exe failed basic integrity check".into());
        }

        if target.exists() {
            let _ = fs::remove_file(&target);
        }
        fs::rename(&tmp, &target).map_err(|e| {
            let _ = fs::remove_file(&tmp);
            format!("Cannot finalize yt-dlp.exe: {e}")
        })?;
        return Ok(target);
    }

    #[cfg(not(target_os = "windows"))]
    Err("yt-dlp is not installed on PATH".into())
}

fn prune_yt_cache(cache: &mut HashMap<String, (String, Instant)>) {
    let now = Instant::now();
    cache.retain(|_, (_, exp)| *exp > now);
    if cache.len() > MAX_YT_CACHE_ENTRIES {
        let remove_count = cache.len() - MAX_YT_CACHE_ENTRIES;
        let keys: Vec<String> = cache.keys().take(remove_count).cloned().collect();
        for k in keys {
            cache.remove(&k);
        }
    }
}

fn find_node_binary() -> Option<PathBuf> {
    #[cfg(target_os = "windows")]
    {
        let pf = PathBuf::from(r"C:\Program Files\nodejs\node.exe");
        if pf.exists() {
            return Some(pf);
        }
    }
    let mut probe = Command::new("node");
    probe.arg("--version");
    #[cfg(target_os = "windows")]
    probe.creation_flags(CREATE_NO_WINDOW);
    if probe.output().map(|o| o.status.success()).unwrap_or(false) {
        return Some(PathBuf::from("node"));
    }
    None
}

fn run_yt_dlp_with_timeout(trimmed: &str) -> Result<String, String> {
    let yt_dlp = ensure_yt_dlp_path()?;
    let watch_url = format!("https://www.youtube.com/watch?v={trimmed}");
    let mut cmd = Command::new(yt_dlp);
    cmd.args(["--ignore-config", "--no-warnings"]);
    if let Some(node_bin) = find_node_binary() {
        cmd.arg("--js-runtimes")
            .arg(format!("node:{}", node_bin.display()));
    }
    cmd.args([
        "-f",
        "bestaudio[ext=m4a]/bestaudio",
        "-g",
        "--no-playlist",
        &watch_url,
    ])
    .stdout(Stdio::piped())
    .stderr(Stdio::piped());
    #[cfg(target_os = "windows")]
    cmd.creation_flags(CREATE_NO_WINDOW);

    let mut child = cmd
        .spawn()
        .map_err(|e| format!("yt-dlp failed to start: {e}"))?;

    // Drain stdout and stderr concurrently so OS pipe buffers never deadlock on Windows (4 KB buffer)
    let stdout_handle = child.stdout.take().map(|mut out| {
        thread::spawn(move || {
            let mut buf = String::new();
            let _ = out.read_to_string(&mut buf);
            buf
        })
    });
    let stderr_handle = child.stderr.take().map(|mut err| {
        thread::spawn(move || {
            let mut buf = String::new();
            let _ = err.read_to_string(&mut buf);
            buf
        })
    });

    let deadline = Instant::now() + YT_DLP_TIMEOUT;
    let status = loop {
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    if let Some(h) = stdout_handle {
                        let _ = h.join();
                    }
                    if let Some(h) = stderr_handle {
                        let _ = h.join();
                    }
                    return Err("yt-dlp timed out".into());
                }
                thread::sleep(Duration::from_millis(80));
            }
            Err(e) => {
                let _ = child.kill();
                let _ = child.wait();
                if let Some(h) = stdout_handle {
                    let _ = h.join();
                }
                if let Some(h) = stderr_handle {
                    let _ = h.join();
                }
                return Err(format!("yt-dlp wait failed: {e}"));
            }
        }
    };

    let stdout_buf = stdout_handle
        .and_then(|h| h.join().ok())
        .unwrap_or_default();
    let stderr_buf = stderr_handle
        .and_then(|h| h.join().ok())
        .unwrap_or_default();

    if !status.success() {
        return Err(stderr_buf.chars().take(240).collect());
    }

    let url = stdout_buf
        .lines()
        .map(str::trim)
        .find(|line| line.starts_with("http://") || line.starts_with("https://"))
        .ok_or_else(|| "No audio URL returned".to_string())?
        .to_string();

    if let Ok(mut cache) = YT_CACHE.lock() {
        cache.insert(
            trimmed.to_string(),
            (url.clone(), Instant::now() + Duration::from_secs(3 * 60 * 60)),
        );
        prune_yt_cache(&mut cache);
    }

    Ok(url)
}

#[tauri::command]
async fn resolve_youtube_stream(
    video_id: String,
    force_refresh: Option<bool>,
    proxy: State<'_, ProxyState>,
) -> Result<String, String> {
    let trimmed = video_id.trim().to_string();
    let proxy_port = proxy.port;
    let refresh = force_refresh.unwrap_or(false);
    if trimmed.len() < 6
        || trimmed.len() > 20
        || !trimmed
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
    {
        return Err("Invalid YouTube video ID".into());
    }

    if let Ok(mut cache) = YT_CACHE.lock() {
        if refresh {
            cache.remove(&trimmed);
        } else if let Some((url, expires)) = cache.get(&trimmed) {
            if *expires > Instant::now() {
                return Ok(format!(
                    "http://127.0.0.1:{}/stream?url={}",
                    proxy_port,
                    urlencoding_encode(url)
                ));
            }
        }
        if !refresh {
            cache.remove(&trimmed);
        }
    }

    let (tx, rx) = mpsc::channel::<Result<String, String>>();
    let should_spawn = {
        let mut inflight = YT_IN_FLIGHT
            .lock()
            .map_err(|_| "yt-dlp inflight lock error".to_string())?;
        if let Some(waiters) = inflight.get_mut(&trimmed) {
            waiters.push(tx);
            false
        } else {
            inflight.insert(trimmed.clone(), vec![tx]);
            true
        }
    };

    if should_spawn {
        let id_for_worker = trimmed.clone();
        thread::spawn(move || {
            let res = run_yt_dlp_with_timeout(&id_for_worker);
            if let Ok(mut inflight) = YT_IN_FLIGHT.lock() {
                if let Some(waiters) = inflight.remove(&id_for_worker) {
                    for waiter in waiters {
                        let _ = waiter.send(res.clone());
                    }
                }
            }
        });
    }

    let direct = tauri::async_runtime::spawn_blocking(move || {
        rx.recv_timeout(YT_DLP_TIMEOUT + Duration::from_secs(5))
            .map_err(|_| "yt-dlp resolution timed out".to_string())?
    })
    .await
    .map_err(|e| format!("yt-dlp task failed: {e}"))??;

    Ok(format!(
        "http://127.0.0.1:{}/stream?url={}",
        proxy_port,
        urlencoding_encode(&direct)
    ))
}

fn urlencoding_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len() * 3 / 2);
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => out.push(b as char),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

#[tauri::command]
fn register_shortcuts(
    app: AppHandle,
    binds: KeybindsPayload,
    registry: State<'_, ShortcutRegistry>,
    flags: State<'_, IslandStateFlags>,
) -> Result<bool, String> {
    let _ = app.global_shortcut().unregister_all();
    let mut next_map = HashMap::new();
    let mut registered = false;

    let trimmed = binds.toggle_island.trim();
    if !trimmed.is_empty() && !trimmed.starts_with("Mouse") {
        let normalized = trimmed
            .replace(' ', "")
            .replace("Ctrl+", "Control+")
            .replace("ctrl+", "Control+");
        if let Ok(shortcut) = normalized.parse::<Shortcut>() {
            registered = app.global_shortcut().register(shortcut).is_ok();
            if registered {
                next_map.insert(shortcut.to_string(), "toggleIsland".to_string());
            }
        }
    }

    flags.hotkey_registered.store(registered, Ordering::SeqCst);
    if let Ok(mut guard) = registry.map.lock() {
        *guard = next_map;
    }
    Ok(registered)
}

fn center_island_window(app: &AppHandle) {
    let Some(win) = app.get_webview_window("island") else {
        return;
    };
    if let Ok(Some(monitor)) = win.current_monitor() {
        let size = monitor.size();
        let win_w = (412.0 * monitor.scale_factor()).round() as i32;
        let x = ((size.width as i32) - win_w) / 2;
        let y = 12;
        let _ = win.set_position(PhysicalPosition::new(x, y));
    }
}

#[tauri::command]
fn set_island_state(
    app: AppHandle,
    visible: bool,
    flags: State<'_, IslandStateFlags>,
) -> Result<(), String> {
    let Some(win) = app.get_webview_window("island") else {
        return Ok(());
    };
    let _ = win.set_always_on_top(true);
    let _ = win.set_ignore_cursor_events(false);

    if !flags.island_positioned.swap(true, Ordering::SeqCst) {
        center_island_window(&app);
    }

    if visible {
        let _ = win.show();
    } else {
        let _ = win.hide();
    }
    Ok(())
}

#[tauri::command]
fn reset_island_position(app: AppHandle, flags: State<'_, IslandStateFlags>) -> Result<(), String> {
    flags.island_positioned.store(true, Ordering::SeqCst);
    center_island_window(&app);
    Ok(())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let proxy_port = stream_proxy::start_local_stream_proxy();

    tauri::Builder::default()
        .manage(ProxyState { port: proxy_port })
        .manage(IslandStateFlags::default())
        .manage(ShortcutRegistry::default())
        .plugin(
            tauri_plugin_global_shortcut::Builder::new()
                .with_handler(|app, shortcut, event| {
                    if event.state() != ShortcutState::Pressed {
                        return;
                    }
                    let action_opt = app
                        .try_state::<ShortcutRegistry>()
                        .and_then(|reg| reg.map.lock().ok().and_then(|m| m.get(&shortcut.to_string()).cloned()));
                    if let Some(action) = action_opt {
                        let _ = app.emit("hotkey-action", HotkeyEvent { action });
                    }
                })
                .build(),
        )
        .setup(|app| {
            let show_i = MenuItem::with_id(app, "show", "Відкрити плеєр", true, None::<&str>)?;
            let island_i = MenuItem::with_id(app, "toggle_island", "Показати / сховати острівець", true, None::<&str>)?;
            let reset_pos_i = MenuItem::with_id(app, "reset_island_pos", "Скинути позицію острівця", true, None::<&str>)?;
            let play_i = MenuItem::with_id(app, "play_pause", "Play / Pause", true, None::<&str>)?;
            let quit_i = MenuItem::with_id(app, "quit", "Вийти", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &island_i, &reset_pos_i, &play_i, &quit_i])?;

            let mut tray_builder = TrayIconBuilder::with_id("main-tray")
                .menu(&menu)
                .tooltip("Music Player PC")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => {
                        if let Some(win) = app.get_webview_window("main") {
                            let _ = win.show();
                            let _ = win.set_focus();
                        }
                    }
                    "toggle_island" => {
                        let _ = app.emit("hotkey-action", HotkeyEvent { action: "toggleIsland".into() });
                    }
                    "reset_island_pos" => {
                        center_island_window(app);
                    }
                    "play_pause" => {
                        let _ = app.emit("hotkey-action", HotkeyEvent { action: "playPause".into() });
                    }
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        if let Some(win) = tray.app_handle().get_webview_window("main") {
                            let _ = win.show();
                            let _ = win.set_focus();
                        }
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _ = tray_builder.build(app)?;

            Ok(())
        })
        .on_window_event(|window, event| {
            // Minimize main window to tray on close to keep CS2 RAM/GPU low
            if window.label() == "main" {
                if let WindowEvent::CloseRequested { api, .. } = event {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_proxy_port,
            get_hotkey_status,
            resolve_youtube_stream,
            register_shortcuts,
            set_island_state,
            desktop_update::install_desktop_update,
            desktop_update::open_desktop_releases,
            chart_links::open_chart_link,
            reset_island_position
        ])
        .run(tauri::generate_context!())
        .expect("error while running Music Player PC");
}
