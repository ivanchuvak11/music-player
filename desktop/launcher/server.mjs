import { execFile } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  createStreamHandler,
  createYtHandler,
  verifyLocalRequest,
} from './audioProxyCore.mjs';

const LAUNCHER_DIR = path.dirname(fileURLToPath(import.meta.url));
const DESKTOP_DIR = path.resolve(LAUNCHER_DIR, '..');
const DIST_DIR = path.join(DESKTOP_DIR, 'dist');
const ICON_PATH = path.join(DESKTOP_DIR, 'src-tauri', 'icons', 'icon.ico');
const HOST = '127.0.0.1';
const PORT = Number(process.env.PORT) || 45173;

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.json': 'application/json; charset=utf-8',
  '.woff2': 'font/woff2',
  '.map': 'application/json; charset=utf-8',
};

const handleYt = createYtHandler();
const handleStream = createStreamHandler();

// Single source of truth for native island visibility & playback state
const STATE_DIR = path.join(process.env.LOCALAPPDATA || LAUNCHER_DIR, 'MusicPlayerPC');
const STATE_FILE = path.join(STATE_DIR, 'last-island-state.json');
const STARTUP_REG_KEY = 'HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run';
const STARTUP_REG_NAME = 'MusicPlayerPCIsland';
const STARTUP_VBS_PATH = path.join(LAUNCHER_DIR, 'start-island-bg.vbs');

function loadPersistedState() {
  try {
    if (!fs.existsSync(STATE_FILE)) return null;
    const raw = fs.readFileSync(STATE_FILE, 'utf8');
    const parsed = JSON.parse(raw);
    if (parsed && typeof parsed === 'object') {
      parsed.isPlaying = false;
      parsed.isBuffering = false;
      delete parsed.visible;
      return JSON.stringify(parsed);
    }
  } catch {
    // ignore corrupt state file
  }
  return null;
}

let statePersistTimer = null;
let lastPersistedMetaKey = '';

function extractPersistMetaKey(obj) {
  if (!obj || typeof obj !== 'object') return '';
  return JSON.stringify({
    trackUid: obj.track?.uid || null,
    title: obj.track?.title || null,
    artist: obj.track?.artist || null,
    artworkUrl: obj.track?.artworkUrl || null,
    duration: Math.round(Number(obj.duration) || 0),
    volume: Math.round(Number(obj.volume) || 0),
    accentHex: obj.accentHex || null,
    toggleIslandBind: obj.toggleIslandBind || null,
    recordingBind: Boolean(obj.recordingBind),
  });
}

function schedulePersistState(serialized, force = false) {
  if (!force) {
    try {
      const key = extractPersistMetaKey(JSON.parse(serialized));
      if (key && key === lastPersistedMetaKey) return;
      lastPersistedMetaKey = key;
    } catch {
      // ignore parse failure
    }
  }
  if (statePersistTimer) return;
  statePersistTimer = setTimeout(() => {
    statePersistTimer = null;
    const payload = latestState || serialized;
    void fs.promises
      .mkdir(STATE_DIR, { recursive: true })
      .then(() => fs.promises.writeFile(STATE_FILE, payload, 'utf8'))
      .catch(() => {
        // ignore disk write errors
      });
  }, 4000);
  if (typeof statePersistTimer.unref === 'function') statePersistTimer.unref();
}

function getStartupEnabled() {
  return new Promise((resolve) => {
    execFile(
      'reg.exe',
      ['query', STARTUP_REG_KEY, '/v', STARTUP_REG_NAME],
      { windowsHide: true, timeout: 4000 },
      (err) => resolve(!err),
    );
  });
}

function setStartupEnabled(enabled) {
  return new Promise((resolve) => {
    const args = enabled
      ? [
          'add',
          STARTUP_REG_KEY,
          '/v',
          STARTUP_REG_NAME,
          '/t',
          'REG_SZ',
          '/d',
          `wscript.exe "${STARTUP_VBS_PATH}"`,
          '/f',
        ]
      : ['delete', STARTUP_REG_KEY, '/v', STARTUP_REG_NAME, '/f'];
    execFile('reg.exe', args, { windowsHide: true, timeout: 4000 }, () => {
      void getStartupEnabled().then(resolve);
    });
  });
}

let islandVisible = false;
let latestState = loadPersistedState();
let disconnectTimer = null;
let pendingAction = null;
let pendingVolume = null;
let activeAppClientId = null;
let activeAppIsPlaying = false;
let hostMeta = { hotkeyRegistered: false, hotkey: 'Alt+Q' };
const sseClients = new Set();

