// The pieces of the order, visit and payment screens, from the approved Figma frames (Customer
// mobile: "Bookings / Scheduled visits" 28:2332, "Order details" 28:2151, "Visit day" 29:2402,
// 29:2614, 29:2863, "Rate the visit" 30:2933, "Payments / Invoices" 32:3852, "Invoice detail"
// 32:3999), built from the design tokens only.
import { color, radius, size, space } from '@home-service/design-tokens';
import type { DayOfWeek } from '@home-service/i18n/mobile';
import { Image } from 'expo-image';
import { disableAppSwitcherProtectionAsync, enableAppSwitcherProtectionAsync, usePreventScreenCapture } from 'expo-screen-capture';
import { useEffect, useId, useState, type ReactNode } from 'react';
import { Platform, Pressable, View } from 'react-native';

import { useT } from '@/i18n/locale';
import { AppText } from '@/ui/app-text';
import { StatusChip } from '@/ui/components';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';

import { codeDigits, type ChipStyle } from './model';
import { qrMatrix, QUIET_ZONE } from './qr';

/** Figma "Tab" (14:596): equal tabs with an indicator under the chosen one; each at least 48 high. */
export function SegmentedTabs<K extends string>({
  tabs,
  selected,
  onSelect,
}: {
  readonly tabs: readonly { readonly key: K; readonly label: string }[];
  readonly selected: K;
  readonly onSelect: (key: K) => void;
}) {
  return (
    <View accessibilityRole="tablist" style={{ flexDirection: 'row', alignSelf: 'stretch' }}>
      {tabs.map((tab) => {
        const active = tab.key === selected;
        return (
          <Pressable
            key={tab.key}
            accessibilityRole="tab"
            accessibilityState={{ selected: active }}
            onPress={() => onSelect(tab.key)}
            testID={`segment-${tab.key}`}
            style={{ flex: 1, minHeight: size.touchMin, paddingTop: space[12], paddingHorizontal: space[12], gap: space[8], alignItems: 'center', justifyContent: 'flex-end' }}>
            <AppText variant="labelM" color={active ? color.text.brand : color.text.secondary} align="center">
              {tab.label}
            </AppText>
            <View
              style={{
                height: componentSize.tabIndicator,
                borderRadius: componentSize.tabIndicatorRadius,
                alignSelf: 'stretch',
                backgroundColor: active ? color.bg.brand : undefined,
              }}
            />
          </Pressable>
        );
      })}
    </View>
  );
}

/** A status chip from a status's style and label. */
export function Status({ style, label, testID }: { readonly style: ChipStyle; readonly label: string; readonly testID?: string }) {
  return <StatusChip tone={style.tone} icon={style.icon} label={label} testID={testID} />;
}

/** Figma "Visit row" date tile (28:2356): the weekday and the day, in a 52 px brand tile. */
export function DateTile({ tile }: { readonly tile: { readonly weekday: DayOfWeek; readonly day: number } | null }) {
  const t = useT('mobileOrders');
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{
        width: componentSize.dateTile,
        height: componentSize.dateTile,
        borderRadius: componentSize.dateTileRadius,
        backgroundColor: color.bg.brandSubtle,
        alignItems: 'center',
        justifyContent: 'center',
      }}>
      {tile === null ? (
        <Icon name="calendarSmall" tint={color.icon.brand} />
      ) : (
        <>
          <AppText variant="labelS" color={color.text.brand}>
            {t(`weekday.${tile.weekday}`)}
          </AppText>
          <AppText variant="titleS" color={color.text.brand}>
            {String(tile.day)}
          </AppText>
        </>
      )}
    </View>
  );
}

/** A bordered row card that opens a record (Figma "Visit row" 28:2355, invoice rows 32:3852). */
export function RowCard({
  leading,
  title,
  subtitle,
  trailing,
  onPress,
  accessibilityLabel,
  testID,
}: {
  readonly leading: ReactNode;
  readonly title: string;
  readonly subtitle?: string;
  readonly trailing?: ReactNode;
  readonly onPress: () => void;
  readonly accessibilityLabel: string;
  readonly testID?: string;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      onPress={onPress}
      testID={testID}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[12],
        padding: space[12],
        minHeight: size.touchMin,
        borderRadius: radius.md,
        borderWidth: 1,
        borderColor: color.border.default,
        backgroundColor: pressed ? color.bg.subtle : color.bg.surface,
        alignSelf: 'stretch',
      })}>
      {leading}
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="labelL">{title}</AppText>
        {subtitle !== undefined && (
          <AppText variant="bodyS" color={color.text.secondary}>
            {subtitle}
          </AppText>
        )}
      </View>
      {trailing}
    </Pressable>
  );
}

