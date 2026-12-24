// Elevation: the Figma effect styles `Elevation/1 Card`, `Elevation/2 Raised` and
// `Elevation/3 Overlay`.
//
// Taken from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx, page Foundations) on
// 2026-12-24. Every shadow is a drop shadow in stone/900 at a low opacity.

import { palette } from './primitives';

export interface ShadowLayer {
  readonly offsetX: number;
  readonly offsetY: number;
  /** Figma's blur, which is the CSS blur radius. */
  readonly blur: number;
  readonly spread: number;
  /** Hex, without alpha. */
  readonly color: string;
  /** 0 to 1. */
  readonly opacity: number;
}

export interface Elevation {
  readonly figmaName: string;
  readonly description: string;
  readonly layers: readonly ShadowLayer[];
}

const shadowColor = palette.stone[900];

function layer(offsetY: number, blur: number, opacity: number): ShadowLayer {
  return { offsetX: 0, offsetY, blur, spread: 0, color: shadowColor, opacity };
}

export const elevation = {
  card: {
    figmaName: 'Elevation/1 Card',
    description: 'Cards resting on the canvas',
    layers: [layer(1, 2, 0.05), layer(2, 6, 0.06)],
  },
  raised: {
    figmaName: 'Elevation/2 Raised',
    description: 'Sticky bars, floating buttons, dropdowns',
    layers: [layer(4, 12, 0.08)],
  },
  overlay: {
    figmaName: 'Elevation/3 Overlay',
    description: 'Bottom sheets, dialogs',
    layers: [layer(12, 32, 0.14)],
  },
} as const satisfies Record<string, Elevation>;

export type ElevationName = keyof typeof elevation;

function rgba(hex: string, opacity: number): string {
  const [r, g, b] = [1, 3, 5].map((start) => Number.parseInt(hex.slice(start, start + 2), 16));
  return `rgba(${r}, ${g}, ${b}, ${opacity})`;
}

/**
 * The CSS `box-shadow` value. React Native accepts the same string in its `boxShadow` style
 * (New Architecture, which Expo SDK 58 uses).
 */
export function boxShadow(value: Elevation): string {
  return value.layers
    .map((l) => `${l.offsetX}px ${l.offsetY}px ${l.blur}px ${l.spread}px ${rgba(l.color, l.opacity)}`)
    .join(', ');
}

/** `boxShadow` of every elevation, for example `shadow.card`. */
export const shadow = {
  card: boxShadow(elevation.card),
  raised: boxShadow(elevation.raised),
  overlay: boxShadow(elevation.overlay),
} as const satisfies Record<ElevationName, string>;
