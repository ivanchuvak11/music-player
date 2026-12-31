import type HlsType from 'hls.js';
import type { UnifiedTrack } from '../types/music';
import { getLocalProxyPort, isTauriRuntime, resolveYouTubeViaTauri } from '../bridge/tauriBridge';

const EQ_FREQUENCIES = [60, 230, 910, 3600, 14000];

let hlsClassPromise: Promise<typeof HlsType> | null = null;
function loadHlsLight(): Promise<typeof HlsType> {
  if (!hlsClassPromise) {
    hlsClassPromise = import('hls.js/light').then((m) => m.default);
  }
  return hlsClassPromise;
}

export interface AudioCallbacks {
  onTimeUpdate: (currentSec: number, durationSec: number) => void;
  onEnded: () => void;
  onStateChange: (playing: boolean, buffering: boolean) => void;
  onError: (message: string) => void;
}

class AudioEngine {
  private audio: HTMLAudioElement;
  private hls: HlsType | null = null;
  private ctx: AudioContext | null = null;
  private sourceNode: MediaElementAudioSourceNode | null = null;
  private preampNode: GainNode | null = null;
  private eqFilters: BiquadFilterNode[] = [];
  private bassBoostNode: BiquadFilterNode | null = null;
  private compressorNode: DynamicsCompressorNode | null = null;
  private loudnessMakeupNode: GainNode | null = null;
  private gainNode: GainNode | null = null;
  private analyser: AnalyserNode | null = null;
  private callbacks: AudioCallbacks | null = null;
  private targetVolume = 0.74;
  private eqEnabled = true;
  private eqBands = [4, 2, -2, 3, 5];
  private bassBoost = true;
  private autoPreamp = true;
  private loudness = false;
  private graphReady = false;
  private activeLoadId = 0;
  private retriedLoadId = 0;
  private currentTrack: UnifiedTrack | null = null;
  private currentServerBaseUrl = '';
  private prefetchedIds = new Set<string>();
  private fadeTimer: number | null = null;

  constructor() {
    this.audio = new Audio();
    this.audio.preload = 'auto';
    this.audio.crossOrigin = 'anonymous';
    this.audio.addEventListener('timeupdate', () => {
      this.callbacks?.onTimeUpdate(
        this.audio.currentTime || 0,
        Number.isFinite(this.audio.duration) ? this.audio.duration : 0,
      );
    });
    this.audio.addEventListener('ended', () => this.callbacks?.onEnded());
    this.audio.addEventListener('play', () => this.callbacks?.onStateChange(true, false));
    this.audio.addEventListener('pause', () => this.callbacks?.onStateChange(false, false));
    this.audio.addEventListener('waiting', () => this.callbacks?.onStateChange(!this.audio.paused, true));
    this.audio.addEventListener('playing', () => this.callbacks?.onStateChange(true, false));
    this.audio.addEventListener('error', () => {
      const currentSrc = this.audio.getAttribute('src');
      if (currentSrc && !this.hls) {
        // Retry once with forced yt-dlp refresh if a cached googlevideo.com URL expired or IP changed
        if (this.currentTrack?.source === 'youtube' && this.retriedLoadId !== this.activeLoadId) {
          this.retriedLoadId = this.activeLoadId;
          const resumeAt = this.audio.currentTime || 0;
          void this.loadAndPlay(this.currentTrack, this.currentServerBaseUrl, resumeAt, true);
          return;
        }
        this.callbacks?.onStateChange(false, false);
        this.callbacks?.onError('Не вдалося відтворити аудіопотік цього треку.');
      }
    });
  }

  setCallbacks(cb: AudioCallbacks) {
    this.callbacks = cb;
  }

