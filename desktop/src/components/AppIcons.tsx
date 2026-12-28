import React from 'react';

export type AppIconId =
  | 'ua_trident'
  | 'ua_rock'
  | 'ua_rap'
  | 'phonk'
  | 'workout'
  | 'lofi'
  | 'synthwave'
  | 'rock_metal'
  | 'gaming'
  | 'acoustic_relax'
  | 'pop_spark'
  | 'edm_wave'
  | 'jazz_sax'
  | 'hiphop_crown';

interface IconGeometry {
  fills: string[];
  strokes: string[];
  strokeWidth?: number;
}

/**
 * Refined dual-tone vector icon pack for genres & curated playlists
 * (24x24 viewBox, 1.75 rounded stroke + 0.16 translucent fill, 3-5 crisp strokes per icon).
 * Exact SVG path strings are mirrored 1:1 with Android:
 * android/app/src/main/java/com/musicplayer/android/ui/icons/AppIconPack.kt
 */
export const APP_ICON_GEOMETRY: Record<AppIconId, IconGeometry> = {
  ua_trident: {
    fills: ['M 12.0 3.2 L 13.5 6.4 L 12.0 20.4 L 10.5 6.4 Z'],
    strokes: [
      'M 6.0 5.6 V 13.2 C 6.0 16.0 8.6 17.6 12.0 17.6 C 15.4 17.6 18.0 16.0 18.0 13.2 V 5.6',
      'M 6.0 13.2 H 10.0 C 10.0 10.4 8.8 9.2 8.8 7.4',
      'M 18.0 13.2 H 14.0 C 14.0 10.4 15.2 9.2 15.2 7.4',
      'M 12.0 3.2 V 20.4',
    ],
  },
  ua_rock: {
    fills: [
      'M 5.6 13.2 C 3.6 15.2 3.8 18.2 5.6 19.6 C 7.4 21.0 10.2 20.6 11.8 18.6 C 12.8 17.4 13.0 15.8 12.4 14.4 L 14.6 12.2 C 15.2 11.6 15.2 10.6 14.4 9.8 L 14.2 9.6 C 13.4 8.8 12.4 8.8 11.8 9.4 L 9.6 11.6 C 8.2 11.0 6.8 12.0 5.6 13.2 Z',
    ],
    strokes: [
      'M 5.6 13.2 C 3.6 15.2 3.8 18.2 5.6 19.6 C 7.4 21.0 10.2 20.6 11.8 18.6 C 12.8 17.4 13.0 15.8 12.4 14.4 L 14.6 12.2 C 15.2 11.6 15.2 10.6 14.4 9.8 L 14.2 9.6 C 13.4 8.8 12.4 8.8 11.8 9.4 L 9.6 11.6 C 8.2 11.0 6.8 12.0 5.6 13.2 Z',
      'M 13.6 10.4 L 18.6 5.4',
      'M 17.2 4.0 L 20.0 6.8 L 21.0 5.8 L 18.2 3.0 Z',
      'M 8.2 15.8 L 9.6 14.4',
    ],
  },
  ua_rap: {
    fills: ['M 9.0 6.4 A 3.0 3.0 0 0 1 15.0 6.4 V 11.4 A 3.0 3.0 0 0 1 9.0 11.4 Z'],
    strokes: [
      'M 9.0 6.4 A 3.0 3.0 0 0 1 15.0 6.4 V 11.4 A 3.0 3.0 0 0 1 9.0 11.4 Z',
      'M 6.0 11.2 A 6.0 6.0 0 0 0 18.0 11.2',
      'M 12.0 17.2 V 20.6',
      'M 8.6 20.6 H 15.4',
    ],
  },
  phonk: {
    fills: ['M 4.4 15.6 A 8.0 8.0 0 1 1 19.6 15.6 L 16.4 15.6 A 4.8 4.8 0 1 0 7.6 15.6 Z'],
    strokes: [
      'M 4.0 15.6 A 8.4 8.4 0 1 1 20.0 15.6',
      'M 12.0 15.0 L 16.6 9.4',
      'M 10.4 15.0 A 1.6 1.6 0 1 0 13.6 15.0 A 1.6 1.6 0 1 0 10.4 15.0',
      'M 5.4 19.4 L 8.4 19.4 L 10.2 17.6 L 12.4 20.8 L 14.4 18.2 L 16.0 19.4 H 18.6',
    ],
  },
  workout: {
    fills: [
      'M 4.8 8.0 H 7.4 V 16.0 H 4.8 Z',
      'M 16.6 8.0 H 19.2 V 16.0 H 16.6 Z',
    ],
    strokes: [
      'M 3.2 10.0 V 14.0',
      'M 6.1 7.6 V 16.4',
      'M 6.1 12.0 H 17.9',
      'M 17.9 7.6 V 16.4',
      'M 20.8 10.0 V 14.0',
    ],
  },
  lofi: {
    fills: ['M 5.2 10.6 H 15.6 V 15.4 A 4.4 4.4 0 0 1 11.2 19.8 H 9.6 A 4.4 4.4 0 0 1 5.2 15.4 Z'],
    strokes: [
      'M 5.2 10.6 H 15.6 V 15.4 A 4.4 4.4 0 0 1 11.2 19.8 H 9.6 A 4.4 4.4 0 0 1 5.2 15.4 Z',
      'M 15.6 11.8 H 17.6 A 2.2 2.2 0 0 1 17.6 16.2 H 15.6',
      'M 8.4 7.8 C 7.6 6.4 9.2 5.4 8.4 4.0',
      'M 12.4 7.8 C 11.6 6.4 13.2 5.4 12.4 4.0',
    ],
  },
  synthwave: {
    fills: ['M 5.0 13.6 A 7.0 7.0 0 1 1 19.0 13.6 Z'],
    strokes: [
      'M 5.0 13.6 A 7.0 7.0 0 1 1 19.0 13.6',
      'M 2.8 13.6 H 21.2',
      'M 4.4 17.0 H 19.6',
      'M 3.2 20.2 H 20.8',
      'M 12.0 13.6 V 20.2',
    ],
  },
  rock_metal: {
    fills: ['M 12.0 3.0 L 19.4 6.2 C 19.6 12.2 17.2 17.4 12.0 20.8 C 6.8 17.4 4.4 12.2 4.6 6.2 Z'],
    strokes: [
      'M 12.0 3.0 L 19.4 6.2 C 19.6 12.2 17.2 17.4 12.0 20.8 C 6.8 17.4 4.4 12.2 4.6 6.2 Z',
      'M 13.0 6.8 L 8.8 12.4 H 12.2 L 11.0 17.0 L 15.2 11.4 H 11.8 Z',
    ],
  },
  gaming: {
    fills: [
      'M 7.2 7.8 H 16.8 C 19.4 7.8 21.0 10.0 21.2 13.2 L 21.4 15.8 C 21.6 17.8 19.6 19.0 17.8 17.8 L 15.6 16.0 H 8.4 L 6.2 17.8 C 4.4 19.0 2.4 17.8 2.6 15.8 L 2.8 13.2 C 3.0 10.0 4.6 7.8 7.2 7.8 Z',
    ],
    strokes: [
      'M 7.2 7.8 H 16.8 C 19.4 7.8 21.0 10.0 21.2 13.2 L 21.4 15.8 C 21.6 17.8 19.6 19.0 17.8 17.8 L 15.6 16.0 H 8.4 L 6.2 17.8 C 4.4 19.0 2.4 17.8 2.6 15.8 L 2.8 13.2 C 3.0 10.0 4.6 7.8 7.2 7.8 Z',
      'M 6.8 11.8 H 9.8',
      'M 8.3 10.3 V 13.3',
      'M 15.2 11.0 H 15.22',
      'M 17.4 13.0 H 17.42',
    ],
  },
  acoustic_relax: {
    fills: ['M 15.0 4.2 A 8.0 8.0 0 1 0 20.0 15.2 A 6.2 6.2 0 1 1 15.0 4.2 Z'],
    strokes: [
      'M 15.0 4.2 A 8.0 8.0 0 1 0 20.0 15.2 A 6.2 6.2 0 1 1 15.0 4.2 Z',
      'M 17.6 5.6 V 9.2',
      'M 15.8 7.4 H 19.4',
      'M 4.4 20.2 C 7.0 18.6 9.6 21.6 12.2 20.0 C 14.8 18.4 17.2 21.4 19.6 19.8',
    ],
  },
  pop_spark: {
    fills: ['M 11.2 3.4 L 13.2 9.0 L 18.8 11.0 L 13.2 13.0 L 11.2 18.6 L 9.2 13.0 L 3.6 11.0 L 9.2 9.0 Z'],
    strokes: [
      'M 11.2 3.4 L 13.2 9.0 L 18.8 11.0 L 13.2 13.0 L 11.2 18.6 L 9.2 13.0 L 3.6 11.0 L 9.2 9.0 Z',
      'M 18.6 3.8 V 7.2',
      'M 16.9 5.5 H 20.3',
    ],
  },
  edm_wave: {
    fills: ['M 12.0 3.2 L 20.8 12.0 L 12.0 20.8 L 3.2 12.0 Z'],
    strokes: [
      'M 12.0 3.2 L 20.8 12.0 L 12.0 20.8 L 3.2 12.0 Z',
      'M 8.6 9.4 V 14.6',
      'M 12.0 6.8 V 17.2',
      'M 15.4 9.4 V 14.6',
    ],
  },
  jazz_sax: {
    fills: [
      'M 9.6 13.4 C 9.6 16.8 11.0 19.2 13.6 19.2 C 15.8 19.2 17.6 17.4 18.4 13.4 L 19.6 12.8 L 14.4 11.6 L 14.6 12.8 C 14.4 14.8 13.8 15.8 13.0 15.8 C 12.2 15.8 11.8 14.8 11.8 13.4 Z',
    ],
    strokes: [
      'M 6.0 4.4 L 9.2 5.4 C 9.5 6.8 9.6 9.8 9.6 13.4 C 9.6 17.4 11.2 20.0 13.8 20.0 C 16.2 20.0 17.8 17.8 18.6 13.4 L 19.8 12.8',
      'M 14.4 11.6 L 19.8 12.8',
      'M 14.4 11.6 C 14.4 14.6 13.8 15.8 13.0 15.8 C 12.2 15.8 11.8 14.6 11.8 12.4',
      'M 7.8 9.4 H 9.6',
      'M 7.8 12.6 H 9.6',
    ],
  },
  hiphop_crown: {
    fills: ['M 4.0 15.4 L 5.6 7.4 L 9.4 11.2 L 12.0 5.4 L 14.6 11.2 L 18.4 7.4 L 20.0 15.4 Z'],
    strokes: [
      'M 4.0 15.4 L 5.6 7.4 L 9.4 11.2 L 12.0 5.4 L 14.6 11.2 L 18.4 7.4 L 20.0 15.4 Z',
      'M 4.4 18.8 H 19.6',
    ],
  },
};

