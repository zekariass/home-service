// home-service design tokens, from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx,
// Direction A "Hearth"), taken on 2026-12-24. See README.md for how to update them.
//
// Lengths are unitless numbers: density-independent pixels in React Native, CSS pixels on the
// web. For the web, tokens.css (`@home-service/design-tokens/tokens.css`) has every token as
// a CSS custom property.

import { color, colorAliases, semanticColor } from './color';
import { designWidth, radius, size, space } from './dimension';
import { elevation, shadow } from './elevation';
import { palette } from './primitives';
import { fontFamily, fontStack, fontWeight, nativeTextStyle, textStyle } from './typography';

export {
  type ColorGroup,
  type SemanticColors,
  color,
  colorAliases,
  cssColorVariable,
  figmaColorName,
  semanticColor,
  semanticColorEntries,
} from './color';
export { cssFont, cssVariableEntries, cssVariables } from './css';
export { designWidth, radius, size, space } from './dimension';
export { type Elevation, type ElevationName, type ShadowLayer, boxShadow, elevation, shadow } from './elevation';
export {
  type Palette,
  type PaletteFamily,
  type PaletteRef,
  palette,
  paletteEntries,
  resolvePaletteRef,
} from './primitives';
export {
  type EthiopicTextStyleName,
  type FontWeight,
  type LatinTextStyleName,
  type NativeTextStyle,
  type Script,
  type TextStyle,
  type WebTextStyle,
  fontFamily,
  fontStack,
  fontWeight,
  nativeTextStyle,
  textStyle,
  toNativeTextStyle,
  toWebTextStyle,
} from './typography';

export const tokens = {
  palette,
  color,
  colorAliases,
  semanticColor,
  space,
  radius,
  size,
  designWidth,
  fontFamily,
  fontStack,
  fontWeight,
  textStyle,
  nativeTextStyle,
  elevation,
  shadow,
} as const;

export type Tokens = typeof tokens;
