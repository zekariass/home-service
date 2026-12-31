// The design's components (Figma, Components page) that the app shell needs, built from the
// design tokens only. Names follow the Figma components: Button, App bar, Banner, Empty state,
// Option card, Market chip, Category tile, Section header, plus the error state and loading
// skeleton of the States page. The same set as the provider app's (home-provider/src/ui), with
// the customer's additions.
import { color, radius, size, space } from '@home-service/design-tokens';
import { createTranslator, type Locale, type Translator } from '@home-service/i18n/mobile';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { useLocale } from '@/i18n/locale';

import { AppText } from './app-text';
import { Icon, type IconName } from './icon';
import { SKELETON_OPACITY, componentSize } from './metrics';

/** For labels written in a given language, whatever the UI language is. */
const SHELL_TEXT: Readonly<Record<Locale, Translator<'mobileShell'>>> = {
  en: createTranslator('en', 'mobileShell'),
  am: createTranslator('am', 'mobileShell'),
};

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
  secondaryAction,
}: {
  readonly title: string;
  readonly body: string;
  readonly retryLabel: string;
  readonly onRetry?: () => void;
  readonly reference?: string;
  /** A second, tertiary action under the retry, for example "Contact support" (P1.M4). */
  readonly secondaryAction?: ReactNode;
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
      {onRetry !== undefined && <Button label={retryLabel} icon="refresh" onPress={onRetry} fullWidth testID="retry" />}
      {secondaryAction}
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
  testID,
}: {
  readonly title: string;
  readonly subtitle?: string;
  readonly selected: boolean;
  readonly onPress: () => void;
  /** The card's own language, so "English" is set in Latin and "አማርኛ" in Ethiopic. Defaults to the UI language. */
  readonly lang?: Locale;
  readonly icon: IconName;
  readonly testID?: string;
}) {
  const { locale } = useLocale();
  // One translated message, never a concatenation: the separator differs by language (Amharic ፣),
  // and follows the card's own language.
  const label = subtitle === undefined ? title : SHELL_TEXT[lang ?? locale]('a11y.titleWithSubtitle', { title, subtitle });
  return (
    <Pressable
      testID={testID}
      accessibilityRole="radio"
      accessibilityState={{ selected, checked: selected }}
      accessibilityLanguage={lang}
      accessibilityLabel={label}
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
        {subtitle !== undefined && (
          <AppText variant="bodyS" color={color.text.secondary} lang={lang}>
            {subtitle}
          </AppText>
        )}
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

/** Market chip: the city and currency the catalogue is for. Switching it rebuilds the catalogue (Design §13.1). */
export function MarketChip({
  label,
  hint,
  onPress,
  fullWidth = false,
}: {
  readonly label: string;
  readonly hint: string;
  readonly onPress: () => void;
  readonly fullWidth?: boolean;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityHint={hint}
      onPress={onPress}
      testID="market-chip"
      hitSlop={(size.touchMin - componentSize.chipMinHeight) / 2}
      style={({ pressed }) => ({
        minHeight: componentSize.chipMinHeight,
        paddingHorizontal: space[12],
        paddingVertical: space[8],
        borderRadius: radius.full,
        borderWidth: 1,
        borderColor: color.border.default,
        backgroundColor: pressed ? color.bg.subtle : color.bg.surface,
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[4],
        alignSelf: fullWidth ? 'stretch' : 'flex-start',
      })}>
      <Icon name="pin" tint={color.icon.brand} />
      <AppText variant="labelM" numberOfLines={1} style={{ flexShrink: 1 }}>
        {label}
      </AppText>
      <Icon name="chevronDown" tint={color.icon.secondary} />
    </Pressable>
  );
}

/** Section header: a list's title. The "See all" action comes with the catalogue screens (P1.M2). */
export function SectionHeader({ title }: { readonly title: string }) {
  return (
    <AppText variant="titleS" accessibilityRole="header">
      {title}
    </AppText>
  );
}

/** Category tile: one catalogue category, its name from the API. Categories are data, not fixed enums. */
export function CategoryTile({ name, icon, testID }: { readonly name: string; readonly icon: IconName; readonly testID?: string }) {
  return (
    <View testID={testID} style={{ width: componentSize.categoryTileWidth, alignItems: 'center', gap: space[8] }}>
      <View
        style={{
          width: componentSize.categoryIconTile,
          height: componentSize.categoryIconTile,
          borderRadius: radius.lg,
          backgroundColor: color.bg.brandSubtle,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <Icon name={icon} tint={color.icon.primary} />
      </View>
      <AppText variant="labelS" align="center">
        {name}
      </AppText>
    </View>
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

/** One placeholder bar of a loading skeleton (States, "Loading skeleton · home"). */
export function Skeleton({ height, width, circle = false }: { readonly height: number; readonly width?: number | `${number}%`; readonly circle?: boolean }) {
  return (
    <View
      style={{
        height,
        width: circle ? height : (width ?? '100%'),
        borderRadius: circle ? radius.full : componentSize.skeletonRadius,
        backgroundColor: color.bg.disabled,
        opacity: SKELETON_OPACITY,
      }}
    />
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
 * Neutral = scheduled or draft, Brand = confirmed or active, Success = paid or completed,
 * Warning = due or awaiting, Danger = failed, overdue or missed, Info = processing. The same as
 * the provider app's (home-provider/src/ui/components.tsx).
 */
export function StatusChip({
  label,
  tone,
  icon,
  testID,
}: {
  readonly label: string;
  readonly tone: keyof typeof chipTones;
  readonly icon?: IconName;
  readonly testID?: string;
}) {
  const colors = chipTones[tone];
  return (
    <View
      testID={testID}
      accessible
      accessibilityLabel={label}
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
