import React, { useEffect, useMemo, useState } from 'react';
import { makeFallbackCover } from '../theme/appearance';
import type { TrackSource } from '../types/music';

interface CoverImageProps {
  src: string | null | undefined;
  title: string;
  source?: TrackSource;
  alt?: string;
  eager?: boolean;
  quality?: 'auto' | 'high';
}

const SC_SIZE_RE = /-(?:large|t200x200|t300x300|t500x500|small|badge|tiny|crop|original)(\.[a-z0-9]+)(\?.*)?$/i;
const YT_VI_RE = /(?:i\d?\.ytimg\.com|img\.youtube\.com)\/vi\/([^/?#]+)\//i;
const YT_43_RE = /\/(?:sddefault|hqdefault|default)\.jpg(?:\?|$)/i;
const GOOGLE_IMG_RE = /(lh3\.googleusercontent\.com|yt3\.ggpht\.com)/i;
const AUDIUS_SIZE_RE = /\/(?:150x150|480x480|1000x1000)\.jpg(\?.*)?$/i;

function buildCandidates(rawSrc: string, quality: 'auto' | 'high'): string[] {
  const candidates: string[] = [];
  const push = (url: string) => {
    if (url && !candidates.includes(url)) candidates.push(url);
  };

  if (/sndcdn\.com/i.test(rawSrc) && SC_SIZE_RE.test(rawSrc)) {
    // 500x500 is crisp HD (~35KB) and avoids multi-MB -original PNG decode freezes
    push(rawSrc.replace(SC_SIZE_RE, '-t500x500$1$2'));
  }

  const ytMatch = rawSrc.match(YT_VI_RE);
  if (ytMatch?.[1]) {
    const id = ytMatch[1];
    if (quality === 'high') {
      push(`https://i.ytimg.com/vi/${id}/maxresdefault.jpg`);
      push(`https://i.ytimg.com/vi/${id}/sddefault.jpg`);
      push(`https://i.ytimg.com/vi/${id}/hqdefault.jpg`);
    } else {
      push(`https://i.ytimg.com/vi/${id}/hqdefault.jpg`);
    }
  }

  if (GOOGLE_IMG_RE.test(rawSrc)) {
    if (quality === 'high') {
      if (/=w\d+-h\d+[^/?#]*/i.test(rawSrc)) {
        push(rawSrc.replace(/=w\d+-h\d+[^/?#]*/i, '=w1000-h1000-l90-rj'));
        push(rawSrc.replace(/=w\d+-h\d+[^/?#]*/i, '=w600-h600-l90-rj'));
      } else if (/=s\d+[^/?#]*/i.test(rawSrc)) {
        push(rawSrc.replace(/=s\d+[^/?#]*/i, '=s1000'));
        push(rawSrc.replace(/=s\d+[^/?#]*/i, '=s600'));
      }
    } else {
      if (/=w\d+-h\d+[^/?#]*/i.test(rawSrc)) {
        push(rawSrc.replace(/=w\d+-h\d+[^/?#]*/i, '=w300-h300-l90-rj'));
      } else if (/=s\d+[^/?#]*/i.test(rawSrc)) {
        push(rawSrc.replace(/=s\d+[^/?#]*/i, '=s300'));
      }
    }
  }

  if (AUDIUS_SIZE_RE.test(rawSrc)) {
    if (quality === 'high') {
      push(rawSrc.replace(AUDIUS_SIZE_RE, '/1000x1000.jpg$1'));
      push(rawSrc.replace(AUDIUS_SIZE_RE, '/480x480.jpg$1'));
    } else {
      push(rawSrc.replace(AUDIUS_SIZE_RE, '/480x480.jpg$1'));
    }
  }

  push(rawSrc);
  return candidates;
}

const CoverImageInner: React.FC<CoverImageProps> = ({
  src,
  title,
  source = 'local',
  alt,
  eager = false,
  quality = 'auto',
}) => {
  const candidates = useMemo(() => (src ? buildCandidates(src, quality) : []), [src, quality]);
  const [candidateIdx, setCandidateIdx] = useState(0);
  const [cropYtLetterbox, setCropYtLetterbox] = useState(false);

  useEffect(() => {
    setCandidateIdx(0);
    setCropYtLetterbox(false);
  }, [src, quality]);

  const effectiveSrc =
    candidates.length > 0 && candidateIdx < candidates.length
      ? candidates[candidateIdx]
      : makeFallbackCover(title, source);

  useEffect(() => {
    setCropYtLetterbox(false);
  }, [effectiveSrc]);

  const advanceCandidate = () => {
    setCandidateIdx((prev) => (prev < candidates.length ? prev + 1 : prev));
  };

  return (
    <img
      src={effectiveSrc}
      alt={alt || title}
      className={cropYtLetterbox ? 'cover-yt-crop' : undefined}
      loading={eager ? 'eager' : 'lazy'}
      decoding="async"
      draggable={false}
      onError={() => {
        if (candidateIdx < candidates.length) advanceCandidate();
      }}
      onLoad={(e) => {
        const img = e.currentTarget;
        if (
          candidateIdx < candidates.length - 1 &&
          img.naturalWidth <= 120 &&
          img.naturalHeight <= 90
        ) {
          advanceCandidate();
          return;
        }
        if (
          YT_43_RE.test(effectiveSrc) &&
          img.naturalWidth > 0 &&
          img.naturalHeight > 0 &&
          Math.abs(img.naturalWidth / img.naturalHeight - 4 / 3) < 0.08
        ) {
          setCropYtLetterbox(true);
        }
      }}
    />
  );
};

export const CoverImage = React.memo(CoverImageInner);
