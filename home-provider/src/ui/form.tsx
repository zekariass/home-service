// Form components of the Figma file (Components page) that sign-in and the job screens need:
// Phone input, OTP field and Chip, copied from the customer app (home-mobile/src/ui/form.tsx,
// P1.M1). Design tokens only; the label is always visible above a field, and an error is a 2 px
// danger border with an icon and a message, never colour alone.
import { color, radius, size, space } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n/provider';
import { useRef, useState, type ComponentRef } from 'react';
import { Pressable, TextInput, View } from 'react-native';

import { AppText, useTextStyle } from './app-text';
import { Icon } from './icon';
import { componentSize } from './metrics';

/** A field's helper or error line. The error carries an icon, so it is not told by colour alone. */
export function FieldMessage({ text, error = false, testID }: { readonly text: string; readonly error?: boolean; readonly testID?: string }) {
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[4] }} testID={testID}>
      {error && <Icon name="alertCircleSmall" tint={color.icon.danger} />}
      <AppText variant="bodyS" color={error ? color.text.danger : color.text.secondary} style={{ flex: 1 }} accessibilityLiveRegion={error ? 'polite' : undefined}>
        {text}
      </AppText>
    </View>
  );
}

function fieldBorder(focused: boolean, error: boolean) {
  return {
    borderWidth: focused || error ? componentSize.emphasisBorder : 1,
    borderColor: error ? color.border.danger : focused ? color.border.focus : color.border.strong,
  };
}

/**
 * Phone input (Figma "Phone input"): the market's country code, then the number. The country
 * code is shown, not chosen: the app serves one market (EXPO_PUBLIC_MARKET).
 */
export function PhoneInput({
  label,
  callingCode,
  callingCodeLabel,
  value,
  onChangeText,
  helper,
  error,
  onSubmit,
  testID,
}: {
  readonly label: string;
  readonly callingCode: string;
  readonly callingCodeLabel: string;
  readonly value: string;
  readonly onChangeText: (value: string) => void;
  readonly helper?: string;
  readonly error?: string;
  readonly onSubmit?: () => void;
  readonly testID?: string;
}) {
  const textStyle = useTextStyle('bodyL', 'latin');
  const [focused, setFocused] = useState(false);
  return (
    <View style={{ gap: space[8], alignSelf: 'stretch' }}>
      <AppText variant="labelM">{label}</AppText>
      <View
        style={{
          ...fieldBorder(focused, error !== undefined),
          minHeight: size.touchMin,
          borderRadius: radius.md,
          backgroundColor: color.bg.surface,
          flexDirection: 'row',
          alignItems: 'stretch',
          overflow: 'hidden',
        }}>
        <View
          accessible
          accessibilityLabel={callingCodeLabel}
          style={{ justifyContent: 'center', padding: space[12], borderRightWidth: 1, borderRightColor: color.border.default }}>
          <AppText variant="labelL" lang="en">
            {callingCode}
          </AppText>
        </View>
        <TextInput
          testID={testID}
          accessibilityLabel={label}
          accessibilityHint={error ?? helper}
          value={value}
          onChangeText={onChangeText}
          onFocus={() => setFocused(true)}
          onBlur={() => setFocused(false)}
          onSubmitEditing={onSubmit}
          keyboardType="phone-pad"
          autoComplete="tel"
          textContentType="telephoneNumber"
          maxLength={20}
          style={[textStyle, { flex: 1, color: color.text.primary, paddingHorizontal: space[16], paddingVertical: space[12] }]}
        />
      </View>
      {error !== undefined ? <FieldMessage text={error} error testID="phone-error" /> : helper !== undefined ? <FieldMessage text={helper} /> : null}
    </View>
  );
}

/**
 * OTP field (Figma "OTP field"): one cell per digit over a single input, so the phone's SMS
 * code autofill (Android sms-otp, iOS oneTimeCode) and paste fill every cell at once.
 */
export function OtpField({
  length,
  label,
  value,
  onChangeText,
  error = false,
  testID,
}: {
  readonly length: number;
  readonly label: string;
  readonly value: string;
  readonly onChangeText: (value: string) => void;
  readonly error?: boolean;
  readonly testID?: string;
}) {
  const input = useRef<ComponentRef<typeof TextInput>>(null);
  const [focused, setFocused] = useState(false);
  const digits = Array.from({ length }, (_, index) => value[index] ?? '');
  return (
    <Pressable onPress={() => input.current?.focus()} accessible={false} style={{ alignSelf: 'stretch' }}>
      <View style={{ flexDirection: 'row', gap: space[8] }} importantForAccessibility="no-hide-descendants" accessibilityElementsHidden>
        {digits.map((digit, index) => {
          const current = focused && index === Math.min(value.length, length - 1);
          return (
            <View
              key={index}
              style={{
                ...fieldBorder(current, error),
                width: componentSize.otpCellWidth,
                height: componentSize.otpCellHeight,
                borderRadius: radius.md,
                backgroundColor: color.bg.surface,
                alignItems: 'center',
                justifyContent: 'center',
              }}>
              <AppText variant="titleL" lang="en">
                {digit}
              </AppText>
            </View>
          );
        })}
      </View>
      <TextInput
        ref={input}
        testID={testID}
        accessibilityLabel={label}
        value={value}
        onChangeText={(text) => onChangeText(text.replace(/\D/g, '').slice(0, length))}
        onFocus={() => setFocused(true)}
        onBlur={() => setFocused(false)}
        keyboardType="number-pad"
        autoComplete="sms-otp"
        textContentType="oneTimeCode"
        maxLength={length}
        autoFocus
        caretHidden
        style={{ position: 'absolute', opacity: 0, width: 1, height: 1 }}
      />
    </Pressable>
  );
}

/** Chip: a quick single choice. Selected adds a check, so it is not told by colour alone. */
export function Chip({
  label,
  selected,
  onPress,
  lang,
  testID,
}: {
  readonly label: string;
  readonly selected: boolean;
  readonly onPress: () => void;
  readonly lang?: Locale;
  readonly testID?: string;
}) {
  return (
    <Pressable
      testID={testID}
      accessibilityRole="radio"
      accessibilityState={{ selected, checked: selected }}
      accessibilityLanguage={lang}
      onPress={onPress}
      hitSlop={(size.touchMin - componentSize.chipHeight) / 2}
      style={{
        minHeight: componentSize.chipHeight,
        paddingHorizontal: space[16],
        paddingVertical: space[8],
        borderRadius: radius.full,
        borderWidth: selected ? componentSize.secondaryBorder : 1,
        borderColor: selected ? color.border.brand : color.border.default,
        backgroundColor: selected ? color.bg.brandSubtle : color.bg.surface,
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[4],
      }}>
      {selected && <Icon name="checkSmall" tint={color.icon.brand} />}
      <AppText variant="labelM" lang={lang} color={selected ? color.text.brand : color.text.primary}>
        {label}
      </AppText>
    </Pressable>
  );
}