function hasConnectedHost() {
  for (const client of sseClients) {
    if (client.role === 'host') return true;
  }
  return false;
}

function hasConnectedApp() {
  for (const client of sseClients) {
    if (client.role === 'app') return true;
  }
  return false;
}

function hasAppClientId(clientId) {
  if (!clientId) return false;
  for (const client of sseClients) {
    if (client.role === 'app' && client.clientId === clientId) return true;
  }
  return false;
}

function getLatestAppClient() {
  let last = null;
  for (const client of sseClients) {
    if (client.role === 'app') last = client;
  }
  return last;
}

function sendSse(client, eventName, dataStr) {
  try {
    client.res.write(`event: ${eventName}\ndata: ${dataStr}\n\n`);
  } catch {
    sseClients.delete(client);
  }
}

function broadcastToRole(role, eventName, dataStr) {
  for (const client of sseClients) {
    if (client.role === role) {
      sendSse(client, eventName, dataStr);
    }
  }
}

function sendToActiveApp(eventName, dataStr) {
  if (activeAppClientId) {
    for (const client of sseClients) {
      if (client.role === 'app' && client.clientId === activeAppClientId) {
        sendSse(client, eventName, dataStr);
        return true;
      }
    }
  }
  const fallback = getLatestAppClient();
  if (fallback) {
    activeAppClientId = fallback.clientId || null;
    sendSse(fallback, eventName, dataStr);
    return true;
  }
  return false;
}

function broadcastAll(eventName, dataStr) {
  for (const client of sseClients) {
    sendSse(client, eventName, dataStr);
  }
}

function readBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > maxBytes) {
        reject(new Error('Body too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      resolve(Buffer.concat(chunks).toString('utf8'));
    });
    req.on('error', reject);
  });
}

function handleEvents(req, reqUrl, res) {
  if (!verifyLocalRequest(req, res)) return;

  const roleParam = (reqUrl.searchParams.get('role') || 'app').toLowerCase();
  const role = roleParam === 'host' ? 'host' : 'app';
  const clientId = role === 'app' ? (reqUrl.searchParams.get('clientId') || '').trim() || null : null;

  res.writeHead(200, {
    'Content-Type': 'text/event-stream; charset=utf-8',
    'Cache-Control': 'no-cache, no-transform',
    Connection: 'keep-alive',
    'X-Accel-Buffering': 'no',
  });
  if (typeof res.flushHeaders === 'function') res.flushHeaders();

  const client = { res, role, clientId };
  sseClients.add(client);

  if (role === 'app') {
    if (disconnectTimer) {
      clearTimeout(disconnectTimer);
      disconnectTimer = null;
    }
    if (clientId && (!activeAppClientId || !hasAppClientId(activeAppClientId) || !activeAppIsPlaying)) {
      activeAppClientId = clientId;
    }
    if (pendingVolume !== null) {
      const volToApply = pendingVolume;
      const volTimer = setTimeout(() => {
        if (pendingVolume === volToApply && sseClients.has(client)) {
          pendingVolume = null;
          sendSse(client, 'action', JSON.stringify({ action: 'setVolume', value: volToApply }));
        }
      }, 300);
      if (typeof volTimer.unref === 'function') volTimer.unref();
    }
    if (pendingAction && Date.now() - pendingAction.ts < 25000) {
      const queued = pendingAction;
      const timer = setTimeout(() => {
        if (!pendingAction || pendingAction.ts !== queued.ts) return;
        if (!sseClients.has(client)) return;
        pendingAction = null;
        sendSse(client, 'action', JSON.stringify({ action: queued.action, value: queued.value }));
      }, 350);
      if (typeof timer.unref === 'function') timer.unref();
    }
  }

  // Immediately push authoritative visibility
  sendSse(client, 'visibility', JSON.stringify({ visible: islandVisible }));

  if (role === 'host') {
    if (latestState !== null) {
      sendSse(client, 'state', latestState);
    }
    sendSse(client, 'action', JSON.stringify({ action: 'app-status', value: hasConnectedApp() }));
    broadcastToRole('app', 'action', JSON.stringify({ action: 'host-status', value: true }));
    broadcastToRole('app', 'action', JSON.stringify({ action: 'host-meta', value: hostMeta }));
  } else {
    sendSse(client, 'action', JSON.stringify({ action: 'host-status', value: hasConnectedHost() }));
    sendSse(client, 'action', JSON.stringify({ action: 'host-meta', value: hostMeta }));
    broadcastToRole('host', 'action', JSON.stringify({ action: 'app-status', value: true }));
  }

  const pingTimer = setInterval(() => {
    try {
      res.write(': ping\n\n');
    } catch {
      clearInterval(pingTimer);
      sseClients.delete(client);
    }
  }, 20000);

  res.on('close', () => {
    clearInterval(pingTimer);
    sseClients.delete(client);
    if (role === 'host') {
      const connected = hasConnectedHost();
      if (!connected) {
        hostMeta = { ...hostMeta, hotkeyRegistered: false };
      }
      broadcastToRole('app', 'action', JSON.stringify({ action: 'host-status', value: connected }));
      broadcastToRole('app', 'action', JSON.stringify({ action: 'host-meta', value: hostMeta }));
    } else {
      if (clientId && activeAppClientId === clientId) {
        activeAppIsPlaying = false;
        const nextApp = getLatestAppClient();
        activeAppClientId = nextApp?.clientId || null;
      }
      if (!hasConnectedApp()) {
        activeAppIsPlaying = false;
        // Keep islandVisible unchanged so the island stays open even with the app closed!
        if (disconnectTimer) clearTimeout(disconnectTimer);
        disconnectTimer = setTimeout(() => {
          disconnectTimer = null;
          if (hasConnectedApp()) return;
          if (latestState) {
            try {
              const parsed = JSON.parse(latestState);
              parsed.isPlaying = false;
              parsed.isBuffering = false;
              latestState = JSON.stringify(parsed);
              broadcastToRole('host', 'state', latestState);
              schedulePersistState(latestState, true);
            } catch {
              // ignore
            }
          }
          broadcastToRole('host', 'action', JSON.stringify({ action: 'app-status', value: false }));
        }, 1500);
        if (typeof disconnectTimer.unref === 'function') disconnectTimer.unref();
      }
    }
  });
}

