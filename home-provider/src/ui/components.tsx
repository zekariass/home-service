// The design's components (Figma, Components page) that the app needs, built from the design
// tokens only. Names follow the Figma components: Button, App bar, Icon button, Banner, Empty
// state, Option card, Section header, Card, plus the error state of the States page. Button,
// App bar, Icon button and Banner are the customer app's versions (home-mobile, P1.M1).
import { color, radius, shadow, size, space } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n/provider';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { AppText } from './app-text';
import { Icon, type IconName } from './icon';
import { componentSize } from './metrics';

/**
 * Button. Large: 48 px minimum height (the touch target). Small: 36 px, with a 48 px hit area.
 * Primary (filled), Secondary (outlined) or Tertiary (text).
 */
export function Button({
  label,
  onPress,
  kind = 'primary',
  size: buttonSize = 'large',
  icon,
  disabled = false,
  fullWidth = false,
  accessibilityLabel,
  testID,
}: {
  readonly label: string;
  readonly onPress: () => void;
  readonly kind?: 'primary' | 'secondary' | 'tertiary';
  readonly size?: 'large' | 'small';
  readonly icon?: IconName;
  readonly disabled?: boolean;
  readonly fullWidth?: boolean;
  readonly accessibilityLabel?: string;
  readonly testID?: string;
}) {
  const primary = kind === 'primary';
  const secondary = kind === 'secondary';
  const small = buttonSize === 'small';
  // Disabled changes the label colour too, never colour alone on the background.
  const labelColor = disabled ? color.text.disabled : primary ? color.text.onBrand : color.text.brand;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled }}
      accessibilityLabel={accessibilityLabel}
      disabled={disabled}
      onPress={onPress}
      testID={testID}
      hitSlop={small ? (size.touchMin - componentSize.chipMinHeight) / 2 : undefined}
      style={({ pressed }) => ({
        minHeight: small ? componentSize.chipMinHeight : size.touchMin,
        paddingHorizontal: small ? space[16] : space[20],
        paddingVertical: small ? space[8] : space[12],
        borderRadius: radius.md,
        borderWidth: secondary ? componentSize.secondaryBorder : 0,
        borderColor: disabled ? color.border.default : color.border.brand,
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        gap: space[8],
        alignSelf: fullWidth ? 'stretch' : 'center',
        backgroundColor: primary
          ? disabled
            ? color.bg.disabled
            : pressed
              ? color.bg.brandPressed
              : color.bg.brand
          : pressed
            ? color.bg.brandSubtle
            : secondary
              ? color.bg.surface
              : undefined,
      })}>
      {icon !== undefined && <Icon name={icon} tint={labelColor} />}
      <AppText variant={small ? 'labelM' : 'labelL'} color={labelColor} align="center">
        {label}
      </AppText>
    </Pressable>
  );
}

/** App bar, Root type: a tab's title. */
export function RootAppBar({ title }: { readonly title: string }) {
  return (
    <View
      style={{
        height: componentSize.appBarHeight,
        paddingHorizontal: space[16],
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[8],
        backgroundColor: color.bg.canvas,
      }}>
      <AppText variant="titleL" accessibilityRole="header" style={{ flex: 1 }}>
        {title}
      </AppText>
    </View>
  );
}

/**
 * App bar, Back type: back button and title, for screens pushed on the stack. Flow screens
 * (sign-in, address) add the trailing close button, which leaves the whole flow.
 */
export function BackAppBar({
  title,
  backLabel,
  onBack,
  close,
}: {
  readonly title: string;
  readonly backLabel: string;
  readonly onBack: () => void;
  readonly close?: { readonly label: string; readonly onPress: () => void };
}) {
  return (
    <View
      style={{
        height: componentSize.appBarHeight,
        paddingHorizontal: space[4],
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[8],
        backgroundColor: color.bg.canvas,
      }}>
      <IconButton icon="chevronLeft" label={backLabel} onPress={onBack} />
      <AppText variant="titleS" accessibilityRole="header" style={{ flex: 1 }}>
        {title}
      </AppText>
      {close !== undefined && <IconButton icon="close" label={close.label} onPress={close.onPress} testID="app-bar-close" />}
    </View>
  );
}

