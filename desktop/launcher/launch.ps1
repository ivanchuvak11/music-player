param(
  [switch]$IslandOnly,
  [switch]$Background
)

$ErrorActionPreference = 'SilentlyContinue'

$launcherDir = $PSScriptRoot
$serverScript = Join-Path $launcherDir 'server.mjs'
$islandExe = Join-Path $launcherDir 'island-host\bin\Release\net8.0-windows\MusicPlayerIsland.exe'
$port = 45173
$appUrl = "http://127.0.0.1:$port"
$healthUrl = "$appUrl/local-proxy/health"

function Test-ServerReady {
  try {
    $resp = Invoke-WebRequest -Uri $healthUrl -TimeoutSec 1 -UseBasicParsing -ErrorAction Stop
    return ($resp.StatusCode -eq 200)
  } catch {
    return $false
  }
}

function Focus-ExistingPlayerWindow {
  param([bool]$Activate = $true)
  if (-not (Test-Path $islandExe)) { return $false }
  $flag = if ($Activate) { '--focus-player' } else { '--check-player' }
  try {
    $proc = Start-Process -FilePath $islandExe -ArgumentList @($flag) -Wait -PassThru -WindowStyle Hidden
    return ($proc.ExitCode -eq 0)
  } catch {
    return $false
  }
}

$nodePath = 'C:\Program Files\nodejs\node.exe'
if (-not (Test-Path $nodePath)) {
  $nodeCmd = Get-Command node -ErrorAction SilentlyContinue
  if ($nodeCmd) {
    $nodePath = $nodeCmd.Source
  }
}

if (-not (Test-ServerReady)) {
  if ($nodePath -and (Test-Path $serverScript)) {
    Start-Process -FilePath $nodePath -ArgumentList @("`"$serverScript`"") -WorkingDirectory $launcherDir -WindowStyle Hidden
    for ($i = 0; $i -lt 25; $i++) {
      Start-Sleep -Milliseconds 200
      if (Test-ServerReady) { break }
    }
  }
}

# Start native Windows Always-On-Top Island + Global Hotkeys + System Tray host
if (Test-Path $islandExe) {
  $existingIsland = Get-Process -Name 'MusicPlayerIsland' -ErrorAction SilentlyContinue
  if (-not $existingIsland) {
    Start-Process -FilePath $islandExe -WorkingDirectory (Split-Path $islandExe -Parent)
  }
}

# IslandOnly mode (used by Windows startup): leave server + island host running with zero browser RAM
if ($IslandOnly) {
  exit 0
}

# Single-instance window check: reuse precompiled Win32 helper inside MusicPlayerIsland.exe (zero Add-Type delay)
if ($Background) {
  if (Focus-ExistingPlayerWindow -Activate $false) { exit 0 }
} else {
  if (Focus-ExistingPlayerWindow -Activate $true) { exit 0 }
}

$browserCandidates = @(
  'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
  'C:\Program Files\Microsoft\Edge\Application\msedge.exe',
  'C:\Program Files\Google\Chrome\Application\chrome.exe'
)

$browserPath = $null
foreach ($cand in $browserCandidates) {
  if (Test-Path $cand) {
    $browserPath = $cand
    break
  }
}

if ($browserPath) {
  $profileDir = Join-Path $env:LOCALAPPDATA 'MusicPlayerPC\edge-profile'
  if (-not (Test-Path $profileDir)) {
    New-Item -ItemType Directory -Path $profileDir -Force | Out-Null
  }
  $argsList = @(
    "--app=$appUrl",
    "--user-data-dir=`"$profileDir`"",
    '--start-maximized',
    '--autoplay-policy=no-user-gesture-required',
    '--disable-background-timer-throttling',
    '--disable-renderer-backgrounding',
    '--disable-extensions',
    '--disable-sync',
    '--disable-background-networking',
    '--disable-component-update',
    '--disable-default-apps',
    '--no-pings',
    '--disable-features=Translate,OptimizationHints,MediaRouter,msEdgeSidebarV2',
    '--no-first-run',
    '--no-default-browser-check'
  )
  if ($Background) {
    Start-Process -FilePath $browserPath -ArgumentList $argsList -WindowStyle Minimized
  } else {
    Start-Process -FilePath $browserPath -ArgumentList $argsList
  }
} else {
  Start-Process $appUrl
}