/**
 * Pulse Studio UI icon geometry (24x24 viewBox, 1.75 rounded stroke/join, solid optical transport).
 * Exact SVG path strings are mirrored 1:1 with Android:
 * android/app/src/main/java/com/musicplayer/android/ui/icons/StudioIcons.kt
 * Replaces `lucide-react` completely.
 */
export const UI_ICON_GEOMETRY = {
  brandMark: {
    fills: [
      'M 8.2 6.8 C 8.2 5.9 8.85 5.1 9.75 4.9 L 17.8 3.3 C 18.9 3.1 19.9 3.9 19.9 5.0 L 19.9 7.2 C 19.9 7.9 19.4 8.55 18.7 8.7 L 8.2 10.8 Z',
      'M 8.2 6.8 H 10.8 V 17.2 H 8.2 Z',
      'M 17.3 5.0 H 19.9 V 15.4 H 17.3 Z',
      'M 6.7 15.1 C 8.85 14.6 10.8 15.5 10.8 17.2 C 10.8 18.9 9.1 20.4 6.95 20.85 C 4.8 21.3 3.2 20.25 3.2 18.6 C 3.2 16.95 4.6 15.55 6.7 15.1 Z',
      'M 15.8 13.3 C 17.95 12.8 19.9 13.7 19.9 15.4 C 19.9 17.1 18.2 18.6 16.05 19.05 C 13.9 19.5 12.3 18.45 12.3 16.8 C 12.3 15.15 13.7 13.75 15.8 13.3 Z',
    ],
    strokes: [],
  },
  play: {
    fills: [
      'M 7.0 5.4 C 7.0 4.1 8.45 3.3 9.55 4.0 L 19.1 10.1 C 20.15 10.75 20.15 13.25 19.1 13.9 L 9.55 20.0 C 8.45 20.7 7.0 19.9 7.0 18.6 Z',
    ],
    strokes: [],
  },
  pause: {
    fills: [
      'M 6.0 4.5 H 9.2 A 1.3 1.3 0 0 1 10.5 5.8 V 18.2 A 1.3 1.3 0 0 1 9.2 19.5 H 6.0 A 1.3 1.3 0 0 1 4.7 18.2 V 5.8 A 1.3 1.3 0 0 1 6.0 4.5 Z',
      'M 14.8 4.5 H 18.0 A 1.3 1.3 0 0 1 19.3 5.8 V 18.2 A 1.3 1.3 0 0 1 18.0 19.5 H 14.8 A 1.3 1.3 0 0 1 13.5 18.2 V 5.8 A 1.3 1.3 0 0 1 14.8 4.5 Z',
    ],
    strokes: [],
  },
  skipPrev: {
    fills: [
      'M 5.6 5.0 H 6.8 A 1.2 1.2 0 0 1 8.0 6.2 V 17.8 A 1.2 1.2 0 0 1 6.8 19.0 H 5.6 A 1.2 1.2 0 0 1 4.4 17.8 V 6.2 A 1.2 1.2 0 0 1 5.6 5.0 Z',
      'M 19.2 6.3 C 19.2 5.2 18.0 4.55 17.1 5.15 L 9.8 10.35 C 9.0 10.9 9.0 13.1 9.8 13.65 L 17.1 18.85 C 18.0 19.45 19.2 18.8 19.2 17.7 Z',
    ],
    strokes: [],
  },
  skipNext: {
    fills: [
      'M 4.8 6.3 C 4.8 5.2 6.0 4.55 6.9 5.15 L 14.2 10.35 C 15.0 10.9 15.0 13.1 14.2 13.65 L 6.9 18.85 C 6.0 19.45 4.8 18.8 4.8 17.7 Z',
      'M 17.2 5.0 H 18.4 A 1.2 1.2 0 0 1 19.6 6.2 V 17.8 A 1.2 1.2 0 0 1 18.4 19.0 H 17.2 A 1.2 1.2 0 0 1 16.0 17.8 V 6.2 A 1.2 1.2 0 0 1 17.2 5.0 Z',
    ],
    strokes: [],
  },
  shuffle: {
    fills: [],
    strokes: [
      'M 3.5 7.5 H 6.6 C 7.9 7.5 9.0 8.1 9.8 9.2 L 14.2 14.8 C 15.0 15.9 16.1 16.5 17.4 16.5 H 20.5',
      'M 3.5 16.5 H 6.6 C 7.9 16.5 9.0 15.9 9.8 14.8 L 10.9 13.4',
      'M 13.1 10.6 L 14.2 9.2 C 15.0 8.1 16.1 7.5 17.4 7.5 H 20.5',
      'M 18.0 5.0 L 20.5 7.5 L 18.0 10.0',
      'M 18.0 14.0 L 20.5 16.5 L 18.0 19.0',
    ],
  },
  repeat: {
    fills: [],
    strokes: [
      'M 17.2 3.8 L 20.0 6.6 L 17.2 9.4',
      'M 4.0 11.2 V 9.4 A 2.8 2.8 0 0 1 6.8 6.6 H 20.0',
      'M 6.8 20.2 L 4.0 17.4 L 6.8 14.6',
      'M 20.0 12.8 V 14.6 A 2.8 2.8 0 0 1 17.2 17.4 H 4.0',
    ],
  },
  repeatOne: {
    fills: [],
    strokes: [
      'M 17.2 3.8 L 20.0 6.6 L 17.2 9.4',
      'M 4.0 11.2 V 9.4 A 2.8 2.8 0 0 1 6.8 6.6 H 20.0',
      'M 6.8 20.2 L 4.0 17.4 L 6.8 14.6',
      'M 20.0 12.8 V 14.6 A 2.8 2.8 0 0 1 17.2 17.4 H 4.0',
      'M 11.1 10.6 L 12.4 9.6 V 14.4',
    ],
  },
  heart: {
    fills: [],
    strokes: [
      'M 12.0 20.2 L 4.8 13.4 A 4.8 4.8 0 0 1 11.6 6.6 L 12.0 7.0 L 12.4 6.6 A 4.8 4.8 0 0 1 19.2 13.4 Z',
    ],
  },
  heartFilled: {
    fills: [
      'M 12.0 20.8 C 11.6 20.8 11.2 20.6 10.9 20.3 L 4.2 14.0 A 5.5 5.5 0 0 1 11.9 6.2 L 12.0 6.3 L 12.1 6.2 A 5.5 5.5 0 0 1 19.8 14.0 L 13.1 20.3 C 12.8 20.6 12.4 20.8 12.0 20.8 Z',
    ],
    strokes: [],
  },
  queue: {
    fills: [],
    strokes: [
      'M 4.0 6.5 H 19.5',
      'M 4.0 11.8 H 14.5',
      'M 4.0 17.1 H 11.2',
      'M 19.5 11.8 V 17.2',
      'M 17.4 15.2 A 2.1 2.0 0 1 0 17.4 19.2 A 2.1 2.0 0 1 0 17.4 15.2',
    ],
  },
  playlistAdd: {
    fills: [],
    strokes: [
      'M 4.0 6.5 H 16.5',
      'M 4.0 11.5 H 13.5',
      'M 4.0 16.5 H 11.0',
      'M 17.5 12.2 V 19.2',
      'M 14.0 15.7 H 21.0',
    ],
  },
  listEnd: {
    fills: [],
    strokes: [
      'M 4.0 6.5 H 16.0',
      'M 4.0 11.8 H 11.6',
      'M 4.0 17.1 H 11.6',
      'M 19.5 6.5 V 15.2 A 2.2 2.2 0 0 1 17.3 17.4 H 14.6',
      'M 16.6 15.2 L 14.2 17.4 L 16.6 19.6',
    ],
  },
  lyrics: {
    fills: [],
    strokes: [
      'M 5.4 4.6 H 18.6 A 2.0 2.0 0 0 1 20.6 6.6 V 14.6 A 2.0 2.0 0 0 1 18.6 16.6 H 10.6 L 6.0 20.0 V 16.6 H 5.4 A 2.0 2.0 0 0 1 3.4 14.6 V 6.6 A 2.0 2.0 0 0 1 5.4 4.6 Z',
      'M 7.8 9.2 H 16.2',
      'M 7.8 12.6 H 13.4',
    ],
  },
  volumeUp: {
    fills: [],
    strokes: [
      'M 4.2 9.4 H 7.4 L 11.8 5.6 V 18.4 L 7.4 14.6 H 4.2 A 1.0 1.0 0 0 1 3.2 13.6 V 10.4 A 1.0 1.0 0 0 1 4.2 9.4 Z',
      'M 15.2 9.2 A 4.0 4.0 0 0 1 15.2 14.8',
      'M 18.0 6.6 A 7.8 7.8 0 0 1 18.0 17.4',
    ],
  },
  volumeMute: {
    fills: [],
    strokes: [
      'M 4.2 9.4 H 7.4 L 11.8 5.6 V 18.4 L 7.4 14.6 H 4.2 A 1.0 1.0 0 0 1 3.2 13.6 V 10.4 A 1.0 1.0 0 0 1 4.2 9.4 Z',
      'M 15.8 9.6 L 20.6 14.4',
      'M 20.6 9.6 L 15.8 14.4',
    ],
  },
  disc: {
    fills: [],
    strokes: [
      'M 12.0 3.2 A 8.8 8.8 0 1 0 12.0 20.8 A 8.8 8.8 0 1 0 12.0 3.2',
      'M 12.0 9.4 A 2.6 2.6 0 1 0 12.0 14.6 A 2.6 2.6 0 1 0 12.0 9.4',
      'M 6.8 8.2 A 6.2 6.2 0 0 1 11.2 5.9',
    ],
  },
  musicNote: {
    fills: [],
    strokes: [
      'M 9.6 17.8 V 6.2 L 19.0 4.0 V 15.6',
      'M 7.2 15.4 A 2.4 2.2 0 1 0 7.2 19.8 A 2.4 2.2 0 1 0 7.2 15.4',
      'M 16.6 13.2 A 2.4 2.2 0 1 0 16.6 17.6 A 2.4 2.2 0 1 0 16.6 13.2',
    ],
  },
  radio: {
    fills: [],
    strokes: [
      'M 6.0 8.2 H 18.0 A 2.2 2.2 0 0 1 20.2 10.4 V 17.6 A 2.2 2.2 0 0 1 18.0 19.8 H 6.0 A 2.2 2.2 0 0 1 3.8 17.6 V 10.4 A 2.2 2.2 0 0 1 6.0 8.2 Z',
      'M 7.0 8.2 L 15.8 4.2',
      'M 9.0 12.0 A 2.0 2.0 0 1 0 9.0 16.0 A 2.0 2.0 0 1 0 9.0 12.0',
      'M 14.2 12.4 H 17.2',
      'M 14.2 15.6 H 17.2',
    ],
  },
  library: {
    fills: [],
    strokes: [
      'M 4.4 4.8 V 19.2',
      'M 8.8 4.8 V 19.2',
      'M 13.2 5.4 L 18.8 18.6',
      'M 3.6 19.2 H 20.4',
    ],
  },
  search: {
    fills: [],
    strokes: [
      'M 11.0 4.0 A 7.0 7.0 0 1 0 11.0 18.0 A 7.0 7.0 0 1 0 11.0 4.0',
      'M 16.0 16.0 L 20.4 20.4',
    ],
  },
  sparkles: {
    fills: [],
    strokes: [
      'M 11.0 3.6 L 12.8 9.2 L 18.4 11.0 L 12.8 12.8 L 11.0 18.4 L 9.2 12.8 L 3.6 11.0 L 9.2 9.2 Z',
      'M 18.6 3.8 V 7.0',
      'M 17.0 5.4 H 20.2',
    ],
  },
  sliders: {
    fills: [],
    strokes: [
      'M 4.0 7.0 H 12.0',
      'M 16.0 7.0 H 20.0',
      'M 14.0 5.0 A 2.0 2.0 0 1 0 14.0 9.0 A 2.0 2.0 0 1 0 14.0 5.0',
      'M 4.0 12.0 H 6.6',
      'M 10.6 12.0 H 20.0',
      'M 8.6 10.0 A 2.0 2.0 0 1 0 8.6 14.0 A 2.0 2.0 0 1 0 8.6 10.0',
      'M 4.0 17.0 H 13.2',
      'M 17.2 17.0 H 20.0',
      'M 15.2 15.0 A 2.0 2.0 0 1 0 15.2 19.0 A 2.0 2.0 0 1 0 15.2 15.0',
    ],
  },
  profile: {
    fills: [],
    strokes: [
      'M 12.0 4.0 A 3.6 3.6 0 1 0 12.0 11.2 A 3.6 3.6 0 1 0 12.0 4.0',
      'M 5.0 20.0 C 5.0 16.4 8.0 14.0 12.0 14.0 C 16.0 14.0 19.0 16.4 19.0 20.0',
    ],
  },
  add: {
    fills: [],
    strokes: [
      'M 12.0 5.0 V 19.0',
      'M 5.0 12.0 H 19.0',
    ],
  },
  close: {
    fills: [],
    strokes: [
      'M 6.0 6.0 L 18.0 18.0',
      'M 18.0 6.0 L 6.0 18.0',
    ],
  },
  check: {
    fills: [],
    strokes: [
      'M 4.8 12.6 L 9.6 17.4 L 19.2 7.2',
    ],
  },
  delete: {
    fills: [],
    strokes: [
      'M 4.2 6.8 H 19.8',
      'M 9.2 6.8 V 4.8 A 1.2 1.2 0 0 1 10.4 3.6 H 13.6 A 1.2 1.2 0 0 1 14.8 4.8 V 6.8',
      'M 6.4 6.8 L 7.4 18.6 A 2.0 2.0 0 0 0 9.4 20.4 H 14.6 A 2.0 2.0 0 0 0 16.6 18.6 L 17.6 6.8',
      'M 10.4 11.0 V 16.2',
      'M 13.6 11.0 V 16.2',
    ],
  },
  edit: {
    fills: [],
    strokes: [
      'M 4.2 19.8 L 8.2 19.0 L 19.0 8.2 A 2.0 2.0 0 0 0 16.2 5.4 L 5.4 16.2 Z',
      'M 13.8 7.8 L 16.6 10.6',
    ],
  },
  copy: {
    fills: [],
    strokes: [
      'M 9.2 8.8 H 18.2 A 1.8 1.8 0 0 1 20.0 10.6 V 18.6 A 1.8 1.8 0 0 1 18.2 20.4 H 9.2 A 1.8 1.8 0 0 1 7.4 18.6 V 10.6 A 1.8 1.8 0 0 1 9.2 8.8 Z',
      'M 5.4 15.2 A 1.6 1.6 0 0 1 3.8 13.6 V 5.6 A 1.8 1.8 0 0 1 5.6 3.8 H 13.8 A 1.6 1.6 0 0 1 15.4 5.4',
    ],
  },
  moreHoriz: {
    fills: [
      'M 4.4 12.0 A 1.6 1.6 0 1 0 7.6 12.0 A 1.6 1.6 0 1 0 4.4 12.0',
      'M 10.4 12.0 A 1.6 1.6 0 1 0 13.6 12.0 A 1.6 1.6 0 1 0 10.4 12.0',
      'M 16.4 12.0 A 1.6 1.6 0 1 0 19.6 12.0 A 1.6 1.6 0 1 0 16.4 12.0',
    ],
    strokes: [],
  },
  refresh: {
    fills: [],
    strokes: [
      'M 19.4 11.6 A 7.4 7.4 0 1 1 17.2 6.8 L 19.8 9.2',
      'M 19.8 4.4 V 9.2 H 15.0',
    ],
  },
  infinity: {
    fills: [],
    strokes: [
      'M 7.2 8.4 C 4.8 8.4 3.2 10.0 3.2 12.0 C 3.2 14.0 4.8 15.6 7.2 15.6 C 9.8 15.6 11.2 13.4 12.0 12.0 C 12.8 10.6 14.2 8.4 16.8 8.4 C 19.2 8.4 20.8 10.0 20.8 12.0 C 20.8 14.0 19.2 15.6 16.8 15.6 C 14.2 15.6 12.8 13.4 12.0 12.0 C 11.2 10.6 9.8 8.4 7.2 8.4 Z',
    ],
  },
  chevronUp: {
    fills: [],
    strokes: [
      'M 6.0 14.8 L 12.0 8.8 L 18.0 14.8',
    ],
  },
  chevronDown: {
    fills: [],
    strokes: [
      'M 6.0 9.2 L 12.0 15.2 L 18.0 9.2',
    ],
  },
  arrowBack: {
    fills: [],
    strokes: [
      'M 19.2 12.0 H 5.0',
      'M 10.6 6.4 L 5.0 12.0 L 10.6 17.6',
    ],
  },
  fullscreen: {
    fills: [],
    strokes: [
      'M 4.4 9.6 V 4.4 H 9.6',
      'M 14.4 4.4 H 19.6 V 9.6',
      'M 19.6 14.4 V 19.6 H 14.4',
      'M 9.6 19.6 H 4.4 V 14.4',
    ],
  },
  exitFullscreen: {
    fills: [],
    strokes: [
      'M 9.4 4.4 V 9.4 H 4.4',
      'M 14.6 4.4 V 9.4 H 19.6',
      'M 19.6 14.6 H 14.6 V 19.6',
      'M 4.4 14.6 H 9.4 V 19.6',
    ],
  },
  minimizeWindow: {
    fills: [],
    strokes: [
      'M 5.0 12.0 H 19.0',
    ],
    strokeWidth: 1.9,
  },
  maximizeWindow: {
    fills: [],
    strokes: [
      'M 5.6 5.6 H 18.4 A 1.2 1.2 0 0 1 19.6 6.8 V 17.2 A 1.2 1.2 0 0 1 18.4 18.4 H 5.6 A 1.2 1.2 0 0 1 4.4 17.2 V 6.8 A 1.2 1.2 0 0 1 5.6 5.6 Z',
    ],
    strokeWidth: 1.9,
  },
  restoreWindow: {
    fills: [],
    strokes: [
      'M 5.4 9.0 H 14.6 A 1.0 1.0 0 0 1 15.6 10.0 V 18.4 A 1.0 1.0 0 0 1 14.6 19.4 H 5.4 A 1.0 1.0 0 0 1 4.4 18.4 V 10.0 A 1.0 1.0 0 0 1 5.4 9.0 Z',
      'M 8.6 9.0 V 5.8 A 1.0 1.0 0 0 1 9.6 4.8 H 18.6 A 1.0 1.0 0 0 1 19.6 5.8 V 14.2 A 1.0 1.0 0 0 1 18.6 15.2 H 15.6',
    ],
    strokeWidth: 1.8,
  },
  folderOpen: {
    fills: [],
    strokes: [
      'M 3.8 18.6 V 6.8 A 1.8 1.8 0 0 1 5.6 5.0 H 9.6 L 11.4 7.4 H 18.4 A 1.8 1.8 0 0 1 20.2 9.2 V 11.0',
      'M 3.8 18.6 L 6.2 11.2 H 21.0 L 18.6 18.6 Z',
    ],
  },
  barChart: {
    fills: [],
    strokes: [
      'M 4.0 19.4 H 20.0',
      'M 7.0 19.4 V 13.2',
      'M 12.0 19.4 V 6.0',
      'M 17.0 19.4 V 10.2',
    ],
    strokeWidth: 2.0,
  },
  download: {
    fills: [],
    strokes: [
      'M 12.0 3.8 V 14.8',
      'M 7.8 10.6 L 12.0 14.8 L 16.2 10.6',
      'M 4.4 16.8 V 18.4 A 2.0 2.0 0 0 0 6.4 20.4 H 17.6 A 2.0 2.0 0 0 0 19.6 18.4 V 16.8',
    ],
  },
  externalLink: {
    fills: [],
    strokes: [
      'M 14.0 4.2 H 19.8 V 10.0',
      'M 10.2 13.8 L 19.8 4.2',
      'M 18.2 13.6 V 18.0 A 1.8 1.8 0 0 1 16.4 19.8 H 6.0 A 1.8 1.8 0 0 1 4.2 18.0 V 7.6 A 1.8 1.8 0 0 1 6.0 5.8 H 10.4',
    ],
  },
  eye: {
    fills: [],
    strokes: [
      'M 2.8 12.0 C 5.2 7.2 8.4 5.4 12.0 5.4 C 15.6 5.4 18.8 7.2 21.2 12.0 C 18.8 16.8 15.6 18.6 12.0 18.6 C 8.4 18.6 5.2 16.8 2.8 12.0 Z',
      'M 12.0 9.0 A 3.0 3.0 0 1 0 12.0 15.0 A 3.0 3.0 0 1 0 12.0 9.0',
    ],
  },
  eyeOff: {
    fills: [],
    strokes: [
      'M 3.6 3.6 L 20.4 20.4',
      'M 10.4 5.6 C 10.9 5.5 11.4 5.4 12.0 5.4 C 15.6 5.4 18.8 7.2 21.2 12.0 C 20.4 13.6 19.4 14.9 18.3 15.9',
      'M 14.8 18.0 C 13.9 18.4 13.0 18.6 12.0 18.6 C 8.4 18.6 5.2 16.8 2.8 12.0 C 3.9 9.8 5.4 8.2 7.1 7.1',
      'M 10.0 10.0 A 2.8 2.8 0 0 0 14.0 14.0',
    ],
  },
} satisfies Record<string, IconGeometry>;

