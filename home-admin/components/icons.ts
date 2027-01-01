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
  edit: { src: "/icons/edit.svg", inset: "11.99% 12.5% 16.67% 12.5%", outset: "-7.01% -6.67%" },
  "edit-active": { src: "/icons/edit-active.svg", inset: "11.99% 12.5% 16.67% 12.5%", outset: "-7.01% -6.67%" },
  "check-small": { src: "/icons/check-sm.svg", inset: "25% 16.67% 29.17% 16.67%", outset: "-15.58% -10.71%" },
  "edit-warning-small": { src: "/icons/edit-warning-sm.svg", inset: "11.99% 12.5% 16.67% 12.5%", outset: "-10.01% -9.52%" },
  sparkles: { src: "/icons/sparkles.svg", inset: "12.5%", outset: "-6.67%" },
  "alert-circle-medium": { src: "/icons/alert-circle-md.svg", inset: "8.33%", outset: "-6%" },
  chat: { src: "/icons/chat.svg", inset: "12.5%", outset: "-6.67%" },
  "chat-active": { src: "/icons/chat-active.svg", inset: "12.5%", outset: "-6.67%" },
  "clock-success": { src: "/icons/clock-success-sm.svg", inset: "8.33%", outset: "-8.57%" },
  "alert-circle-on-brand": { src: "/icons/alert-circle-on-brand-sm.svg", inset: "8.33%", outset: "-8.57%" },
  "check-brand-small": { src: "/icons/check-brand-sm.svg", inset: "25% 16.67% 29.17% 16.67%", outset: "-15.58% -10.71%" },
  "plus-on-brand": { src: "/icons/plus-on-brand.svg", inset: "20.83%", outset: "-10.71%" },
  "check-on-brand-small": { src: "/icons/check-on-brand-sm.svg", inset: "25% 16.67% 29.17% 16.67%", outset: "-15.58% -10.71%" },
  "phone-brand-small": { src: "/icons/phone-brand-sm.svg", inset: "8.33% 8.33% 8.63% 8.8%", outset: "-7.53% -7.54%" },
  "plus-brand": { src: "/icons/plus-brand.svg", inset: "20.83%", outset: "-10.71%" },
} as const satisfies Record<string, { src: string; inset: string; outset: string }>;

export type IconName = keyof typeof icons;

/** The active (brand-coloured) variant of a navigation icon, where the design has one. */
export function activeIcon(name: IconName): IconName {
  const active = `${name}-active`;
  return active in icons ? (active as IconName) : name;
}