  private ensureAudioGraph() {
    if (this.graphReady) {
      if (this.ctx && this.ctx.state === 'suspended') {
        void this.ctx.resume().catch(() => {});
      }
      return;
    }
    try {
      const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      this.ctx = new AudioCtx();
      this.sourceNode = this.ctx.createMediaElementSource(this.audio);

      this.preampNode = this.ctx.createGain();
      this.preampNode.gain.value = 1;

      this.eqFilters = EQ_FREQUENCIES.map((freq, idx) => {
        const filter = this.ctx!.createBiquadFilter();
        filter.type = idx === 0 ? 'lowshelf' : idx === EQ_FREQUENCIES.length - 1 ? 'highshelf' : 'peaking';
        filter.frequency.value = freq;
        filter.Q.value = 1.05;
        filter.gain.value = 0;
        return filter;
      });

      this.bassBoostNode = this.ctx.createBiquadFilter();
      this.bassBoostNode.type = 'lowshelf';
      this.bassBoostNode.frequency.value = 80;
      this.bassBoostNode.gain.value = 0;

      this.compressorNode = this.ctx.createDynamicsCompressor();
      this.compressorNode.threshold.value = 0;
      this.compressorNode.knee.value = 0;
      this.compressorNode.ratio.value = 1;
      this.compressorNode.attack.value = 0.01;
      this.compressorNode.release.value = 0.2;

      this.loudnessMakeupNode = this.ctx.createGain();
      this.loudnessMakeupNode.gain.value = 1;

      this.gainNode = this.ctx.createGain();
      this.gainNode.gain.value = this.targetVolume;

      this.analyser = this.ctx.createAnalyser();
      this.analyser.fftSize = 256;
      this.analyser.smoothingTimeConstant = 0.8;

      let prev: AudioNode = this.sourceNode;
      prev.connect(this.preampNode);
      prev = this.preampNode;
      for (const f of this.eqFilters) {
        prev.connect(f);
        prev = f;
      }
      prev.connect(this.bassBoostNode);
      this.bassBoostNode.connect(this.compressorNode);
      this.compressorNode.connect(this.loudnessMakeupNode);
      this.loudnessMakeupNode.connect(this.gainNode);
      this.gainNode.connect(this.analyser);
      this.analyser.connect(this.ctx.destination);

      this.graphReady = true;
      this.applyEqState();
      if (this.ctx.state === 'suspended') {
        void this.ctx.resume().catch(() => {});
      }
    } catch {
      // Fallback to native HTMLAudioElement volume if Web Audio is unavailable
    }
  }

  private destroyHls() {
    if (this.hls) {
      this.hls.destroy();
      this.hls = null;
    }
  }

  private applyEqState() {
    if (!this.graphReady || !this.ctx) return;
    const now = this.ctx.currentTime;

    this.eqFilters.forEach((filter, idx) => {
      filter.gain.setTargetAtTime(this.eqEnabled ? (this.eqBands[idx] ?? 0) : 0, now, 0.02);
    });

    if (this.bassBoostNode) {
      this.bassBoostNode.gain.setTargetAtTime(this.eqEnabled && this.bassBoost ? 4.5 : 0, now, 0.02);
    }

    if (this.preampNode) {
      if (this.eqEnabled && this.autoPreamp) {
        const maxBoost = Math.max(0, ...this.eqBands, this.bassBoost ? 4.5 : 0);
        const linear = Math.pow(10, -maxBoost / 20);
        this.preampNode.gain.setTargetAtTime(linear, now, 0.02);
      } else {
        this.preampNode.gain.setTargetAtTime(1, now, 0.02);
      }
    }

    if (this.compressorNode && this.loudnessMakeupNode) {
      if (this.eqEnabled && this.loudness) {
        this.compressorNode.threshold.setTargetAtTime(-18, now, 0.02);
        this.compressorNode.knee.setTargetAtTime(18, now, 0.02);
        this.compressorNode.ratio.setTargetAtTime(3.5, now, 0.02);
        this.compressorNode.attack.setTargetAtTime(0.01, now, 0.02);
        this.compressorNode.release.setTargetAtTime(0.2, now, 0.02);
        this.loudnessMakeupNode.gain.setTargetAtTime(1.18, now, 0.02);
      } else {
        this.compressorNode.threshold.setTargetAtTime(0, now, 0.02);
        this.compressorNode.knee.setTargetAtTime(0, now, 0.02);
        this.compressorNode.ratio.setTargetAtTime(1, now, 0.02);
        this.loudnessMakeupNode.gain.setTargetAtTime(1, now, 0.02);
      }
    }
  }

  setEq(enabled: boolean, bands: number[], bassBoost: boolean, autoPreamp = true, loudness = false) {
    this.eqEnabled = enabled;
    this.eqBands = [...bands];
    this.bassBoost = bassBoost;
    this.autoPreamp = autoPreamp;
    this.loudness = loudness;
    this.applyEqState();
  }

  setVolume(vol01: number) {
    const clamped = Math.max(0, Math.min(1, vol01));
    this.targetVolume = clamped;
    if (this.gainNode && this.ctx) {
      this.gainNode.gain.cancelScheduledValues(this.ctx.currentTime);
      this.gainNode.gain.setTargetAtTime(clamped, this.ctx.currentTime, 0.03);
      this.audio.volume = 1;
    } else {
      this.audio.volume = clamped;
    }
  }

  getFrequencyData(target: Uint8Array<ArrayBuffer>): boolean {
    if (!this.analyser) return false;
    this.analyser.getByteFrequencyData(target);
    return true;
  }