/** Icon button: 48 x 48, icon only, always with an accessibility label (Figma "Icon button"). */
export function IconButton({
  icon,
  label,
  onPress,
  testID,
}: {
  readonly icon: IconName;
  readonly label: string;
  readonly onPress: () => void;
  readonly testID?: string;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      testID={testID}
      style={({ pressed }) => ({
        width: size.touchMin,
        height: size.touchMin,
        borderRadius: radius.full,
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: pressed ? color.bg.subtle : undefined,
      })}>
      <Icon name={icon} tint={color.icon.primary} />
    </Pressable>
  );
}

/** Banner: an inline message. Inverse tone is the offline banner; info explains; danger reports a failure. */
export function Banner({
  tone,
  icon,
  title,
  body,
  testID,
}: {
  readonly tone: 'inverse' | 'info' | 'danger';
  readonly icon: IconName;
  readonly title: string;
  readonly body?: string;
  readonly testID?: string;
}) {
  const inverse = tone === 'inverse';
  const danger = tone === 'danger';
  return (
    <View
      testID={testID}
      accessibilityRole={inverse || danger ? 'alert' : undefined}
      style={{
        flexDirection: 'row',
        alignItems: 'flex-start',
        gap: space[12],
        paddingHorizontal: space[16],
        paddingVertical: space[12],
        borderRadius: radius.md,
        backgroundColor: inverse ? color.bg.inverse : danger ? color.bg.dangerSubtle : color.bg.infoSubtle,
        alignSelf: 'stretch',
      }}>
      <Icon name={icon} tint={inverse ? color.icon.onBrand : danger ? color.icon.danger : color.text.info} />
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="labelM" color={inverse ? color.text.onBrand : color.text.primary}>
          {title}
        </AppText>
        {body !== undefined && (
          <AppText variant="bodyS" color={inverse ? color.text.onBrand : color.text.secondary}>
            {body}
          </AppText>
        )}
      </View>
    </View>
  );
}

