import { execFile } from 'node:child_process';
import dns from 'node:dns/promises';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import { Readable } from 'node:stream';

const YT_ID_RE = /^[A-Za-z0-9_-]{6,20}$/;
const MAX_YT_CACHE_ENTRIES = 150;
const YT_CACHE_TTL_MS = 3 * 60 * 60 * 1000;
const MAX_REDIRECT_HOPS = 5;

export function resolveYtDlpBinary() {
  const localAppData = process.env.LOCALAPPDATA || '';
  const pkgRoot = path.join(localAppData, 'Microsoft', 'WinGet', 'Packages');
  if (pkgRoot && fs.existsSync(pkgRoot)) {
    try {
      for (const entry of fs.readdirSync(pkgRoot)) {
        if (entry.toLowerCase().startsWith('yt-dlp.yt-dlp')) {
          const direct = path.join(pkgRoot, entry, 'yt-dlp.exe');
          if (fs.existsSync(direct)) return direct;
        }
      }
    } catch {
      // ignore
    }
  }
  const winGetLink = path.join(localAppData, 'Microsoft', 'WinGet', 'Links', 'yt-dlp.exe');
  if (localAppData && fs.existsSync(winGetLink)) return winGetLink;
  return 'yt-dlp';
}

export function isAllowedLoopbackOrigin(origin, expectedPort) {
  if (!origin || typeof origin !== 'string') return false;
  try {
    const u = new URL(origin);
    if (u.protocol !== 'http:') return false;
    const h = u.hostname.toLowerCase();
    if (h !== '127.0.0.1' && h !== 'localhost') return false;
    if (expectedPort) {
      return Number(u.port || 80) === Number(expectedPort);
    }
    return true;
  } catch {
    return false;
  }
}

function isAllowedHostHeader(hostHeader, expectedPort) {
  if (!hostHeader || typeof hostHeader !== 'string') return true;
  try {
    const u = new URL(`http://${hostHeader}`);
    const h = u.hostname.replace(/^\[|\]$/g, '').toLowerCase();
    if (h !== '127.0.0.1' && h !== 'localhost') return false;
    if (expectedPort && Number(u.port || 80) !== Number(expectedPort)) return false;
    return true;
  } catch {
    return false;
  }
}

export function applyCorsHeaders(req, res, expectedPort) {
  const origin = req.headers?.origin;
  const port = expectedPort ?? req.socket?.localPort;
  if (origin && isAllowedLoopbackOrigin(origin, port)) {
    res.setHeader('Access-Control-Allow-Origin', origin);
    res.setHeader('Vary', 'Origin');
  }
}

/**
 * Blocks DNS rebinding, cross-origin websites, and cross-site fetches from abusing local APIs.
 * For mutating control endpoints (requireMutationHeader: true), allows only:
 *   - requests carrying an allowed loopback Origin header matching this server port, OR
 *   - Sec-Fetch-Site: same-origin, OR
 *   - native desktop helper header X-MP-Client: MusicPlayerIsland.
 */
export function verifyLocalRequest(req, res, options = {}) {
  const { requireMutationHeader = false } = options;
  const expectedPort = options.expectedPort ?? req.socket?.localPort;
  const hostHeader = typeof req.headers?.host === 'string' ? req.headers.host : '';
  const origin = typeof req.headers?.origin === 'string' ? req.headers.origin : '';
  const secFetchSite = typeof req.headers?.['sec-fetch-site'] === 'string'
    ? req.headers['sec-fetch-site'].toLowerCase()
    : '';
  const clientHeader = typeof req.headers?.['x-mp-client'] === 'string'
    ? req.headers['x-mp-client']
    : '';

  if (hostHeader && !isAllowedHostHeader(hostHeader, expectedPort)) {
    res.statusCode = 403;
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.end('Forbidden host');
    return false;
  }

  if (origin && !isAllowedLoopbackOrigin(origin, expectedPort)) {
    res.statusCode = 403;
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.end('Forbidden origin');
    return false;
  }

  if (secFetchSite && secFetchSite !== 'same-origin' && secFetchSite !== 'none') {
    res.statusCode = 403;
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.end('Forbidden cross-site request');
    return false;
  }

  if (req.method === 'OPTIONS') {
    applyCorsHeaders(req, res, expectedPort);
    res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Range, Content-Type, X-MP-Client, X-MP-Client-Id');
    res.statusCode = 204;
    res.end();
    return false;
  }

  if (requireMutationHeader) {
    const trusted =
      (origin && isAllowedLoopbackOrigin(origin, expectedPort)) ||
      secFetchSite === 'same-origin' ||
      clientHeader === 'MusicPlayerIsland';
    if (!trusted) {
      res.statusCode = 403;
      res.setHeader('Content-Type', 'text/plain; charset=utf-8');
      res.end('Forbidden: missing local client verification');
      return false;
    }
  }

  applyCorsHeaders(req, res, expectedPort);
  return true;
}