/** A label and its value on one line (Figma "Invoice detail" 32:3999, "Order details" 28:2151). */
export function LabelValue({ label, value, strong = false, testID }: { readonly label: string; readonly value: string; readonly strong?: boolean; readonly testID?: string }) {
  const shell = useT('mobileShell');
  return (
    <View accessible accessibilityLabel={shell('a11y.titleWithSubtitle', { title: label, subtitle: value })} style={{ flexDirection: 'row', justifyContent: 'space-between', gap: space[12], alignSelf: 'stretch' }}>
      <AppText variant="bodyM" color={color.text.secondary} style={{ flexShrink: 1 }}>
        {label}
      </AppText>
      <AppText variant={strong ? 'labelL' : 'bodyM'} style={{ flexShrink: 1, textAlign: 'right' }} testID={testID}>
        {value}
      </AppText>
    </View>
  );
}

/**
 * A provider as the customer sees them (Figma "Avatar" 12:285: the approved photo, or the
 * initial; first name only beside it, never contact details). The photo URL is short-lived and
 * signed: it is never cached (expo-image `cachePolicy="none"`) or logged.
 */
export function ProviderRow({ firstName, photoUrl, role }: { readonly firstName: string; readonly photoUrl?: string; readonly role: string }) {
  const t = useT('mobileOrders');
  const [photoFailed, setPhotoFailed] = useState(false);
  const initial = Array.from(firstName.trim())[0];
  return (
    <View accessible accessibilityLabel={t('visit.providerLabel', { name: firstName, role })} style={{ flexDirection: 'row', alignItems: 'center', gap: space[12] }}>
      <View
        style={{
          width: componentSize.avatarMedium,
          height: componentSize.avatarMedium,
          borderRadius: radius.full,
          backgroundColor: color.bg.accentSubtle,
          alignItems: 'center',
          justifyContent: 'center',
          overflow: 'hidden',
        }}>
        {photoUrl !== undefined && !photoFailed ? (
          <Image
            source={{ uri: photoUrl }}
            cachePolicy="none"
            style={{ width: componentSize.avatarMedium, height: componentSize.avatarMedium }}
            contentFit="cover"
            onError={() => setPhotoFailed(true)}
          />
        ) : initial === undefined ? (
          <Icon name="user" tint={color.icon.accent} />
        ) : (
          <AppText variant="labelM" color={color.text.accent}>
            {initial}
          </AppText>
        )}
      </View>
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="labelL">{firstName}</AppText>
        <AppText variant="bodyS" color={color.text.secondary}>
          {role}
        </AppText>
      </View>
    </View>
  );
}

/**
 * The QR code of a check-in value, drawn as rows of dark runs on the surface colour (dark on
 * light, with its quiet zone), so a provider's camera can read it.
 */
function QrCode({ value, label }: { readonly value: string; readonly label: string }) {
  const matrix = qrMatrix(value);
  if (matrix === null) {
    return null;
  }
  const side = matrix.modules + QUIET_ZONE * 2;
  const unit = componentSize.qrSide / side;
  return (
    <View
      accessible
      accessibilityRole="image"
      accessibilityLabel={label}
      testID="check-in-qr"
      style={{ width: componentSize.qrSide, height: componentSize.qrSide, backgroundColor: color.bg.surface, borderRadius: radius.md, padding: unit * QUIET_ZONE }}>
      {matrix.rows.map((runs, row) => (
        <View key={row} style={{ height: unit, flexDirection: 'row' }}>
          {runs.map((run) => (
            <View
              key={run.start}
              style={{ position: 'absolute', left: run.start * unit, width: run.length * unit, height: unit, backgroundColor: color.text.primary }}
            />
          ))}
        </View>
      ))}
    </View>
  );
}

/**
 * The iOS app-switcher protection is one switch for the whole app, not counted by the library:
 * it is turned on by the first holder and off by the last. The calls run one after another, so a
 * late "off" never overtakes a newer "on".
 */
let switcherHolders = 0;
let switcherCalls: Promise<void> = Promise.resolve();

function holdAppSwitcherProtection(): () => void {
  switcherHolders += 1;
  if (switcherHolders === 1) {
    switcherCalls = switcherCalls.then(() => enableAppSwitcherProtectionAsync()).catch(() => undefined);
  }
  return () => {
    switcherHolders -= 1;
    if (switcherHolders === 0) {
      switcherCalls = switcherCalls.then(() => disableAppSwitcherProtectionAsync()).catch(() => undefined);
    }
  };
}

/**
 * While a check-in code can show, the phone may not capture the screen (expo-screen-capture): no
 * screenshots or recordings, a blank Recents preview on Android (FLAG_SECURE) and a blurred
 * app-switcher snapshot on iOS. The visit screen mounts this while the visit has a code and the
 * screen is in view, whether the app is in the foreground or not: the code itself goes with the
 * foreground, but the protection must stay while the phone takes its snapshot for the switcher.
 * Every other screen, including those pushed over the visit, stays capturable. Each holder has
 * its own key, as the library allows capture again once no key is held. A decision the owner can
 * reverse (PR #85): it also blocks screenshots the customer takes on purpose.
 */