/** Empty state: say what will appear. The design's next-step button comes with each feature. */
export function EmptyState({
  icon,
  iconScale,
  title,
  body,
  action,
}: {
  readonly icon: IconName;
  readonly iconScale?: number;
  readonly title: string;
  readonly body: string;
  readonly action?: ReactNode;
}) {
  return (
    <View style={{ alignItems: 'center', gap: space[12], padding: space[24], alignSelf: 'stretch' }}>
      <View
        style={{
          width: componentSize.emptyIllustration,
          height: componentSize.emptyIllustration,
          borderRadius: radius.full,
          backgroundColor: color.bg.brandSubtle,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <Icon name={icon} tint={color.icon.primary} scale={iconScale} />
      </View>
      <AppText variant="titleS" align="center" accessibilityRole="header">
        {title}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary} align="center">
        {body}
      </AppText>
      {action}
    </View>
  );
}

/** Error state (States page, "Error · could not load"): plain words, a retry, a reference. */
export function ErrorState({
  title,
  body,
  retryLabel,
  onRetry,
  reference,
}: {
  readonly title: string;
  readonly body: string;
  readonly retryLabel: string;
  readonly onRetry?: () => void;
  readonly reference?: string;
}) {
  return (
    <View style={{ flex: 1, gap: space[16], alignSelf: 'stretch' }}>
      <View style={{ flex: 1 }} />
      <View style={{ alignItems: 'center', gap: space[12], paddingVertical: space[8] }}>
        <View
          style={{
            width: componentSize.errorIllustration,
            height: componentSize.errorIllustration,
            borderRadius: radius.full,
            backgroundColor: color.bg.dangerSubtle,
            alignItems: 'center',
            justifyContent: 'center',
          }}>
          <Icon name="alertCircle" tint={color.icon.danger} />
        </View>
        <AppText variant="titleL" align="center" accessibilityRole="header">
          {title}
        </AppText>
        <AppText variant="bodyM" color={color.text.secondary} align="center">
          {body}
        </AppText>
      </View>
      {onRetry !== undefined && <Button label={retryLabel} icon="refresh" onPress={onRetry} fullWidth />}
      <View style={{ flex: 1 }} />
      {reference !== undefined && (
        <AppText variant="caption" color={color.text.secondary}>
          {reference}
        </AppText>
      )}
    </View>
  );
}

/** Option card: a big single-choice card, here the language switch. */
export function OptionCard({
  title,
  subtitle,
  selected,
  onPress,
  lang,
  icon,
}: {
  readonly title: string;
  readonly subtitle: string;
  readonly selected: boolean;
  readonly onPress: () => void;
  /** The card's own language, so "English" is set in Latin and "አማርኛ" in Ethiopic. */
  readonly lang: Locale;
  readonly icon: IconName;
}) {
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityState={{ selected, checked: selected }}
      accessibilityLanguage={lang}
      onPress={onPress}
      style={{
        flexDirection: 'row',
        alignItems: 'flex-start',
        gap: space[12],
        padding: space[16],
        borderRadius: radius.lg,
        borderWidth: selected ? 2 : 1,
        borderColor: selected ? color.border.brand : color.border.default,
        backgroundColor: selected ? color.bg.brandSubtle : color.bg.surface,
        alignSelf: 'stretch',
        minHeight: size.touchMin,
      }}>
      <View
        style={{
          width: componentSize.optionIconTile,
          height: componentSize.optionIconTile,
          borderRadius: radius.md,
          backgroundColor: selected ? color.bg.surface : color.bg.brandSubtle,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <Icon name={icon} tint={color.icon.brand} />
      </View>
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="titleS" lang={lang}>
          {title}
        </AppText>
        <AppText variant="bodyS" color={color.text.secondary} lang={lang}>
          {subtitle}
        </AppText>
      </View>
      {selected ? (
        <View
          style={{
            width: componentSize.radio,
            height: componentSize.radio,
            borderRadius: radius.full,
            backgroundColor: color.bg.brand,
            alignItems: 'center',
            justifyContent: 'center',
          }}>
          <Icon name="check" tint={color.icon.onBrand} />
        </View>
      ) : (
        <View
          style={{
            width: componentSize.radio,
            height: componentSize.radio,
            borderRadius: radius.full,
            borderWidth: 1.5,
            borderColor: color.border.strong,
            backgroundColor: color.bg.surface,
          }}
        />
      )}
    </Pressable>
  );
}

/** Sticky action bar at the bottom of a screen: where primary actions sit (Handoff, section 2). */
export function ActionBar({ children, bottomInset }: { readonly children: ReactNode; readonly bottomInset: number }) {
  return (
    <View
      style={{
        backgroundColor: color.bg.surface,
        borderTopWidth: 1,
        borderTopColor: color.border.default,
        padding: space[16],
        paddingBottom: space[16] + bottomInset,
        gap: space[8],
      }}>
      {children}
    </View>
  );
}

/** Section header: a list's title. */
export function SectionHeader({ title }: { readonly title: string }) {
  return (
    <AppText variant="titleS" accessibilityRole="header">
      {title}
    </AppText>
  );
}

/** Card: a bordered surface. */
export function Card({ children, tone = 'surface' }: { readonly children: ReactNode; readonly tone?: 'surface' | 'brand' }) {
  const brand = tone === 'brand';
  return (
    <View
      style={{
        backgroundColor: brand ? color.bg.brandSubtle : color.bg.surface,
        borderWidth: brand ? 0 : 1,
        borderColor: color.border.default,
        borderRadius: radius.lg,
        padding: space[16],
        gap: space[12],
        alignSelf: 'stretch',
      }}>
      {children}
    </View>
  );
}

const chipTones = {
  neutral: { background: color.bg.subtle, text: color.text.secondary, icon: color.icon.secondary },
  brand: { background: color.bg.brandSubtle, text: color.text.brand, icon: color.icon.brand },
  success: { background: color.bg.successSubtle, text: color.text.success, icon: color.icon.success },
  warning: { background: color.bg.warningSubtle, text: color.text.warning, icon: color.icon.warning },
  danger: { background: color.bg.dangerSubtle, text: color.text.danger, icon: color.icon.danger },
  info: { background: color.bg.infoSubtle, text: color.text.info, icon: color.text.info },
} as const;

/**
 * Status chip (Figma 12:188): the status of one record, in words, so never by colour alone.
 * Neutral = scheduled or saved, Brand = confirmed, Success = completed or accepted, Warning =
 * pending or awaiting (an offer's time to reply), Danger = failed or missed, Info = processing.
 */
export function StatusChip({
  label,
  tone,
  icon,
  accessibilityLabel,
  testID,
}: {
  readonly label: string;
  readonly tone: keyof typeof chipTones;
  readonly icon?: IconName;
  readonly accessibilityLabel?: string;
  readonly testID?: string;
}) {
  const colors = chipTones[tone];
  return (
    <View
      testID={testID}
      accessible
      accessibilityLabel={accessibilityLabel ?? label}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        alignSelf: 'flex-start',
        gap: space[4],
        paddingLeft: icon === undefined ? componentSize.chipEndPadding : space[8],
        paddingRight: componentSize.chipEndPadding,
        paddingVertical: space[4],
        borderRadius: radius.full,
        backgroundColor: colors.background,
      }}>
      {icon !== undefined && <Icon name={icon} tint={colors.icon} />}
      <AppText variant="labelS" color={colors.text}>
        {label}
      </AppText>
    </View>
  );
}

