import { color, textStyle, toNativeTextStyle, type NativeTextStyle, type Script } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n/provider';
import { createContext, useContext, type ReactNode } from 'react';
import { Text, type StyleProp, type TextProps, type TextStyle } from 'react-native';

import { useLocale } from '@/i18n/locale';

import { loadedFontName } from './fonts';

/**
 * The text styles. Amount (money, digits only) exists in Latin only and is used for both
 * scripts; Overline is Latin-only and not used yet.
 */
export type TextVariant =
  | 'amount'
  | 'display'
  | 'titleL'
  | 'titleM'
  | 'titleS'
  | 'bodyL'
  | 'bodyM'
  | 'bodyS'
  | 'labelL'
  | 'labelM'
  | 'labelS'
  | 'caption';

export function scriptOf(locale: Locale): Script {
  return locale === 'am' ? 'ethiopic' : 'latin';
}

function buildStyles(fontsLoaded: boolean): Record<Script, Record<TextVariant, NativeTextStyle>> {
  const variants: TextVariant[] = ['amount', 'display', 'titleL', 'titleM', 'titleS', 'bodyL', 'bodyM', 'bodyS', 'labelL', 'labelM', 'labelS', 'caption'];
  const build = (script: Script) =>
    Object.fromEntries(
      variants.map((variant) => {
        const source = variant === 'amount' ? textStyle.latin.amount : textStyle[script][variant];
        if (fontsLoaded) {
          return [variant, toNativeTextStyle(source, loadedFontName)];
        }
        // System font fallback: keep the size, line height and weight, drop the family.
        const { fontFamily: _unused, ...rest } = toNativeTextStyle(source);
        return [variant, rest as NativeTextStyle];
      }),
    ) as Record<TextVariant, NativeTextStyle>;
  return { latin: build('latin'), ethiopic: build('ethiopic') };
}

const loadedStyles = buildStyles(true);
const fallbackStyles = buildStyles(false);

/** Whether the token fonts loaded; false means the system font is used. */
export const FontsLoadedContext = createContext(true);

export function useTextStyle(variant: TextVariant, script: Script): NativeTextStyle {
  const fontsLoaded = useContext(FontsLoadedContext);
  return (fontsLoaded ? loadedStyles : fallbackStyles)[script][variant];
}

export interface AppTextProps extends Omit<TextProps, 'style'> {
  readonly variant: TextVariant;
  /** The language of this text when it is not the UI language, for example "English" on the language switch. */
  readonly lang?: Locale;
  readonly color?: string;
  readonly align?: 'left' | 'center';
  readonly style?: StyleProp<TextStyle>;
  readonly children: ReactNode;
}

/**
 * Text in a design-token style. The script follows the UI language unless `lang` says
 * otherwise, so Amharic is always set in the Ethiopic styles (taller line heights).
 */
export function AppText({ variant, lang, color: textColor = color.text.primary, align, style, ...props }: AppTextProps) {
  const { locale } = useLocale();
  const base = useTextStyle(variant, scriptOf(lang ?? locale));
  return <Text {...props} style={[base, { color: textColor, textAlign: align }, style]} />;
}
