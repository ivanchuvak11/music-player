import React, { useEffect, useRef, useState } from 'react';
import { formatTime } from '../utils/format';

interface SeekBarProps {
  currentTime: number;
  duration: number;
  disabled?: boolean;
  accentColor?: string;
  height?: number;
  onSeek: (sec: number) => void;
}

export const SeekBar: React.FC<SeekBarProps> = ({
  currentTime,
  duration,
  disabled = false,
  accentColor,
  height = 4,
  onSeek,
}) => {
  const trackRef = useRef<HTMLDivElement>(null);
  const [dragging, setDragging] = useState(false);
  const [dragRatio, setDragRatio] = useState(0);
  const [hoverRatio, setHoverRatio] = useState<number | null>(null);
  const [pendingSec, setPendingSec] = useState<number | null>(null);

  const isDisabled = disabled || !Number.isFinite(duration) || duration <= 0;

  useEffect(() => {
    if (pendingSec === null) return;
    if (Math.abs(currentTime - pendingSec) <= 1.2) {
      setPendingSec(null);
      return;
    }
    const timer = window.setTimeout(() => setPendingSec(null), 500);
    return () => window.clearTimeout(timer);
  }, [currentTime, pendingSec]);

  const computeRatio = (clientX: number): number => {
    const el = trackRef.current;
    if (!el) return 0;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 0) return 0;
    return Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (isDisabled || e.button !== 0) return;
    e.stopPropagation();
    const r = computeRatio(e.clientX);
    setDragging(true);
    setDragRatio(r);
    setHoverRatio(r);
    e.currentTarget.setPointerCapture(e.pointerId);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (isDisabled) return;
    const r = computeRatio(e.clientX);
    setHoverRatio(r);
    if (dragging) {
      setDragRatio(r);
    }
  };

  const finishDrag = (e: React.PointerEvent<HTMLDivElement>, commit: boolean) => {
    if (!dragging) return;
    const r = computeRatio(e.clientX);
    setDragging(false);
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    if (commit && !isDisabled) {
      const targetSec = r * duration;
      setPendingSec(targetSec);
      onSeek(targetSec);
    }
  };

  const effectiveTime = pendingSec !== null ? pendingSec : currentTime;
  const displayRatio = isDisabled
    ? 0
    : dragging
      ? dragRatio
      : Math.max(0, Math.min(1, effectiveTime / duration));
  const pct = displayRatio * 100;
  const tooltipRatio = dragging ? dragRatio : hoverRatio;

  return (
    <div
      ref={trackRef}
      className={`seek-wrap ${isDisabled ? 'disabled' : ''} ${dragging ? 'dragging' : ''}`}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={(e) => finishDrag(e, true)}
      onPointerCancel={(e) => finishDrag(e, false)}
      onPointerLeave={() => {
        if (!dragging) setHoverRatio(null);
      }}
      role="slider"
      aria-label="Перемотка треку"
      aria-disabled={isDisabled}
      aria-valuemin={0}
      aria-valuemax={isDisabled ? 0 : Math.round(duration)}
      aria-valuenow={isDisabled ? 0 : Math.round(displayRatio * duration)}
      tabIndex={isDisabled ? -1 : 0}
      onKeyDown={(e) => {
        if (isDisabled) return;
        if (e.key === 'ArrowRight') {
          e.preventDefault();
          e.stopPropagation();
          onSeek(Math.min(duration, currentTime + 5));
        } else if (e.key === 'ArrowLeft') {
          e.preventDefault();
          e.stopPropagation();
          onSeek(Math.max(0, currentTime - 5));
        }
      }}
    >
      <div className="seek-bar" style={{ height }}>
        <div
          className="seek-fill"
          style={{
            width: `${pct}%`,
            background: accentColor || undefined,
          }}
        />
        {!isDisabled && (
          <div
            className="seek-thumb"
            style={{
              left: `${pct}%`,
              background: accentColor || undefined,
            }}
          />
        )}
      </div>
      {!isDisabled && tooltipRatio !== null && (
        <div className="seek-tooltip tabular" style={{ left: `${tooltipRatio * 100}%` }}>
          {formatTime(tooltipRatio * duration)}
        </div>
      )}
    </div>
  );
};