  seek(seconds: number) {
    if (Number.isFinite(seconds) && seconds >= 0) {
      this.audio.currentTime = seconds;
    }
  }

  positionSeconds(): number {
    return this.audio.currentTime;
  }

  hasSource(): boolean {
    return Boolean(this.audio.getAttribute('src') || this.hls);
  }

  async playFromStart(): Promise<void> {
    this.ensureAudioGraph();
    if (!this.hasSource()) return;
    try {
      this.audio.currentTime = 0;
    } catch {
      // ignore if not yet seekable
    }
    if (this.hls) {
      try {
        this.hls.startLoad(0);
      } catch {
        // ignore
      }
    }
    try {
      await this.audio.play();
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') return;
      this.callbacks?.onError('Не вдалося повторно запустити трек.');
    }
  }

  async togglePlay(): Promise<void> {
    this.ensureAudioGraph();
    if (!this.audio.getAttribute('src') && !this.hls) return;
    if (this.audio.paused) {
      try {
        await this.audio.play();
      } catch (err) {
        if (err instanceof DOMException && err.name === 'AbortError') return;
        this.callbacks?.onError('Браузер заблокував автозапуск — натисніть Play ще раз.');
      }
    } else {
      this.audio.pause();
    }
  }

  pause() {
    this.audio.pause();
  }

  cancelFade() {
    if (this.fadeTimer !== null) {
      window.clearTimeout(this.fadeTimer);
      this.fadeTimer = null;
    }
    this.setVolume(this.targetVolume);
  }

