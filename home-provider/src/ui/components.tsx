// The design's components (Figma, Components page) that the skeleton needs, built from the
// design tokens only. Names follow the Figma components: Button, App bar, Banner, Empty state,
// Option card, plus the error state of the States page.
import { color, radius, size, space } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { AppText } from './app-text';
import { Icon, type IconName } from './icon';
import { componentSize } from './metrics';

/** Button, Large: 48 px minimum height (the touch target). Primary or Tertiary (text). */
export function Button({
  label,
  onPress,
  kind = 'primary',
  icon,
  disabled = false,
  fullWidth = false,
  testID,
}: {
  readonly label: string;
  readonly onPress: () => void;
  readonly kind?: 'primary' | 'tertiary';
  readonly icon?: IconName;
  readonly disabled?: boolean;
  readonly fullWidth?: boolean;
  readonly testID?: string;
}) {
  const primary = kind === 'primary';
  // Disabled changes the label colour too, never colour alone on the background.
  const labelColor = disabled ? color.text.disabled : primary ? color.text.onBrand : color.text.brand;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      testID={testID}
      style={({ pressed }) => ({
        minHeight: size.touchMin,
        paddingHorizontal: space[20],
        paddingVertical: space[12],
        borderRadius: radius.md,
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
            : undefined,
      })}>
      {icon !== undefined && <Icon name={icon} tint={labelColor} />}
      <AppText variant="labelL" color={labelColor} align="center">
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

/** App bar, Back type: back button and title, for screens pushed on the stack. */
export function BackAppBar({ title, backLabel, onBack }: { readonly title: string; readonly backLabel: string; readonly onBack: () => void }) {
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
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={backLabel}
        onPress={onBack}
        style={({ pressed }) => ({
          width: size.touchMin,
          height: size.touchMin,
          borderRadius: radius.full,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: pressed ? color.bg.subtle : undefined,
        })}>
        <Icon name="chevronLeft" tint={color.icon.primary} />
      </Pressable>
      <AppText variant="titleS" accessibilityRole="header" style={{ flex: 1 }}>
        {title}
      </AppText>
    </View>
  );
}

/** Banner: an inline message. Inverse tone is the offline banner; info tone explains. */
export function Banner({
  tone,
  icon,
  title,
  body,
}: {
  readonly tone: 'inverse' | 'info';
  readonly icon: IconName;
  readonly title: string;
  readonly body: string;
}) {
  const inverse = tone === 'inverse';
  return (
    <View
      accessibilityRole={inverse ? 'alert' : undefined}
      style={{
        flexDirection: 'row',
        alignItems: 'flex-start',
        gap: space[12],
        paddingHorizontal: space[16],
        paddingVertical: space[12],
        borderRadius: radius.md,
        backgroundColor: inverse ? color.bg.inverse : color.bg.infoSubtle,
        alignSelf: 'stretch',
      }}>
      <Icon name={icon} tint={inverse ? color.icon.onBrand : color.text.info} />
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="labelM" color={inverse ? color.text.onBrand : color.text.primary}>
          {title}
        </AppText>
        <AppText variant="bodyS" color={inverse ? color.text.onBrand : color.text.secondary}>
          {body}
        </AppText>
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
