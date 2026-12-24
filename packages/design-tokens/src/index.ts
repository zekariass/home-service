// PLACEHOLDER design tokens.
//
// The brand (name, colours, type) is owner decision D3 (Plan §3.1), which is still open.
// These values are neutral stand-ins so the apps can share one set of names now; expect
// every value to change when D3 is decided. Only the names and the Ethiopic font family
// (Design §13.2) are meant to last.
//
// Lengths are unitless numbers: density-independent pixels in React Native, and CSS pixels
// on the web (add "px").

/** Placeholder colours (D3 pending). Text pairs meet WCAG 2.2 AA contrast (4.5:1). */
export const color = {
  primary: '#1D5FBF',
  onPrimary: '#FFFFFF',
  background: '#FFFFFF',
  surface: '#F4F5F7',
  text: '#1B1D21',
  textMuted: '#555B66',
  border: '#D5D9E0',
  danger: '#B3261E',
  success: '#1E7B34',
} as const;

/** Placeholder spacing scale (D3 pending). */
export const spacing = {
  none: 0,
  xs: 4,
  sm: 8,
  md: 16,
  lg: 24,
  xl: 32,
  xxl: 48,
} as const;

/** Placeholder corner radii (D3 pending). */
export const radius = {
  none: 0,
  sm: 4,
  md: 8,
  lg: 16,
  pill: 9999,
} as const;

/**
 * Font families, by script. Amharic and Tigrinya are written in Ethiopic script, which
 * needs a font that covers it (Design §13.2). The apps load these fonts; this package only
 * names them. In React Native, `fontFamily` is the name the font was loaded under.
 */
export const fontFamily = {
  /** Latin script: English, Afaan Oromo. Placeholder until D3. */
  latin: 'Noto Sans',
  /** Ethiopic script: Amharic, Tigrinya. */
  ethiopic: 'Noto Sans Ethiopic',
} as const;

/** CSS `font-family` stacks for the web: the token font, then fonts that cover the same script. */
export const fontStack = {
  latin: `"${fontFamily.latin}", system-ui, sans-serif`,
  ethiopic: `"${fontFamily.ethiopic}", "Nyala", "Kefa", "Abyssinica SIL", system-ui, sans-serif`,
} as const;

/** Placeholder type scale (D3 pending). */
export const fontSize = {
  sm: 14,
  md: 16,
  lg: 20,
  xl: 24,
  xxl: 32,
} as const;

/** Placeholder font weights, as strings so React Native and CSS both accept them. */
export const fontWeight = {
  regular: '400',
  semibold: '600',
  bold: '700',
} as const;

/** Line height as a multiple of the font size. Ethiopic glyphs are taller; prefer `relaxed`. */
export const lineHeight = {
  tight: 1.25,
  normal: 1.5,
  relaxed: 1.7,
} as const;

export const tokens = { color, spacing, radius, fontFamily, fontStack, fontSize, fontWeight, lineHeight } as const;

export type Tokens = typeof tokens;