function parseIpv4Octets(ip) {
  const parts = ip.split('.');
  if (parts.length !== 4) return null;
  const nums = parts.map((p) => Number(p));
  if (nums.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return null;
  return nums;
}

function isBlockedIpv4(octets) {
  const [a, b] = octets;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT
  if (a === 169 && b === 254) return true; // link-local / cloud metadata
  if (a === 172 && b >= 16 && b <= 31) return true; // RFC1918
  if (a === 192 && b === 168) return true; // RFC1918
  if (a >= 224) return true; // multicast / reserved
  return false;
}

function expandIpv6ToHextets(ip) {
  const clean = ip.toLowerCase().split('%')[0];
  let work = clean;
  if (work.includes('.')) {
    const lastColon = work.lastIndexOf(':');
    const v4 = parseIpv4Octets(work.slice(lastColon + 1));
    if (!v4) return null;
    const h1 = ((v4[0] << 8) | v4[1]).toString(16);
    const h2 = ((v4[2] << 8) | v4[3]).toString(16);
    work = `${work.slice(0, lastColon + 1)}${h1}:${h2}`;
  }
  const halves = work.split('::');
  if (halves.length > 2) return null;
  const left = halves[0] ? halves[0].split(':').filter(Boolean) : [];
  const right = halves.length === 2 && halves[1] ? halves[1].split(':').filter(Boolean) : [];
  const missing = 8 - (left.length + right.length);
  if (missing < 0) return null;
  const full = halves.length === 2
    ? [...left, ...Array(missing).fill('0'), ...right]
    : left;
  if (full.length !== 8) return null;
  const vals = full.map((part) => parseInt(part, 16));
  if (vals.some((v) => Number.isNaN(v) || v < 0 || v > 0xffff)) return null;
  return vals;
}

export function isPrivateOrReservedIp(rawIp) {
  const ip = String(rawIp || '').trim().replace(/^\[|\]$/g, '').split('%')[0];
  const family = net.isIP(ip);
  if (family === 4) {
    const octets = parseIpv4Octets(ip);
    return octets ? isBlockedIpv4(octets) : true;
  }
  if (family === 6) {
    const h = expandIpv6ToHextets(ip);
    if (!h) return true;
    const allZero = h.every((v) => v === 0);
    const isLoopback = h.slice(0, 7).every((v) => v === 0) && h[7] === 1;
    if (allZero || isLoopback) return true;
    // IPv4-mapped ::ffff:0:0/96
    const isV4Mapped =
      h[0] === 0 && h[1] === 0 && h[2] === 0 && h[3] === 0 && h[4] === 0 && h[5] === 0xffff;
    if (isV4Mapped) {
      const octets = [(h[6] >> 8) & 0xff, h[6] & 0xff, (h[7] >> 8) & 0xff, h[7] & 0xff];
      return isBlockedIpv4(octets);
    }
    // IPv4-compatible ::a.b.c.d (deprecated)
    const isV4Compat =
      h[0] === 0 && h[1] === 0 && h[2] === 0 && h[3] === 0 && h[4] === 0 && h[5] === 0;
    if (isV4Compat) {
      const octets = [(h[6] >> 8) & 0xff, h[6] & 0xff, (h[7] >> 8) & 0xff, h[7] & 0xff];
      return isBlockedIpv4(octets);
    }
    // NAT64 well-known prefix 64:ff9b::/96
    const isNat64 =
      h[0] === 0x0064 && h[1] === 0xff9b && h[2] === 0 && h[3] === 0 && h[4] === 0 && h[5] === 0;
    if (isNat64) {
      const octets = [(h[6] >> 8) & 0xff, h[6] & 0xff, (h[7] >> 8) & 0xff, h[7] & 0xff];
      return isBlockedIpv4(octets);
    }
    if ((h[0] & 0xfe00) === 0xfc00) return true; // fc00::/7 ULA
    if ((h[0] & 0xffc0) === 0xfe80) return true; // fe80::/10 link-local
    if ((h[0] & 0xff00) === 0xff00) return true; // ff00::/8 multicast
    return false;
  }
  return false;
}

export async function validateSafeUpstreamUrl(rawUrl) {
  let target;
  try {
    target = new URL(rawUrl);
  } catch {
    throw new Error('Invalid URL');
  }
  if (target.protocol !== 'http:' && target.protocol !== 'https:') {
    throw new Error('Forbidden scheme');
  }
  const host = target.hostname.replace(/^\[|\]$/g, '').toLowerCase();
  if (
    !host ||
    host === 'localhost' ||
    host === '0.0.0.0' ||
    host.endsWith('.localhost') ||
    host.endsWith('.local') ||
    host.endsWith('.internal')
  ) {
    throw new Error('Blocked host');
  }
  if (net.isIP(host)) {
    if (isPrivateOrReservedIp(host)) {
      throw new Error('Blocked IP');
    }
    return target;
  }
  let records;
  try {
    records = await dns.lookup(host, { all: true, verbatim: true });
  } catch {
    throw new Error('DNS lookup failed');
  }
  if (!records.length || records.some((r) => isPrivateOrReservedIp(r.address))) {
    throw new Error('Blocked resolved IP');
  }
  return target;
}

function pruneYtCache(cache) {
  const now = Date.now();
  for (const [k, v] of cache) {
    if (v.expiresAt <= now) cache.delete(k);
  }
  while (cache.size > MAX_YT_CACHE_ENTRIES) {
    const oldestKey = cache.keys().next().value;
    if (oldestKey === undefined) break;
    cache.delete(oldestKey);
  }
}

export function createYtHandler() {
  const ytDlpBin = resolveYtDlpBinary();
  const ytCache = new Map();
  const ytInFlight = new Map();

  return function handleYt(req, reqUrl, res) {
    if (!verifyLocalRequest(req, res)) return;

    const id = (reqUrl.searchParams.get('id') || '').trim();
    const forceRefresh = reqUrl.searchParams.get('refresh') === '1';
    res.setHeader('Content-Type', 'application/json; charset=utf-8');

    if (!YT_ID_RE.test(id)) {
      res.statusCode = 400;
      res.end(JSON.stringify({ error: 'Invalid YouTube video ID' }));
      return;
    }

    if (forceRefresh) {
      ytCache.delete(id);
    }

    const cached = ytCache.get(id);
    if (cached && cached.expiresAt > Date.now()) {
      res.end(
        JSON.stringify({
          url: cached.url,
          proxiedUrl: `/local-proxy/stream?url=${encodeURIComponent(cached.url)}`,
          cached: true,
        }),
      );
      return;
    }
    if (cached) ytCache.delete(id);

    const watchUrl = `https://www.youtube.com/watch?v=${id}`;
    let pending = ytInFlight.get(id);
    if (!pending) {
      pending = new Promise((resolve) => {
        execFile(
          ytDlpBin,
          [
            '--ignore-config',
            '--no-warnings',
            '--js-runtimes',
            `node:${process.execPath}`,
            '-f',
            'bestaudio[ext=m4a]/bestaudio',
            '-g',
            '--no-playlist',
            watchUrl,
          ],
          { timeout: 45000, maxBuffer: 1024 * 1024, windowsHide: true },
          (err, stdout, stderr) => {
            if (err) {
              resolve({
                status: 502,
                body: JSON.stringify({
                  error: 'yt-dlp unavailable or failed to extract stream',
                  detail: (stderr || err.message || '').slice(0, 300),
                }),
              });
              return;
            }
            const extracted = stdout
              .split(/\r?\n/)
              .map((line) => line.trim())
              .find((line) => line.startsWith('http://') || line.startsWith('https://'));

            if (!extracted) {
              resolve({
                status: 404,
                body: JSON.stringify({ error: 'No direct audio URL returned by yt-dlp' }),
              });
              return;
            }

            ytCache.set(id, {
              url: extracted,
              expiresAt: Date.now() + YT_CACHE_TTL_MS,
            });
            pruneYtCache(ytCache);

            resolve({
              status: 200,
              body: JSON.stringify({
                url: extracted,
                proxiedUrl: `/local-proxy/stream?url=${encodeURIComponent(extracted)}`,
                cached: false,
              }),
            });
          },
        );
      }).finally(() => {
        ytInFlight.delete(id);
      });
      ytInFlight.set(id, pending);
    }

    void pending.then((result) => {
      res.statusCode = result.status;
      res.end(result.body);
    });
  };
}

export function createStreamHandler() {
  return async function handleStream(req, reqUrl, res) {
    if (!verifyLocalRequest(req, res)) return;

    const targetRaw = reqUrl.searchParams.get('url') || '';
    let currentUrl;
    try {
      currentUrl = await validateSafeUpstreamUrl(targetRaw);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Blocked URL target';
      res.statusCode = msg === 'Invalid URL' ? 400 : 403;
      res.end(msg);
      return;
    }

    const abort = new AbortController();
    const timeout = setTimeout(() => abort.abort(), 30000);
    let activeStream = null;
    res.on('close', () => {
      clearTimeout(timeout);
      abort.abort();
      if (activeStream && !activeStream.destroyed) {
        activeStream.destroy();
      }
    });

    try {
      const headers = {
        'User-Agent':
          'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
      };
      if (typeof req.headers.range === 'string') {
        headers.Range = req.headers.range;
      }

      let upstream = null;
      for (let hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
        upstream = await fetch(currentUrl.toString(), {
          headers,
          redirect: 'manual',
          signal: abort.signal,
        });
        if (
          upstream.status >= 300 &&
          upstream.status < 400 &&
          [301, 302, 303, 307, 308].includes(upstream.status)
        ) {
          const location = upstream.headers.get('location');
          if (!location) break;
          if (hop === MAX_REDIRECT_HOPS) {
            clearTimeout(timeout);
            res.statusCode = 502;
            res.end('Too many redirects');
            return;
          }
          const nextRaw = new URL(location, currentUrl).toString();
          try {
            currentUrl = await validateSafeUpstreamUrl(nextRaw);
          } catch {
            clearTimeout(timeout);
            res.statusCode = 403;
            res.end('Blocked redirect target');
            return;
          }
          await upstream.body?.cancel().catch(() => {});
          continue;
        }
        break;
      }

      clearTimeout(timeout);
      if (!upstream) {
        res.statusCode = 502;
        res.end('Upstream stream error');
        return;
      }

      res.statusCode = upstream.status;
      applyCorsHeaders(req, res);
      res.setHeader('Access-Control-Expose-Headers', 'Content-Length, Content-Range, Accept-Ranges');

      for (const h of ['content-type', 'content-length', 'content-range', 'accept-ranges']) {
        const v = upstream.headers.get(h);
        if (v) res.setHeader(h, v);
      }

      if (!upstream.body) {
        res.end();
        return;
      }

      const nodeStream = Readable.fromWeb(upstream.body);
      activeStream = nodeStream;
      nodeStream.on('error', () => {
        if (!res.writableEnded) res.end();
      });
      nodeStream.pipe(res);
    } catch {
      clearTimeout(timeout);
      if (!res.headersSent) {
        res.statusCode = 502;
        applyCorsHeaders(req, res);
        res.end('Upstream stream error');
      } else if (!res.writableEnded) {
        res.end();
      }
    }
  };
}
