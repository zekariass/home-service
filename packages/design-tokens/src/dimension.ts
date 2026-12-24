// Spacing, radius and size: the Figma variable collection "Spacing" (mode "Value"), plus the
// frame widths and touch-target rule from the Handoff page.
//
// Taken from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx) on 2026-12-24. Lengths are
// unitless numbers: density-independent pixels in React Native, CSS pixels on the web (the CSS
// export adds "px").

/** `space/<n>`, web `var(--space-<n>)`. The key is the value in pixels: `space[16]` is 16. */
export const space = {
  0: 0,
  2: 2,
  4: 4,
  8: 8,
  12: 12,
  16: 16,
  20: 20,
  24: 24,
  32: 32,
  40: 40,
  48: 48,
  64: 64,
} as const;

/** `radius/<name>`, web `var(--radius-<name>)`. */
export const radius = {
  sm: 6,
  md: 12,
  lg: 16,
  xl: 20,
  '2xl': 28,
  full: 9999,
} as const;

/** `size/<name>`, web `var(--size-<name>)`, for example `size.touchMin` is `size/touch-min`. */
export const size = {
  iconSm: 16,
  iconMd: 20,
  iconLg: 24,
  /** Touch targets are at least 48 × 48 on mobile; small buttons keep a 48 px hit area. */
  touchMin: 48,
} as const;

/**
 * The widths the Figma frames are drawn at (Handoff, "Breakpoints"). These are design
 * widths, not media-query breakpoints: the file does not say at which width a layout
 * switches.
 */
export const designWidth = {
  /** Customer mobile and provider app. */
  mobile: 360,
  /** The iOS check frames (393 × 852). */
  mobileIos: 393,
  webDesktop: 1440,
  webTablet: 1024,
  webMobile: 390,
  admin: 1440,
} as const;
