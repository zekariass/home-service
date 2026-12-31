// Form and list components of the Figma file (Components page) that sign-in and the account
// screens need: Text field, Phone input, OTP field, Checkbox, Chip, Switch, List item, Avatar
// and a list picker. Design tokens only; the label is always visible above a field, and an
// error is a 2 px danger border with an icon and a message, never colour alone.
import { color, radius, size, space } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n/mobile';
import { useRef, useState, type ComponentRef, type ReactNode } from 'react';
import { Modal, Pressable, ScrollView, Switch, TextInput, View, type KeyboardTypeOptions, type TextInputProps } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useLocale } from '@/i18n/locale';

import { AppText, scriptOf, useTextStyle } from './app-text';
import { BackAppBar } from './components';
import { Icon, type IconName } from './icon';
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

/** Text field: label above, a single line (or several), helper or error below. */
export function TextField({
  label,
  value,
  onChangeText,
  helper,
  error,
  icon,
  placeholder,
  keyboardType,
  maxLength,
  multiline = false,
  autoComplete,
  editable = true,
  testID,
}: {
  readonly label: string;
  readonly value: string;
  readonly onChangeText?: (value: string) => void;
  readonly helper?: string;
  readonly error?: string;
  readonly icon?: IconName;
  readonly placeholder?: string;
  readonly keyboardType?: KeyboardTypeOptions;
  readonly maxLength?: number;
  readonly multiline?: boolean;
  readonly autoComplete?: TextInputProps['autoComplete'];
  readonly editable?: boolean;
  readonly testID?: string;
}) {
  const { locale } = useLocale();
  const textStyle = useTextStyle('bodyL', scriptOf(locale));
  const [focused, setFocused] = useState(false);
  return (
    <View style={{ gap: space[8], alignSelf: 'stretch' }}>
      <AppText variant="labelM">{label}</AppText>
      <View
        style={{
          ...fieldBorder(focused, error !== undefined),
          minHeight: size.touchMin,
          borderRadius: radius.md,
          backgroundColor: editable ? color.bg.surface : color.bg.subtle,
          paddingHorizontal: space[16],
          flexDirection: 'row',
          alignItems: 'center',
          gap: space[12],
        }}>
        {icon !== undefined && <Icon name={icon} tint={color.icon.secondary} />}
        <TextInput
          testID={testID}
          accessibilityLabel={label}
          accessibilityHint={error ?? helper}
          value={value}
          onChangeText={onChangeText}
          onFocus={() => setFocused(true)}
          onBlur={() => setFocused(false)}
          placeholder={placeholder}
          placeholderTextColor={color.text.tertiary}
          keyboardType={keyboardType}
          maxLength={maxLength}
          multiline={multiline}
          autoComplete={autoComplete}
          editable={editable}
          style={[textStyle, { flex: 1, color: color.text.primary, paddingVertical: space[12] }]}
        />
      </View>
      {error !== undefined ? <FieldMessage text={error} error /> : helper !== undefined ? <FieldMessage text={helper} /> : null}
    </View>
  );
}

/**
 * Phone input (Figma "Phone input"): the market's country code, then the number. The country
 * code is shown, not chosen: a number from another market signs in to that market (customer.yaml Q9).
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

/** Checkbox: 24 px box inside a 48 px touch row, with its text label. */
export function CheckboxRow({
  label,
  checked,
  onChange,
  testID,
}: {
  readonly label: string;
  readonly checked: boolean;
  readonly onChange: (checked: boolean) => void;
  readonly testID?: string;
}) {
  return (
    <Pressable
      testID={testID}
      accessibilityRole="checkbox"
      accessibilityState={{ checked }}
      accessibilityLabel={label}
      onPress={() => onChange(!checked)}
      style={{ minHeight: size.touchMin, flexDirection: 'row', alignItems: 'center', gap: space[12], alignSelf: 'stretch' }}>
      <View
        style={{
          width: componentSize.checkbox,
          height: componentSize.checkbox,
          borderRadius: radius.sm,
          borderWidth: checked ? 0 : componentSize.secondaryBorder,
          borderColor: color.border.strong,
          backgroundColor: checked ? color.bg.brand : color.bg.surface,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        {checked && <Icon name="checkSmall" tint={color.icon.onBrand} />}
      </View>
      <AppText variant="bodyM" style={{ flex: 1 }}>
        {label}
      </AppText>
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

/** A setting with a switch (Figma "Switch"): for settings, never for commercial choices. */
export function SwitchRow({
  label,
  detail,
  value,
  onChange,
  testID,
}: {
  readonly label: string;
  readonly detail?: string;
  readonly value: boolean;
  readonly onChange: (value: boolean) => void;
  readonly testID?: string;
}) {
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[12], minHeight: size.touchMin }}>
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="bodyM">{label}</AppText>
        {detail !== undefined && (
          <AppText variant="bodyS" color={color.text.secondary}>
            {detail}
          </AppText>
        )}
      </View>
      <Switch
        testID={testID}
        accessibilityLabel={label}
        value={value}
        onValueChange={onChange}
        trackColor={{ true: color.bg.brand, false: color.bg.disabled }}
        thumbColor={color.bg.surface}
      />
    </View>
  );
}

/** List item: leading icon, title and subtitle, trailing chevron when it opens something. */
export function ListItem({
  icon,
  title,
  subtitle,
  onPress,
  accessibilityLabel,
  trailing,
  testID,
}: {
  readonly icon?: IconName;
  readonly title: string;
  readonly subtitle?: string;
  readonly onPress?: () => void;
  readonly accessibilityLabel?: string;
  readonly trailing?: ReactNode;
  readonly testID?: string;
}) {
  return (
    <Pressable
      testID={testID}
      accessibilityRole={onPress === undefined ? undefined : 'button'}
      accessibilityLabel={accessibilityLabel}
      disabled={onPress === undefined}
      onPress={onPress}
      style={({ pressed }) => ({
        minHeight: componentSize.listItemMinHeight,
        paddingHorizontal: space[16],
        paddingVertical: space[12],
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[12],
        backgroundColor: pressed ? color.bg.subtle : color.bg.surface,
        borderBottomWidth: 1,
        borderBottomColor: color.border.default,
        alignSelf: 'stretch',
      })}>
      {icon !== undefined && <Icon name={icon} tint={color.icon.secondary} />}
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="bodyL">{title}</AppText>
        {subtitle !== undefined && (
          <AppText variant="bodyS" color={color.text.secondary}>
            {subtitle}
          </AppText>
        )}
      </View>
      {trailing}
      {onPress !== undefined && <Icon name="chevronRight" tint={color.icon.secondary} />}
    </Pressable>
  );
}

/** Avatar, Large: the initial of the first name, or the user icon without one. */
export function Avatar({ initial }: { readonly initial: string | undefined }) {
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{
        width: componentSize.avatarLarge,
        height: componentSize.avatarLarge,
        borderRadius: radius.full,
        backgroundColor: color.bg.accentSubtle,
        alignItems: 'center',
        justifyContent: 'center',
      }}>
      {initial === undefined ? (
        <Icon name="user" tint={color.icon.accent} />
      ) : (
        <AppText variant="titleM" color={color.text.accent}>
          {initial}
        </AppText>
      )}
    </View>
  );
}