  fadeOutAndPause(durationMs = 5000): Promise<void> {
    this.cancelFade();
    if (this.audio.paused) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      const sec = Math.max(0.2, durationMs / 1000);
      if (this.gainNode && this.ctx) {
        const now = this.ctx.currentTime;
        this.gainNode.gain.cancelScheduledValues(now);
        this.gainNode.gain.setValueAtTime(Math.max(0.001, this.gainNode.gain.value), now);
        this.gainNode.gain.linearRampToValueAtTime(0.001, now + sec);
      } else {
        this.audio.volume = Math.max(0, this.targetVolume * 0.25);
      }
      this.fadeTimer = window.setTimeout(() => {
        this.fadeTimer = null;
        this.audio.pause();
        this.setVolume(this.targetVolume);
        resolve();
      }, durationMs);
    });
  }

  prefetchTrack(track: UnifiedTrack | null | undefined): void {
    if (!track || track.source !== 'youtube') return;
    if (this.prefetchedIds.has(track.externalId)) return;
    this.prefetchedIds.add(track.externalId);
    if (this.prefetchedIds.size > 40) {
      const first = this.prefetchedIds.values().next().value;
      if (first) this.prefetchedIds.delete(first);
    }

    if (isTauriRuntime()) {
      void resolveYouTubeViaTauri(track.externalId).catch(() => {
        this.prefetchedIds.delete(track.externalId);
      });
    } else {
      void fetch(`/local-proxy/yt?id=${encodeURIComponent(track.externalId)}`)
        .then((res) => {
          if (!res.ok) this.prefetchedIds.delete(track.externalId);
        })
        .catch(() => {
          this.prefetchedIds.delete(track.externalId);
        });
    }
  }

  private async wrapProxyUrl(rawUrl: string): Promise<string> {
    if (rawUrl.startsWith('blob:') || rawUrl.startsWith('/local-proxy/')) return rawUrl;
    if (isTauriRuntime()) {
      const port = await getLocalProxyPort();
      if (port) return `http://127.0.0.1:${port}/stream?url=${encodeURIComponent(rawUrl)}`;
      return rawUrl;
    }
    return `/local-proxy/stream?url=${encodeURIComponent(rawUrl)}`;
  }

  async loadAndPlay(track: UnifiedTrack, serverBaseUrl: string, startAtSec = 0, forceYtRefresh = false): Promise<void> {
    const loadId = ++this.activeLoadId;
    this.currentTrack = track;
    this.currentServerBaseUrl = serverBaseUrl;
    if (forceYtRefresh) {
      this.retriedLoadId = loadId;
    }
    this.cancelFade();
    this.ensureAudioGraph();
    this.destroyHls();
    this.audio.pause();
    this.audio.removeAttribute('src');
    this.audio.load();
    this.callbacks?.onStateChange(false, true);

    try {
      let playbackUrl: string | null = null;
      let preferHls = false;
      const base = serverBaseUrl.replace(/\/+$/, '');

      if (track.source === 'local') {
        playbackUrl = track.streamUrl;
      } else if (track.source === 'soundcloud') {
        playbackUrl = `${base}/api/soundcloud/tracks/${encodeURIComponent(track.externalId)}/stream`;
        preferHls = true;
      } else if (track.source === 'audius' || track.source === 'jamendo') {
        playbackUrl = `${base}/api/${track.source}/tracks/${encodeURIComponent(track.externalId)}/stream`;
      } else if (track.source === 'radio') {
        if (!track.streamUrl) throw new Error('Радіостанція не має URL потоку.');
        playbackUrl = await this.wrapProxyUrl(track.streamUrl);
      } else if (track.source === 'youtube') {
        if (isTauriRuntime()) {
          playbackUrl = await resolveYouTubeViaTauri(track.externalId, forceYtRefresh);
        } else {
          const qs = forceYtRefresh ? '&refresh=1' : '';
          const res = await fetch(`/local-proxy/yt?id=${encodeURIComponent(track.externalId)}${qs}`);
          if (res.ok) {
            const data = (await res.json()) as { proxiedUrl?: string; url?: string };
            playbackUrl = data.proxiedUrl || data.url || null;
          }
        }
        if (!playbackUrl) {
          throw new Error(
            'Для відтворення YouTube на ПК потрібен локальний yt-dlp (Oracle VPS блокується YouTube). Спробуй SoundCloud, Радіо або локальні файли.',
          );
        }
      }

      if (loadId !== this.activeLoadId) return;
      if (!playbackUrl) throw new Error('URL аудіопотоку порожній.');

      const applyStartOffset = () => {
        if (startAtSec > 0 && track.source !== 'radio') {
          try {
            this.audio.currentTime = startAtSec;
          } catch {
            // ignore if media not yet seekable
          }
        }
      };

      const fallbackNative = () => {
        if (loadId !== this.activeLoadId) return;
        this.destroyHls();
        this.audio.src = playbackUrl!;
        if (startAtSec > 0 && track.source !== 'radio') {
          this.audio.addEventListener('loadedmetadata', applyStartOffset, { once: true });
        }
        this.audio.load();
        void this.audio.play().catch((err) => {
          if (err instanceof DOMException && err.name === 'AbortError') return;
          if (loadId !== this.activeLoadId) return;
          this.callbacks?.onStateChange(false, false);
          this.callbacks?.onError('Не вдалося запустити SoundCloud потік.');
        });
      };

      // Load SoundCloud directly via hls.js/light without a wasted Range probe request
      if (preferHls) {
        const Hls = await loadHlsLight();
        if (loadId !== this.activeLoadId) return;
        if (Hls.isSupported()) {
          const hls = new Hls({
            enableWorker: false,
            lowLatencyMode: false,
            maxBufferLength: 24,
          });
          let networkRetries = 0;
          this.hls = hls;
          hls.loadSource(playbackUrl);
          hls.attachMedia(this.audio);
          hls.on(Hls.Events.MANIFEST_PARSED, async () => {
            if (loadId !== this.activeLoadId) return;
            applyStartOffset();
            try {
              await this.audio.play();
            } catch (err) {
              if (err instanceof DOMException && err.name === 'AbortError') return;
              this.callbacks?.onStateChange(false, false);
            }
          });
          hls.on(Hls.Events.ERROR, (_ev, data) => {
            if (loadId !== this.activeLoadId || !data.fatal) return;
            const detail = String(data.details || '');
            if (detail === 'manifestParsingError') {
              fallbackNative();
              return;
            }
            if (
              data.type === Hls.ErrorTypes.NETWORK_ERROR &&
              detail !== 'manifestLoadError' &&
              detail !== 'manifestLoadTimeOut' &&
              networkRetries < 1
            ) {
              networkRetries++;
              hls.startLoad();
              return;
            }
            this.destroyHls();
            this.callbacks?.onStateChange(false, false);
            this.callbacks?.onError('Не вдалося запустити SoundCloud HLS потік.');
          });
          return;
        }
      }

      this.audio.src = playbackUrl;
      if (startAtSec > 0 && track.source !== 'radio') {
        this.audio.addEventListener(
          'loadedmetadata',
          () => {
            if (loadId === this.activeLoadId) applyStartOffset();
          },
          { once: true },
        );
      }
      this.audio.load();
      await this.audio.play();
    } catch (err) {
      if (loadId !== this.activeLoadId) return;
      if (err instanceof DOMException && err.name === 'AbortError') return;
      this.callbacks?.onStateChange(false, false);
      const message = err instanceof Error ? err.message : 'Помилка відтворення';
      this.callbacks?.onError(message);
    }
  }
}

export const audioEngine = new AudioEngine();