export function CheckInCaptureProtection(): null {
  usePreventScreenCapture(`check-in-code-${useId()}`);
  useEffect(() => (Platform.OS === 'ios' ? holdAppSwitcherProtection() : undefined), []);
  return null;
}

/**
 * Figma "Check-in code" (15:696): the four digits in white boxes on the brand colour, the
 * instruction, and the QR alternative. The code is a secret (fulfilment.yaml): it is shown here
 * only, never logged, and the screen drops it when it closes; the visit screen blocks capture
 * while it can show (`CheckInCaptureProtection`).
 */
export function CheckInCodeCard({
  code,
  qrValue,
  providerName,
  validUntil,
}: {
  readonly code: string;
  readonly qrValue: string;
  readonly providerName: string | undefined;
  readonly validUntil: string | null;
}) {
  const t = useT('mobileOrders');
  const [showQr, setShowQr] = useState(false);
  const digits = codeDigits(code);
  return (
    <View
      testID="check-in-code"
      style={{ backgroundColor: color.bg.brand, borderRadius: radius.lg, paddingHorizontal: space[16], paddingVertical: space[20], gap: space[12], alignItems: 'center', alignSelf: 'stretch' }}>
      <AppText variant="labelM" color={color.text.onBrand} accessibilityRole="header">
        {t('checkIn.title')}
      </AppText>
      {showQr ? (
        <QrCode value={qrValue} label={t('checkIn.qrLabel')} />
      ) : (
        <View accessible accessibilityLabel={t('checkIn.digitsLabel', { digits: digits.join(' ') })} style={{ flexDirection: 'row', gap: space[8] }}>
          {digits.map((digit, index) => (
            <View
              key={index}
              style={{
                minWidth: componentSize.codeDigitWidth,
                height: componentSize.codeDigitHeight,
                paddingHorizontal: space[8],
                borderRadius: radius.md,
                backgroundColor: color.bg.surface,
                alignItems: 'center',
                justifyContent: 'center',
              }}>
              <AppText variant="display" color={color.text.brand}>
                {digit}
              </AppText>
            </View>
          ))}
        </View>
      )}
      <AppText variant="bodyS" color={color.text.onBrand} align="center">
        {providerName === undefined ? t('checkIn.showNoName') : t('checkIn.show', { name: providerName })}
      </AppText>
      {validUntil !== null && (
        <AppText variant="caption" color={color.text.onBrand} align="center">
          {t('checkIn.validUntil', { time: validUntil })}
        </AppText>
      )}
      <Pressable
        accessibilityRole="button"
        onPress={() => setShowQr((value) => !value)}
        testID="check-in-toggle"
        style={{ minHeight: size.touchMin, flexDirection: 'row', alignItems: 'center', gap: space[4], paddingHorizontal: space[12] }}>
        <Icon name="qr" tint={color.icon.onBrand} />
        <AppText variant="labelM" color={color.text.onBrand}>
          {showQr ? t('checkIn.showDigits') : t('checkIn.showQr')}
        </AppText>
      </Pressable>
    </View>
  );
}

/**
 * One rating row (Figma "Rating row", 30:2952): the aspect's name above five stars, a radio
 * group of 48 px targets. A chosen star is drawn in the accent colour, the others in the strong
 * border colour, and each says its number of stars and whether it is chosen.
 */
export function StarInput({
  label,
  value,
  onChange,
  testID,
}: {
  readonly label: string;
  readonly value: number | undefined;
  readonly onChange: (score: number) => void;
  readonly testID: string;
}) {
  const t = useT('mobileOrders');
  return (
    <View style={{ gap: space[4], alignSelf: 'stretch' }}>
      <AppText variant="labelL">{label}</AppText>
      <View accessibilityRole="radiogroup" accessibilityLabel={t('rate.groupLabel', { aspect: label })} style={{ flexDirection: 'row' }}>
        {[1, 2, 3, 4, 5].map((score) => {
          const filled = value !== undefined && score <= value;
          return (
            <Pressable
              key={score}
              accessibilityRole="radio"
              accessibilityLabel={t('rate.star', { score })}
              accessibilityState={{ checked: value === score, selected: value === score }}
              onPress={() => onChange(score)}
              testID={`${testID}-${score}`}
              style={{ width: size.touchMin, height: size.touchMin, alignItems: 'center', justifyContent: 'center' }}>
              <Icon name="star" tint={filled ? color.icon.accent : color.border.strong} />
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