/** A detail line of a job card: an 18 px icon and the text (Figma "Job offer card", Detail). */
export function DetailRow({ icon, text, testID }: { readonly icon: IconName; readonly text: string; readonly testID?: string }) {
  return (
    <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[8], alignSelf: 'stretch' }} testID={testID}>
      <Icon name={icon} tint={color.icon.secondary} />
      <AppText variant="bodyM" style={{ flex: 1 }}>
        {text}
      </AppText>
    </View>
  );
}

/**
 * The earnings box of the job offer card: what the provider earns, as the API sent it. `amount`
 * is already formatted (src/format/money.ts); nothing here computes pay.
 */
export function EarningsBox({
  label,
  amount,
  note,
  children,
  testID,
}: {
  readonly label: string;
  readonly amount: string;
  readonly note?: string;
  readonly children?: ReactNode;
  readonly testID?: string;
}) {
  return (
    <View
      testID={testID}
      style={{ backgroundColor: color.bg.successSubtle, borderRadius: radius.md, padding: space[12], gap: space[8], alignSelf: 'stretch' }}>
      <View
        accessible
        accessibilityLabel={`${label} ${amount}${note === undefined ? '' : `, ${note}`}`}
        style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[8] }}>
        <View style={{ flexShrink: 1 }}>
          <AppText variant="caption" color={color.text.success}>
            {label}
          </AppText>
          <AppText variant="amount">{amount}</AppText>
        </View>
        {note !== undefined && (
          <AppText variant="caption" color={color.text.secondary} style={{ flexShrink: 1, textAlign: 'right' }}>
            {note}
          </AppText>
        )}
      </View>
      {children}
    </View>
  );
}

/** Job offer card's frame: a surface with the brand border (Figma 16:943). Pressable when `onPress` is given. */
export function OfferFrame({
  children,
  onPress,
  accessibilityLabel,
  testID,
}: {
  readonly children: ReactNode;
  readonly onPress?: () => void;
  readonly accessibilityLabel?: string;
  readonly testID?: string;
}) {
  const style = {
    backgroundColor: color.bg.surface,
    borderWidth: componentSize.secondaryBorder,
    borderColor: color.border.brand,
    borderRadius: radius.lg,
    padding: space[16],
    gap: space[12],
    alignSelf: 'stretch',
    boxShadow: shadow.card, // Elevation/1 Card
  } as const;
  if (onPress === undefined) {
    return (
      <View style={style} testID={testID}>
        {children}
      </View>
    );
  }
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      testID={testID}
      style={({ pressed }) => [style, { backgroundColor: pressed ? color.bg.brandSubtle : color.bg.surface, minHeight: size.touchMin }]}>
      {children}
    </Pressable>
  );
}
