// Icons exported from the Figma file (Components page, Icon/*), unchanged. Each SVG is drawn
// at its own size, centred in the icon box the design gives it, and tinted with a token
// colour (expo-image `tintColor`), so no colour is hard-coded here.
import { Image } from 'expo-image';
import { View } from 'react-native';

const icons = {
  // Bottom navigation, 22 px boxes.
  briefcase: { source: require('../../assets/icons/briefcase.svg'), width: 20.3333, height: 18.5, box: 22 },
  calendar: { source: require('../../assets/icons/calendar.svg'), width: 18.5, height: 20.3333, box: 22 },
  wallet: { source: require('../../assets/icons/wallet.svg'), width: 19.4167, height: 18.5, box: 22 },
  book: { source: require('../../assets/icons/book.svg'), width: 16.6667, height: 20.3333, box: 22 },
  user: { source: require('../../assets/icons/user.svg'), width: 16.6667, height: 18.5, box: 22 },
  // Empty state illustration, 32 px box.
  calendarLarge: { source: require('../../assets/icons/empty-calendar.svg'), width: 26, height: 28.6667, box: 32 },
  // Banner, button and option-card icons, 20 px boxes.
  wifiOff: { source: require('../../assets/icons/wifi-off.svg'), width: 18.6667, height: 18.6667, box: 20 },
  info: { source: require('../../assets/icons/info.svg'), width: 18.6667, height: 18.6667, box: 20 },
  globe: { source: require('../../assets/icons/globe.svg'), width: 18.6667, height: 18.6667, box: 20 },
  refresh: { source: require('../../assets/icons/refresh.svg'), width: 17, height: 17, box: 20 },
  // App bar, 24 px box.
  chevronLeft: { source: require('../../assets/icons/chevron-left.svg'), width: 8, height: 14, box: 24 },
  // Selected indicator, 14 px box.
  check: { source: require('../../assets/icons/check-on-brand.svg'), width: 11.3333, height: 8.41667, box: 14 },
  // Error state, 36 px box.
  alertCircle: { source: require('../../assets/icons/alert-circle.svg'), width: 32, height: 32, box: 36 },
  // P1.K1 sign-in (the customer app's exports of the same Figma icons, home-mobile/assets/icons).
  // App bar close, 24 px box.
  close: { source: require('../../assets/icons/close.svg'), width: 14, height: 14, box: 24 },
  // Locked-out illustration, 24 px box.
  lock: { source: require('../../assets/icons/lock.svg'), width: 20, height: 22, box: 24 },
  // Chip check and field error, 16 px boxes.
  checkSmall: { source: require('../../assets/icons/check-small.svg'), width: 12.6667, height: 9.33333, box: 16 },
  alertCircleSmall: { source: require('../../assets/icons/alert-circle-small.svg'), width: 15.3333, height: 15.3333, box: 16 },
  // P1.K1 job offers and jobs (Figma "Job offer card", 16:943: Icon/clock, Icon/pin, Icon/sparkles).
  // Status chip, 14 px box.
  clockSmall: { source: require('../../assets/icons/clock-small.svg'), width: 13.6667, height: 13.6667, box: 14 },
  // Detail rows, 18 px boxes.
  clock: { source: require('../../assets/icons/clock.svg'), width: 17, height: 17, box: 18 },
  pin: { source: require('../../assets/icons/pin.svg'), width: 15.5, height: 18.5, box: 18 },
  sparkles: { source: require('../../assets/icons/sparkles.svg'), width: 15.5, height: 15.5, box: 18 },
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