export type UiIconId = keyof typeof UI_ICON_GEOMETRY;

export interface AppIconProps {
  name: AppIconId;
  size?: number;
  className?: string;
}

export const AppIcon: React.FC<AppIconProps> = ({ name, size = 20, className }) => {
  const geom = APP_ICON_GEOMETRY[name] || APP_ICON_GEOMETRY.ua_trident;
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      className={className}
      aria-hidden="true"
    >
      {geom.fills.map((d, idx) => (
        <path key={`f-${idx}`} d={d} fill="currentColor" fillOpacity={0.16} />
      ))}
      {geom.strokes.map((d, idx) => (
        <path
          key={`s-${idx}`}
          d={d}
          stroke="currentColor"
          strokeWidth={1.75}
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      ))}
    </svg>
  );
};

export interface UiIconProps {
  size?: number;
  className?: string;
  style?: React.CSSProperties;
  strokeWidth?: number;
}

function makeUiIcon(id: UiIconId): React.FC<UiIconProps> {
  const geom: IconGeometry = UI_ICON_GEOMETRY[id];
  const Comp: React.FC<UiIconProps> = ({ size = 16, className, style, strokeWidth }) => (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      className={className}
      style={style}
      aria-hidden="true"
    >
      {geom.fills.map((d, idx) => (
        <path key={`f-${idx}`} d={d} fill="currentColor" />
      ))}
      {geom.strokes.map((d, idx) => (
        <path
          key={`s-${idx}`}
          d={d}
          stroke="currentColor"
          strokeWidth={strokeWidth ?? geom.strokeWidth ?? 1.75}
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      ))}
    </svg>
  );
  Comp.displayName = `StudioIcon_${id}`;
  return Comp;
}

