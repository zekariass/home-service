/**
 * The console's icons: SVGs exported from the approved Figma file (Components page, Icon/*),
 * in public/icons/, with the geometry the design places them at. Each icon sits in a square box;
 * `inset` positions its drawing inside the box and `outset` makes room for the stroke, as in
 * Figma. Colours are part of each SVG (the design binds the stroke to a colour token), so an icon
 * used in two colours has two files (`globe` for an inactive menu item, `globe-active`).
 *
 * New navigation icons are added at the end, one per line, with the menu entry that uses them.
 */
export const icons = {
  globe: { src: "/icons/globe.svg", inset: "8.33%", outset: "-6%" },
  "globe-active": { src: "/icons/globe-active.svg", inset: "8.33%", outset: "-6%" },
  pin: { src: "/icons/pin.svg", inset: "4.17% 12.5%", outset: "-6.82% -8.33%" },
  "chevron-down": { src: "/icons/chevron-down.svg", inset: "37.5% 25%", outset: "-28.57% -14.29%" },
  info: { src: "/icons/info.svg", inset: "8.33%", outset: "-6%" },
  "alert-circle": { src: "/icons/alert-circle-sm.svg", inset: "8.33%", outset: "-8.57%" },
  "alert-circle-large": { src: "/icons/alert-circle-lg.svg", inset: "8.33%", outset: "-3.33%" },
  refresh: { src: "/icons/refresh.svg", inset: "12.5%", outset: "-6.67%" },
} as const satisfies Record<string, { src: string; inset: string; outset: string }>;

export type IconName = keyof typeof icons;

/** The active (brand-coloured) variant of a navigation icon, where the design has one. */
export function activeIcon(name: IconName): IconName {
  const active = `${name}-active`;
  return active in icons ? (active as IconName) : name;
}
