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
  // P1.W1b: requests, offers, orders and visits (Figma 38:767, 38:869, 40:1034, 29:2614, 30:2933).
  "close-small": { src: "/icons/close-16.svg", inset: "25%", outset: "-12.5%" },
  "clock-large": { src: "/icons/clock-24.svg", inset: "8.33%", outset: "-5%" },
  calendar: { src: "/icons/calendar-20.svg", inset: "8.33% 12.5%", outset: "-6% -6.67%" },
  "calendar-small": { src: "/icons/calendar-14.svg", inset: "8.33% 12.5%", outset: "-8.57% -9.52%" },
  chat: { src: "/icons/chat-20.svg", inset: "12.5%", outset: "-6.67%" },
  "file-text": { src: "/icons/file-text.svg", inset: "8.33% 16.67%", outset: "-6% -7.5%" },
  "refresh-small": { src: "/icons/refresh-14.svg", inset: "12.5%", outset: "-9.52%" },
  // P1.W1c and P1.D3: paying (Figma "Checkout" 38:1012, "Approve on phone" 41:132, payment-link header 41:2).
  lock: { src: "/icons/lock-20.svg", inset: "8.33% 12.5%", outset: "-6% -6.67%" },
  "lock-small": { src: "/icons/lock-14.svg", inset: "8.33% 12.5%", outset: "-8.57% -9.52%" },
  "phone-large": { src: "/icons/phone-28.svg", inset: "8.33% 8.33% 8.63% 8.8%", outset: "-4.3% -4.31%" },
  // The timeline's current step: a filled circle whose centre dot is cut out (drawn in the text colour).
  "timeline-current": { src: "/icons/timeline-current.svg", inset: "0", outset: "0" },
} as const satisfies Record<string, { src: string; inset: string; outset: string }>;

export type IconName = keyof typeof icons;