export const BrandMark = makeUiIcon('brandMark');
export const IconPlay = makeUiIcon('play');
export const IconPause = makeUiIcon('pause');
export const IconSkipPrev = makeUiIcon('skipPrev');
export const IconSkipNext = makeUiIcon('skipNext');
export const IconShuffle = makeUiIcon('shuffle');
export const IconRepeat = makeUiIcon('repeat');
export const IconRepeatOne = makeUiIcon('repeatOne');
export const IconHeart: React.FC<UiIconProps & { filled?: boolean }> = ({
  filled = false,
  size = 16,
  className,
  style,
  strokeWidth,
}) => {
  const geom = filled ? UI_ICON_GEOMETRY.heartFilled : UI_ICON_GEOMETRY.heart;
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      className={className}
      style={style}
      aria-hidden="true"
    >
      {geom.fills.map((d, idx) => (
        <path key={`f-${idx}`} d={d} fill="currentColor" />
      ))}
      {geom.strokes.map((d, idx) => (
        <path
          key={`s-${idx}`}
          d={d}
          stroke="currentColor"
          strokeWidth={strokeWidth ?? 1.75}
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      ))}
    </svg>
  );
};
export const IconQueue = makeUiIcon('queue');
export const IconPlaylistAdd = makeUiIcon('playlistAdd');
export const IconListEnd = makeUiIcon('listEnd');
export const IconLyrics = makeUiIcon('lyrics');
export const IconVolumeUp = makeUiIcon('volumeUp');
export const IconVolumeMute = makeUiIcon('volumeMute');
export const IconDisc = makeUiIcon('disc');
export const IconMusicNote = makeUiIcon('musicNote');
export const IconRadio = makeUiIcon('radio');
export const IconLibrary = makeUiIcon('library');
export const IconSearch = makeUiIcon('search');
export const IconSparkles = makeUiIcon('sparkles');
export const IconSliders = makeUiIcon('sliders');
export const IconProfile = makeUiIcon('profile');
export const IconAdd = makeUiIcon('add');
export const IconClose = makeUiIcon('close');
export const IconCheck = makeUiIcon('check');
export const IconDelete = makeUiIcon('delete');
export const IconEdit = makeUiIcon('edit');
export const IconCopy = makeUiIcon('copy');
export const IconMoreHoriz = makeUiIcon('moreHoriz');
export const IconRefresh = makeUiIcon('refresh');
export const IconInfinity = makeUiIcon('infinity');
export const IconChevronUp = makeUiIcon('chevronUp');
export const IconChevronDown = makeUiIcon('chevronDown');
export const IconArrowBack = makeUiIcon('arrowBack');
export const IconFullscreen = makeUiIcon('fullscreen');
export const IconExitFullscreen = makeUiIcon('exitFullscreen');
export const IconMinimizeWindow = makeUiIcon('minimizeWindow');
export const IconMaximizeWindow = makeUiIcon('maximizeWindow');
export const IconRestoreWindow = makeUiIcon('restoreWindow');
export const IconFolderOpen = makeUiIcon('folderOpen');
export const IconBarChart = makeUiIcon('barChart');
export const IconDownload = makeUiIcon('download');
export const IconExternalLink = makeUiIcon('externalLink');
export const IconEye = makeUiIcon('eye');
export const IconEyeOff = makeUiIcon('eyeOff');
