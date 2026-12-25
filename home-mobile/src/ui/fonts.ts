// The fonts of the design tokens (packages/design-tokens, "Fonts"): Menbere for Ethiopic script
// (Amharic, Tigrinya) and Figtree for Latin script, in the three weights the text styles use.
//
// Each weight is imported from its own sub-path, so only these six files are bundled: the
// package index would pull in every weight (Menbere is about 1.4 MB per weight).
//
// React Native has no font fallback stack. If a font fails to load, `useAppFonts` reports it
// and text falls back to the system font: on Android that is Noto Sans Ethiopic for Ethiopic
// script (the font Design §13.2 names) and Roboto for Latin.
import { Figtree_400Regular } from '@expo-google-fonts/figtree/400Regular';
import { Figtree_600SemiBold } from '@expo-google-fonts/figtree/600SemiBold';
import { Figtree_700Bold } from '@expo-google-fonts/figtree/700Bold';
import { Menbere_400Regular } from '@expo-google-fonts/menbere/400Regular';
import { Menbere_600SemiBold } from '@expo-google-fonts/menbere/600SemiBold';
import { Menbere_700Bold } from '@expo-google-fonts/menbere/700Bold';
import { fontFamily, fontWeight, type FontWeight } from '@home-service/design-tokens';

const weightSuffix: Record<FontWeight, string> = {
  [fontWeight.regular]: '400Regular',
  [fontWeight.semibold]: '600SemiBold',
  [fontWeight.bold]: '700Bold',
};

/** The name a family and weight is loaded under, for example `Menbere_600SemiBold`. */
export function loadedFontName(family: string, weight: FontWeight): string {
  return `${family}_${weightSuffix[weight]}`;
}

/** The map for `useFonts`: loaded name to font file. */
export const appFonts = {
  [loadedFontName(fontFamily.latin, fontWeight.regular)]: Figtree_400Regular,
  [loadedFontName(fontFamily.latin, fontWeight.semibold)]: Figtree_600SemiBold,
  [loadedFontName(fontFamily.latin, fontWeight.bold)]: Figtree_700Bold,
  [loadedFontName(fontFamily.ethiopic, fontWeight.regular)]: Menbere_400Regular,
  [loadedFontName(fontFamily.ethiopic, fontWeight.semibold)]: Menbere_600SemiBold,
  [loadedFontName(fontFamily.ethiopic, fontWeight.bold)]: Menbere_700Bold,
};
