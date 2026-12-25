/**
 * The website's icons: SVGs exported from the approved Figma file (Components page, Icon/*), in
 * public/icons/, with the geometry the design places them at. Each icon sits in a square box;
 * `inset` positions its drawing inside the box and `outset` makes room for the stroke, as in Figma.
 * The SVG is used as a mask, so the icon takes the colour of its text (`currentColor`): the design
 * binds every icon's stroke to a colour token, and this keeps one file per drawing.
 */
export const icons = {
  "chevron-down": { src: "/icons/chevron-down.svg", inset: "37.5% 25%", outset: "-28.57% -14.29%" },
  "chevron-left": { src: "/icons/chevron-left.svg", inset: "25% 37.5%", outset: "-8.33% -16.67%" },
  close: { src: "/icons/close.svg", inset: "25%", outset: "-8.33%" },
  "pin-small": { src: "/icons/pin-16.svg", inset: "4.17% 12.5%", outset: "-6.82% -8.33%" },
  pin: { src: "/icons/pin-20.svg", inset: "4.17% 12.5%", outset: "-5.45% -6.67%" },
  home: { src: "/icons/home.svg", inset: "8.33% 12.5%", outset: "-6% -6.67%" },
  user: { src: "/icons/user.svg", inset: "12.5% 16.67%", outset: "-6.67% -7.5%" },
  plus: { src: "/icons/plus.svg", inset: "20.83%", outset: "-10.71%" },
  check: { src: "/icons/check.svg", inset: "25% 16.67% 29.17%", outset: "-15.58% -10.71%" },
  clock: { src: "/icons/clock.svg", inset: "8.33%", outset: "-8.57%" },
  phone: { src: "/icons/phone.svg", inset: "8.33% 8.33% 8.63% 8.8%", outset: "-6.02% -6.03%" },
  info: { src: "/icons/info.svg", inset: "8.33%", outset: "-6%" },
  "alert-circle": { src: "/icons/alert-circle-sm.svg", inset: "8.33%", outset: "-8.57%" },
  "alert-circle-large": { src: "/icons/alert-circle-lg.svg", inset: "8.33%", outset: "-3.33%" },
  globe: { src: "/icons/globe.svg", inset: "8.33%", outset: "-6%" },
} as const satisfies Record<string, { src: string; inset: string; outset: string }>;

export type IconName = keyof typeof icons;