/** A field that opens a full-screen list to choose from (city, sub-city). */
export function SelectField<T extends string>({
  label,
  value,
  placeholder,
  options,
  onChange,
  error,
  icon,
  disabled = false,
  closeLabel,
  testID,
}: {
  readonly label: string;
  readonly value: T | undefined;
  readonly placeholder: string;
  readonly options: readonly { readonly value: T; readonly label: string }[];
  readonly onChange: (value: T) => void;
  readonly error?: string;
  readonly icon?: IconName;
  readonly disabled?: boolean;
  readonly closeLabel: string;
  readonly testID?: string;
}) {
  const [open, setOpen] = useState(false);
  const insets = useSafeAreaInsets();
  const selected = options.find((option) => option.value === value);
  return (
    <View style={{ gap: space[8], alignSelf: 'stretch' }}>
      <AppText variant="labelM">{label}</AppText>
      <Pressable
        testID={testID}
        accessibilityRole="button"
        accessibilityLabel={label}
        accessibilityValue={{ text: selected?.label ?? placeholder }}
        accessibilityState={{ disabled }}
        disabled={disabled}
        onPress={() => setOpen(true)}
        style={{
          ...fieldBorder(false, error !== undefined),
          minHeight: size.touchMin,
          borderRadius: radius.md,
          backgroundColor: disabled ? color.bg.subtle : color.bg.surface,
          paddingHorizontal: space[16],
          paddingVertical: space[12],
          flexDirection: 'row',
          alignItems: 'center',
          gap: space[12],
        }}>
        {icon !== undefined && <Icon name={icon} tint={color.icon.secondary} />}
        <AppText variant="bodyL" color={selected === undefined ? color.text.tertiary : color.text.primary} style={{ flex: 1 }}>
          {selected?.label ?? placeholder}
        </AppText>
        <Icon name="chevronDown" tint={color.icon.secondary} />
      </Pressable>
      {error !== undefined && <FieldMessage text={error} error />}
      <Modal visible={open} animationType="slide" onRequestClose={() => setOpen(false)}>
        <View style={{ flex: 1, backgroundColor: color.bg.canvas, paddingTop: insets.top }}>
          <BackAppBar title={label} backLabel={closeLabel} onBack={() => setOpen(false)} />
          <ScrollView contentContainerStyle={{ paddingBottom: insets.bottom + space[16] }}>
            {options.map((option) => (
              <Pressable
                key={option.value}
                testID={`${testID ?? 'select'}-${option.value}`}
                accessibilityRole="radio"
                accessibilityState={{ selected: option.value === value, checked: option.value === value }}
                onPress={() => {
                  onChange(option.value);
                  setOpen(false);
                }}
                style={({ pressed }) => ({
                  minHeight: componentSize.listItemMinHeight,
                  paddingHorizontal: space[16],
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: space[12],
                  backgroundColor: pressed ? color.bg.subtle : color.bg.surface,
                  borderBottomWidth: 1,
                  borderBottomColor: color.border.default,
                })}>
                <AppText variant="bodyL" style={{ flex: 1 }}>
                  {option.label}
                </AppText>
                {option.value === value && <Icon name="checkSmall" tint={color.icon.brand} />}
              </Pressable>
            ))}
          </ScrollView>
        </View>
      </Modal>
    </View>
  );
}