function serveFile(filePath, contentType, res, cacheControl) {
  fs.stat(filePath, (err, stats) => {
    if (err || !stats.isFile()) {
      res.statusCode = 404;
      res.end('Not found');
      return;
    }
    res.statusCode = 200;
    res.setHeader('Content-Type', contentType);
    res.setHeader('Content-Length', stats.size);
    if (cacheControl) {
      res.setHeader('Cache-Control', cacheControl);
    }
    const stream = fs.createReadStream(filePath);
    stream.on('error', () => {
      if (!res.headersSent) {
        res.statusCode = 500;
        res.end('Internal error');
      } else if (!res.writableEnded) {
        res.end();
      }
    });
    stream.pipe(res);
  });
}

function serveStatic(pathname, res) {
  let decoded;
  try {
    decoded = decodeURIComponent(pathname);
  } catch {
    res.statusCode = 400;
    res.end('Bad request');
    return;
  }

  const relativePath = decoded.replace(/^\/+/, '');
  const resolvedDist = path.resolve(DIST_DIR);
  const candidate = path.resolve(resolvedDist, relativePath || 'index.html');

  if (candidate !== resolvedDist && !candidate.startsWith(resolvedDist + path.sep)) {
    res.statusCode = 403;
    res.end('Forbidden');
    return;
  }

  let targetFile = candidate;
  let exists = false;
  try {
    const stat = fs.statSync(candidate);
    if (stat.isFile()) {
      exists = true;
    } else if (stat.isDirectory()) {
      const idx = path.join(candidate, 'index.html');
      if (fs.existsSync(idx) && fs.statSync(idx).isFile()) {
        targetFile = idx;
        exists = true;
      }
    }
  } catch {
    exists = false;
  }

  if (!exists) {
    if (!path.extname(decoded)) {
      targetFile = path.join(resolvedDist, 'index.html');
      exists = fs.existsSync(targetFile);
    }
  }

  if (!exists) {
    res.statusCode = 404;
    res.end('Not found');
    return;
  }

  const ext = path.extname(targetFile).toLowerCase();
  const mime = MIME_TYPES[ext] || 'application/octet-stream';
  const relNormalized = path.relative(resolvedDist, targetFile).replace(/\\/g, '/');
  const cacheControl = relNormalized === 'index.html'
    ? 'no-cache'
    : relNormalized.startsWith('assets/') || relNormalized.startsWith('fonts/')
      ? 'public, max-age=31536000, immutable'
      : 'no-cache';
  serveFile(targetFile, mime, res, cacheControl);
}

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url || '/', `http://${HOST}:${PORT}`);
  const { pathname } = reqUrl;

  if (pathname === '/local-proxy/health') {
    if (!verifyLocalRequest(req, res)) return;
    res.statusCode = 200;
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    res.setHeader('Cache-Control', 'no-store');
    res.end(
      JSON.stringify({
        ok: true,
        appConnected: hasConnectedApp(),
        islandHostConnected: hasConnectedHost(),
        islandVisible,
        hotkeyRegistered: hostMeta.hotkeyRegistered,
        hotkey: hostMeta.hotkey,
      }),
    );
    return;
  }

  if (pathname === '/local-proxy/events' && req.method === 'GET') {
    handleEvents(req, reqUrl, res);
    return;
  }

  if (pathname === '/local-proxy/host-meta') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    if (req.method === 'POST') {
      try {
        const body = await readBody(req, 8 * 1024);
        const parsed = JSON.parse(body || '{}');
        hostMeta = {
          hotkeyRegistered: Boolean(parsed.hotkeyRegistered),
          hotkey: typeof parsed.hotkey === 'string' && parsed.hotkey ? parsed.hotkey : hostMeta.hotkey,
        };
        broadcastToRole('app', 'action', JSON.stringify({ action: 'host-meta', value: hostMeta }));
        res.statusCode = 204;
        res.end();
      } catch {
        res.statusCode = 400;
        res.end('Invalid host-meta payload');
      }
      return;
    }
  }

  if (pathname === '/local-proxy/toggle-island') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    if (req.method === 'POST') {
      try {
        const body = await readBody(req, 8 * 1024);
        if (body && body.trim()) {
          const parsed = JSON.parse(body);
          if (typeof parsed.visible === 'boolean') {
            islandVisible = parsed.visible;
          } else {
            islandVisible = !islandVisible;
          }
        } else {
          islandVisible = !islandVisible;
        }
        broadcastAll('visibility', JSON.stringify({ visible: islandVisible }));
        res.statusCode = 200;
        res.setHeader('Content-Type', 'application/json; charset=utf-8');
        res.end(JSON.stringify({ visible: islandVisible }));
      } catch {
        res.statusCode = 400;
        res.end('Invalid toggle-island payload');
      }
      return;
    }
  }

  if (pathname === '/local-proxy/state') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    if (req.method === 'POST') {
      try {
        const body = await readBody(req, 256 * 1024);
        const parsed = JSON.parse(body);
        if (parsed && typeof parsed === 'object') {
          const senderId = typeof req.headers['x-mp-client-id'] === 'string'
            ? req.headers['x-mp-client-id'].trim()
            : '';

          if (senderId) {
            if (parsed.isPlaying === true && activeAppClientId !== senderId) {
              activeAppClientId = senderId;
              activeAppIsPlaying = true;
              for (const client of sseClients) {
                if (client.role === 'app' && client.clientId && client.clientId !== senderId) {
                  sendSse(client, 'action', JSON.stringify({ action: 'pauseOther' }));
                }
              }
            } else if (
              activeAppClientId &&
              activeAppClientId !== senderId &&
              hasAppClientId(activeAppClientId)
            ) {
              // Ignore background/secondary tab state so it doesn't clobber the active player on the Island
              res.statusCode = 204;
              res.end();
              return;
            } else if (activeAppClientId === senderId) {
              activeAppIsPlaying = parsed.isPlaying === true;
            }
          }

          delete parsed.visible;
          latestState = JSON.stringify(parsed);
          broadcastToRole('host', 'state', latestState);
          schedulePersistState(latestState);
        }
        res.statusCode = 204;
        res.end();
      } catch {
        res.statusCode = 400;
        res.end('Invalid state payload');
      }
      return;
    }
  }

  if (pathname === '/local-proxy/action') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    if (req.method === 'POST') {
      try {
        const body = await readBody(req, 32 * 1024);
        const parsed = JSON.parse(body);
        if (!parsed || typeof parsed.action !== 'string') {
          res.statusCode = 400;
          res.end('Missing action');
          return;
        }
        if (parsed.action === 'hide') {
          islandVisible = false;
          broadcastAll('visibility', JSON.stringify({ visible: false }));
          res.statusCode = 204;
          res.end();
          return;
        }
        if (parsed.action === 'toggleIsland') {
          islandVisible = !islandVisible;
          broadcastAll('visibility', JSON.stringify({ visible: islandVisible }));
          res.statusCode = 204;
          res.end();
          return;
        }
        if (parsed.action === 'resetIslandPos') {
          broadcastToRole('host', 'action', JSON.stringify({ action: 'reset-pos' }));
          res.statusCode = 204;
          res.end();
          return;
        }
        const compact = JSON.stringify({ action: parsed.action, value: parsed.value });
        if (['playPause', 'next', 'prev', 'seek', 'volumeDelta'].includes(parsed.action)) {
          if (!hasConnectedApp()) {
            if (parsed.action === 'volumeDelta') {
              const delta = Number(parsed.value) || 0;
              try {
                const stateObj = latestState ? JSON.parse(latestState) : {};
                const curVol = typeof stateObj.volume === 'number' ? stateObj.volume : 74;
                const nextVol = Math.max(0, Math.min(100, Math.round(curVol + delta)));
                stateObj.volume = nextVol;
                pendingVolume = nextVol;
                latestState = JSON.stringify(stateObj);
                broadcastToRole('host', 'state', latestState);
                schedulePersistState(latestState, true);
              } catch {
                // ignore
              }
            } else {
              pendingAction = { action: parsed.action, value: parsed.value, ts: Date.now() };
            }
          } else {
            sendToActiveApp('action', compact);
          }
        } else {
          broadcastToRole('app', 'action', compact);
        }
        res.statusCode = 204;
        res.end();
      } catch {
        res.statusCode = 400;
        res.end('Invalid action payload');
      }
      return;
    }
  }

  if (pathname === '/local-proxy/app-ready') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    if (req.method === 'POST') {
      if (hasConnectedApp() && pendingVolume !== null) {
        const volToApply = pendingVolume;
        pendingVolume = null;
        sendToActiveApp('action', JSON.stringify({ action: 'setVolume', value: volToApply }));
      }
      if (hasConnectedApp() && pendingAction && Date.now() - pendingAction.ts < 25000) {
        const queued = pendingAction;
        pendingAction = null;
        sendToActiveApp('action', JSON.stringify({ action: queued.action, value: queued.value }));
      }
      res.statusCode = 204;
      res.end();
      return;
    }
  }

  if (pathname === '/local-proxy/startup') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: req.method === 'POST' })) return;
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    if (req.method === 'GET') {
      const enabled = await getStartupEnabled();
      res.statusCode = 200;
      res.end(JSON.stringify({ enabled }));
      return;
    }
    if (req.method === 'POST') {
      try {
        const body = await readBody(req, 4 * 1024);
        const parsed = JSON.parse(body || '{}');
        const enabled = await setStartupEnabled(Boolean(parsed.enabled));
        res.statusCode = 200;
        res.end(JSON.stringify({ enabled }));
      } catch {
        res.statusCode = 400;
        res.end(JSON.stringify({ error: 'Invalid startup payload' }));
      }
      return;
    }
  }

  if (pathname === '/local-proxy/shutdown' && req.method === 'POST') {
    if (!verifyLocalRequest(req, res, { requireMutationHeader: true })) return;
    res.statusCode = 200;
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    res.end(JSON.stringify({ ok: true }));
    for (const client of sseClients) {
      try {
        client.res.end();
      } catch {
        // ignore
      }
    }
    sseClients.clear();
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 500).unref();
    return;
  }

  if (pathname === '/local-proxy/yt') {
    handleYt(req, reqUrl, res);
    return;
  }

  if (pathname === '/local-proxy/stream') {
    void handleStream(req, reqUrl, res);
    return;
  }

  if (pathname.startsWith('/local-proxy/')) {
    if (!verifyLocalRequest(req, res)) return;
    res.statusCode = 405;
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.end('Method not allowed or unknown local-proxy endpoint');
    return;
  }

  if (pathname === '/favicon.ico' && fs.existsSync(ICON_PATH)) {
    serveFile(ICON_PATH, 'image/x-icon', res, 'public, max-age=86400');
    return;
  }

  serveStatic(pathname, res);
});

server.on('error', (err) => {
  if (err && err.code === 'EADDRINUSE') {
    process.exit(0);
  }
  console.error(err);
  process.exit(1);
});

server.listen(PORT, HOST, () => {
  // Ready on http://127.0.0.1:45173
});
