// Icons exported from the Figma file (Components page, Icon/*), unchanged. Each SVG is drawn
// at its own size, centred in the icon box the design gives it, and tinted with a token
// colour (expo-image `tintColor`), so no colour is hard-coded here.
import { Image } from 'expo-image';
import { View } from 'react-native';

const icons = {
  // Bottom navigation, 22 px boxes (Customer: Home, Bookings, Payments, Support, Profile).
  home: { source: require('../../assets/icons/home.svg'), width: 18.5, height: 20.3333, box: 22 },
  calendar: { source: require('../../assets/icons/calendar.svg'), width: 18.5, height: 20.3333, box: 22 },
  card: { source: require('../../assets/icons/card.svg'), width: 20.3333, height: 14.8333, box: 22 },
  chat: { source: require('../../assets/icons/chat.svg'), width: 18.5, height: 18.5, box: 22 },
  user: { source: require('../../assets/icons/user.svg'), width: 16.6667, height: 18.5, box: 22 },
  // Welcome illustration placeholder, category tiles and "How it works", 24 px boxes.
  homeLarge: { source: require('../../assets/icons/home-large.svg'), width: 20, height: 22, box: 24 },
  sparkles: { source: require('../../assets/icons/sparkles.svg'), width: 20, height: 20, box: 24 },
  grid: { source: require('../../assets/icons/grid.svg'), width: 20, height: 20, box: 24 },
  edit: { source: require('../../assets/icons/edit.svg'), width: 20, height: 19.1213, box: 24 },
  shieldCheck: { source: require('../../assets/icons/shield-check.svg'), width: 18, height: 22, box: 24 },
  cardLarge: { source: require('../../assets/icons/card-large.svg'), width: 22, height: 16, box: 24 },
  // Empty state illustration, 32 px box.
  calendarLarge: { source: require('../../assets/icons/empty-calendar.svg'), width: 26, height: 28.6667, box: 32 },
  // Banner, button and option-card icons, 20 px boxes.
  wifiOff: { source: require('../../assets/icons/wifi-off.svg'), width: 18.6667, height: 18.6667, box: 20 },
  info: { source: require('../../assets/icons/info.svg'), width: 18.6667, height: 18.6667, box: 20 },
  globe: { source: require('../../assets/icons/globe.svg'), width: 18.6667, height: 18.6667, box: 20 },
  refresh: { source: require('../../assets/icons/refresh.svg'), width: 17, height: 17, box: 20 },
  // Market chip, 16 and 14 px boxes.
  pin: { source: require('../../assets/icons/pin.svg'), width: 14, height: 16.6667, box: 16 },
  chevronDown: { source: require('../../assets/icons/chevron-down.svg'), width: 9, height: 5.5, box: 14 },
  // App bar, 24 px box.
  chevronLeft: { source: require('../../assets/icons/chevron-left.svg'), width: 8, height: 14, box: 24 },
  // Selected indicator, 14 px box.
  check: { source: require('../../assets/icons/check-on-brand.svg'), width: 11.3333, height: 8.41667, box: 14 },
  // Error state, 36 px box.
  alertCircle: { source: require('../../assets/icons/alert-circle.svg'), width: 32, height: 32, box: 36 },
  // P1.M1, sign-in and account (Figma "Customer mobile / 01 Sign-in", "06 Address", "20 Profile").
  // App bar close, 24 px box.
  close: { source: require('../../assets/icons/close.svg'), width: 14, height: 14, box: 24 },
  // Locked-out illustration and list items, 24 px boxes.
  lock: { source: require('../../assets/icons/lock.svg'), width: 20, height: 22, box: 24 },
  pinLarge: { source: require('../../assets/icons/pin-large.svg'), width: 20, height: 24, box: 24 },
  globeLarge: { source: require('../../assets/icons/globe-large.svg'), width: 22, height: 22, box: 24 },
  // Address form map pin, 36 px box.
  pinMap: { source: require('../../assets/icons/pin-map.svg'), width: 29, height: 35, box: 36 },
  // Field, button and list-trailing icons, 20 px boxes.
  pinField: { source: require('../../assets/icons/pin-field.svg'), width: 17, height: 20.3333, box: 20 },
  plus: { source: require('../../assets/icons/plus.svg'), width: 13.6667, height: 13.6667, box: 20 },
  chevronRight: { source: require('../../assets/icons/chevron-right.svg'), width: 7, height: 12, box: 20 },
  calendarSmall: { source: require('../../assets/icons/calendar-small.svg'), width: 17, height: 18.6667, box: 20 },
  // Small button, chip check and field error, 16 px boxes.
  navigation: { source: require('../../assets/icons/navigation.svg'), width: 14.6667, height: 14.6667, box: 16 },
  checkSmall: { source: require('../../assets/icons/check-small.svg'), width: 12.6667, height: 9.33333, box: 16 },
  alertCircleSmall: { source: require('../../assets/icons/alert-circle-small.svg'), width: 15.3333, height: 15.3333, box: 16 },
  // P1.M4 orders, visits and payments (Figma "Status chip" 12:188, "Visit card" 16:851, "Check-in
  // code" 15:696, "Rate the visit" 30:2933, "Payments / Invoices" 32:3852).
  // Status chip, 14 px box.
  clockSmall: { source: require('../../assets/icons/clock-small.svg'), width: 13.6667, height: 13.6667, box: 14 },
  // Visit card meta and the check-in code's QR option, 16 px boxes.
  qr: { source: require('../../assets/icons/qr.svg'), width: 14, height: 14, box: 16 },
  // Support button and document rows, 20 px boxes.
  fileText: { source: require('../../assets/icons/file-text.svg'), width: 15.3333, height: 18.6667, box: 20 },
  // Rating stars, 24 px box.
  star: { source: require('../../assets/icons/star.svg'), width: 22.0001, height: 21.02, box: 24 },
  // P1.M3 checkout (Figma "Mobile-money prompt" 15:695, "11 Checkout / Pending" 27:2066,
  // "Success" 27:2104, "Failed" 27:2160, "Expired" 27:2219).
  // The prompt's countdown ring, 28 px box.
  phoneLarge: { source: require('../../assets/icons/phone-large.svg'), width: 25.2035, height: 25.2496, box: 28 },
  // The state illustrations, 24 px boxes.
  clockLarge: { source: require('../../assets/icons/clock-large.svg'), width: 22, height: 22, box: 24 },
  checkLarge: { source: require('../../assets/icons/check-large.svg'), width: 18, height: 13, box: 24 },
  alertCircleLarge: { source: require('../../assets/icons/alert-circle-large.svg'), width: 22, height: 22, box: 24 },
  // The security note, 14 px box.
  lockSmall: { source: require('../../assets/icons/lock-small.svg'), width: 12.5, height: 13.6667, box: 14 },
} as const;

export type IconName = keyof typeof icons;

export interface IconProps {
  readonly name: IconName;
  readonly tint: string;
  /**
   * Scales the box and the drawing together, keeping their proportions. Only for empty states
   * whose 32 px icon the design draws for one tab (calendar) and the other tabs reuse.
   */
  readonly scale?: number;
}

export function Icon({ name, tint, scale = 1 }: IconProps) {
  const icon = icons[name];
  const box = icon.box * scale;
  return (
    <View
      style={{ width: box, height: box, alignItems: 'center', justifyContent: 'center' }}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants">
      <Image
        source={icon.source}
        style={{ width: icon.width * scale, height: icon.height * scale }}
        contentFit="contain"
        tintColor={tint}
      />
    </View>
  );
}

/** The 32 px empty-state icon, drawn from a 22 px navigation icon (see Icon `scale`). */
export const EMPTY_ICON_SCALE = 32 / 22;
