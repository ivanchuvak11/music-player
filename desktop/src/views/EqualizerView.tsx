import React, { useEffect, useRef, useState } from 'react';
import { audioEngine } from '../audio/audioEngine';
import { EQ_PRESETS, usePlayer } from '../state/PlayerContext';
import { formatTime } from '../utils/format';

const BAND_LABELS = ['60 Гц', '230 Гц', '910 Гц', '3.6 кГц', '14 кГц'];

export const EqualizerView: React.FC = () => {
  const {
    eqEnabled,
    setEqEnabled,
    eqBands,
    eqPreset,
    setEqBand,
    applyEqPreset,
    applyCustomEqPreset,
    autoPreamp,
    setAutoPreamp,
    bassBoost,
    setBassBoost,
    loudness,
    setLoudness,
    sleepMinutes,
    sleepSecondsLeft,
    setSleepTimer,
    isPlaying,
    accentHex,
  } = usePlayer();

  const stageRef = useRef<HTMLDivElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const draggingRef = useRef<number>(-1);
  const accentHexRef = useRef(accentHex);
  accentHexRef.current = accentHex;
  const eqBandsRef = useRef(eqBands);
  eqBandsRef.current = eqBands;
  const eqEnabledRef = useRef(eqEnabled);
  eqEnabledRef.current = eqEnabled;
  const [stageWidth, setStageWidth] = useState(760);

  useEffect(() => {
    const el = stageRef.current;
    if (!el) return;
    const onWheel = (e: WheelEvent) => {
      if (!eqEnabledRef.current) return;
      e.preventDefault();
      const r = el.getBoundingClientRect();
      if (r.width <= 0) return;
      const rx = (e.clientX - r.left) / r.width;
      const idx = Math.max(0, Math.min(4, Math.floor(rx * 5)));
      const delta = e.deltaY < 0 ? 1 : -1;
      setEqBand(idx, (eqBandsRef.current[idx] ?? 0) + delta);
    };
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => el.removeEventListener('wheel', onWheel);
  }, [setEqBand]);

  useEffect(() => {
    const el = stageRef.current;
    if (!el) return;
    const update = () => {
      const w = Math.max(320, Math.round(el.getBoundingClientRect().width));
      setStageWidth((prev) => (prev === w ? prev : w));
    };
    update();
    const ro = new ResizeObserver(update);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  // Live FFT spectrum drawn from Web Audio AnalyserNode (pauses RAF when paused or hidden)
  useEffect(() => {
    let raf = 0;
    let cancelled = false;
    const freqData = new Uint8Array(new ArrayBuffer(128));
    let phase = 0;

    const drawFrame = () => {
      const c = canvasRef.current;
      if (!c) return;
      const dpr = window.devicePixelRatio || 1;
      const w = c.clientWidth;
      const h = c.clientHeight;
      if (w <= 0 || h <= 0) return;
      if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) {
        c.width = Math.round(w * dpr);
        c.height = Math.round(h * dpr);
      }
      const ctx = c.getContext('2d');
      if (!ctx) return;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, w, h);
      const accent = accentHexRef.current || '#E5955D';
      const hasSignal = audioEngine.getFrequencyData(freqData) && isPlaying;
      const bars = 46;
      const step = w / bars;
      phase += 0.04;

      ctx.fillStyle = accent;
      ctx.globalAlpha = 0.2;
      for (let i = 0; i < bars; i++) {
        let level = 0.08;
        if (hasSignal) {
          const raw = freqData[Math.min(freqData.length - 1, Math.floor((i / bars) * 90))] / 255;
          level = Math.max(0.08, raw);
        } else if (isPlaying) {
          level = 0.16 + 0.16 * Math.abs(Math.sin(phase + i * 0.4));
        }
        const bh = level * h * 0.85;
        ctx.fillRect(i * step + 3, h - bh, Math.max(3, step - 6), bh);
      }
      ctx.globalAlpha = 1;
    };

    const loop = () => {
      if (cancelled || document.hidden || !isPlaying) {
        raf = 0;
        return;
      }
      drawFrame();
      raf = requestAnimationFrame(loop);
    };

    const onVisibility = () => {
      if (document.hidden) {
        if (raf) {
          cancelAnimationFrame(raf);
          raf = 0;
        }
      } else if (isPlaying && !raf) {
        raf = requestAnimationFrame(loop);
      } else {
        drawFrame();
      }
    };

    drawFrame();
    if (isPlaying && !document.hidden) {
      raf = requestAnimationFrame(loop);
    }
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      cancelled = true;
      if (raf) cancelAnimationFrame(raf);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [isPlaying]);

  const applyPointer = (clientX: number, clientY: number) => {
    if (!eqEnabled || !stageRef.current) return;
    const r = stageRef.current.getBoundingClientRect();
    const rx = (clientX - r.left) / r.width;
    const ry = (clientY - r.top) / r.height;
    const idx = draggingRef.current >= 0 ? draggingRef.current : Math.max(0, Math.min(4, Math.floor(rx * 5)));
    const db = Math.max(-10, Math.min(10, Math.round((0.5 - ry) * 24)));
    setEqBand(idx, db);
  };

  const w = stageWidth;
  const h = 224;
  const xs = [0.1, 0.3, 0.5, 0.7, 0.9].map((f) => Math.round(w * f));
  const ys = eqBands.map((db) => 112 - db * 7.2);
  let d = `M 0 ${ys[0]} L ${xs[0]} ${ys[0]}`;
  for (let i = 0; i < xs.length - 1; i++) {
    const cx = (xs[i] + xs[i + 1]) / 2;
    d += ` C ${cx} ${ys[i]}, ${cx} ${ys[i + 1]}, ${xs[i + 1]} ${ys[i + 1]}`;
  }
  d += ` L ${w} ${ys[ys.length - 1]}`;
  const area = `${d} L ${w} ${h} L 0 ${h} Z`;

  return (
    <div className="page-inner">
      <section className="hero-row">
        <div>
          <h1 className="page-title">Еквалайзер і звук</h1>
          <p className="page-sub">5-смуговий Web Audio DSP + FFT-спектр • тягни точки, подвійний клік скидає в 0 дБ</p>
        </div>
        <button className={`toggle-pill ${eqEnabled ? 'on' : ''}`} onClick={() => setEqEnabled(!eqEnabled)}>
          <span className="toggle-dot" />
          <span>{eqEnabled ? 'Увімкнено' : 'Вимкнено'}</span>
        </button>
      </section>

      <section className="surface-card" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <div className="chip-row">
          {Object.keys(EQ_PRESETS).map((name) => (
            <button key={name} className={`chip ${eqPreset === name ? 'active' : ''}`} onClick={() => applyEqPreset(name)}>
              {name}
            </button>
          ))}
          <button className={`chip ${eqPreset === 'Custom' ? 'active' : ''}`} onClick={applyCustomEqPreset}>
            Мій пресет
          </button>
          <button className="chip" onClick={() => applyEqPreset('Flat')}>
            Скинути
          </button>
        </div>

        <div
          ref={stageRef}
          className="eq-stage"
          style={{ opacity: eqEnabled ? 1 : 0.45 }}
          onPointerDown={(e) => {
            const target = (e.target as HTMLElement).closest('[data-eq-idx]') as HTMLElement | null;
            const r = e.currentTarget.getBoundingClientRect();
            const fallbackIdx = Math.max(0, Math.min(4, Math.floor(((e.clientX - r.left) / r.width) * 5)));
            const idx = target ? Number(target.dataset.eqIdx) : fallbackIdx;
            if (e.detail >= 2) {
              if (eqEnabled) setEqBand(idx, 0);
              draggingRef.current = -1;
              return;
            }
            draggingRef.current = target ? Number(target.dataset.eqIdx) : -1;
            e.currentTarget.setPointerCapture(e.pointerId);
            applyPointer(e.clientX, e.clientY);
          }}
          onPointerMove={(e) => {
            if (e.buttons === 1 && draggingRef.current >= -1) applyPointer(e.clientX, e.clientY);
          }}
          onPointerUp={(e) => {
            draggingRef.current = -1;
            if (e.currentTarget.hasPointerCapture(e.pointerId)) {
              e.currentTarget.releasePointerCapture(e.pointerId);
            }
          }}
          onPointerCancel={(e) => {
            draggingRef.current = -1;
            if (e.currentTarget.hasPointerCapture(e.pointerId)) {
              e.currentTarget.releasePointerCapture(e.pointerId);
            }
          }}
        >
          <canvas ref={canvasRef} />
          <svg viewBox={`0 0 ${w} ${h}`} preserveAspectRatio="none">
            {[40, 76, 112, 148, 184].map((y) => (
              <line key={y} x1="0" y1={y} x2={w} y2={y} stroke="var(--divider)" strokeDasharray={y === 112 ? '5 5' : undefined} />
            ))}
            <text x="8" y="37" fill="var(--muted)" fontSize="10" fontFamily="var(--font-mono)">+10</text>
            <text x="8" y="109" fill="var(--muted)" fontSize="10" fontFamily="var(--font-mono)">0 дБ</text>
            <text x="8" y="181" fill="var(--muted)" fontSize="10" fontFamily="var(--font-mono)">-10</text>
            <path d={area} fill="var(--accent)" opacity="0.16" />
            <path d={d} fill="none" stroke="var(--accent)" strokeWidth="3.2" strokeLinecap="round" />
            {xs.map((x, i) => (
              <g
                key={i}
                data-eq-idx={i}
                onDoubleClick={(e) => {
                  e.stopPropagation();
                  setEqBand(i, 0);
                }}
              >
                <line x1={x} y1="18" x2={x} y2="196" stroke="var(--divider)" />
                <circle className="eq-node" data-eq-idx={i} cx={x} cy={ys[i]} r="9" fill="var(--accent)" stroke="var(--bg)" strokeWidth="2.5" />
                <text x={x} y={Math.max(20, ys[i] - 16)} textAnchor="middle" fill="var(--text)" fontSize="12" fontFamily="var(--font-mono)" fontWeight="700">
                  {eqBands[i] > 0 ? '+' : ''}
                  {eqBands[i]} дБ
                </text>
                <text x={x} y="212" textAnchor="middle" fill="var(--text2)" fontSize="11.5" fontFamily="var(--font-mono)">
                  {BAND_LABELS[i]}
                </text>
              </g>
            ))}
          </svg>
        </div>

        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
          <button className={`toggle-pill ${autoPreamp ? 'on' : ''}`} onClick={() => setAutoPreamp(!autoPreamp)}>
            <span className="toggle-dot" />
            <span>Auto preamp</span>
          </button>
          <button className={`toggle-pill ${bassBoost ? 'on' : ''}`} onClick={() => setBassBoost(!bassBoost)}>
            <span className="toggle-dot" />
            <span>BassBoost</span>
          </button>
          <button className={`toggle-pill ${loudness ? 'on' : ''}`} onClick={() => setLoudness(!loudness)}>
            <span className="toggle-dot" />
            <span>Loudness Enhancer</span>
          </button>
        </div>
      </section>

      <section className="surface-card" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
        <div>
          <h3 style={{ fontSize: 15.5, fontWeight: 700 }}>Таймер сну (із плавним затуханням 5с)</h3>
          <div className="tabular" style={{ fontSize: 12.5, color: 'var(--text2)', marginTop: 2 }}>
            {sleepSecondsLeft > 0 ? `Пауза через ${formatTime(sleepSecondsLeft)}` : 'Вимкнено'}
          </div>
        </div>
        <div className="chip-row">
          {[0, 15, 30, 60].map((m) => (
            <button key={m} className={`chip ${sleepMinutes === m ? 'active' : ''}`} onClick={() => setSleepTimer(m)}>
              {m ? `${m} хв` : 'Вимк'}
            </button>
          ))}
        </div>
      </section>
    </div>
  );
};
