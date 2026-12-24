// Typography: the Figma text styles `Latin/*` (Figtree) and `Ethiopic/*` (Menbere).
//
// Taken from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx, page Foundations) on
// 2026-12-24. Every Latin style has an Ethiopic twin at the same size and weight with a taller
// line height, except Overline (Ethiopic has no letter case: use Ethiopic Label S) and Amount
// (money amounts, which are digits). Body text is never below 13 px; 12 px is for labels and
// captions only.
//
// Amharic, Tigrinya and other Ethiopic-script text uses the `ethiopic` styles; English and
// Afaan Oromo (Latin script) use `latin` (Design §13.2).

/**
 * Font families, by script. The apps load these fonts; this package only names them. In
 * React Native, `fontFamily` must be the name the app loaded the font under (see
 * `toNativeTextStyle`).
 */
export const fontFamily = {
  /** Latin script: English, Afaan Oromo. */
  latin: 'Figtree',
  /** Ethiopic script: Amharic, Tigrinya. */
  ethiopic: 'Menbere',
} as const;

export type Script = keyof typeof fontFamily;

/**
 * CSS `font-family` stacks for the web: the token font, then fonts that cover the same
 * script if it has not loaded. Noto Sans Ethiopic is the Ethiopic font Design §13.2 names.
 */
export const fontStack = {
  latin: `"${fontFamily.latin}", system-ui, sans-serif`,
  ethiopic: `"${fontFamily.ethiopic}", "Noto Sans Ethiopic", "Nyala", "Kefa", "Abyssinica SIL", system-ui, sans-serif`,
} as const satisfies Record<Script, string>;

/** Figma's Regular, SemiBold and Bold. Strings, so React Native and CSS both accept them. */
export const fontWeight = {
  regular: '400',
  semibold: '600',
  bold: '700',
} as const;

export type FontWeight = (typeof fontWeight)[keyof typeof fontWeight];

/**
 * A text style as the design defines it. It is not a React Native or CSS style: line height
 * and letter spacing are relative to the font size, so they are named `lineHeightRatio` and
 * `letterSpacingEm` (React Native's `lineHeight` and `letterSpacing` are points). Use
 * `nativeTextStyle` / `toNativeTextStyle` or `toWebTextStyle`.
 */
export interface TextStyle {
  /** The Figma style name, for example `Latin/Title L`. */
  readonly figmaName: string;
  readonly fontFamily: string;
  readonly fontWeight: FontWeight;
  /** Pixels. */
  readonly fontSize: number;
  /** A multiple of the font size (Figma's percentage / 100), for example 1.5. */
  readonly lineHeightRatio: number;
  /** A fraction of the font size, that is em (Figma's percentage / 100), for example -0.01. */
  readonly letterSpacingEm: number;
  readonly textTransform?: 'uppercase';
}

function style(
  script: Script,
  name: string,
  weight: FontWeight,
  fontSize: number,
  lineHeightRatio: number,
  letterSpacingEm = 0,
): TextStyle {
  return {
    figmaName: `${script === 'latin' ? 'Latin' : 'Ethiopic'}/${name}`,
    fontFamily: fontFamily[script],
    fontWeight: weight,
    fontSize,
    lineHeightRatio,
    letterSpacingEm,
  };
}

const { regular, semibold, bold } = fontWeight;

/** The text styles, by script, in the order of the Figma file. */
export const textStyle = {
  latin: {
    display: style('latin', 'Display', bold, 32, 1.2, -0.01),
    titleL: style('latin', 'Title L', bold, 24, 1.25, -0.005),
    titleM: style('latin', 'Title M', semibold, 20, 1.3),
    titleS: style('latin', 'Title S', semibold, 17, 1.35),
    bodyL: style('latin', 'Body L', regular, 16, 1.5),
    bodyM: style('latin', 'Body M', regular, 15, 1.45),
    bodyS: style('latin', 'Body S', regular, 13, 1.45),
    labelL: style('latin', 'Label L', semibold, 16, 1.25),
    labelM: style('latin', 'Label M', semibold, 14, 1.3),
    labelS: style('latin', 'Label S', semibold, 12, 1.3),
    caption: style('latin', 'Caption', regular, 12, 1.35),
    /** Latin only: Ethiopic script has no letter case, so use `ethiopic.labelS`. */
    overline: { ...style('latin', 'Overline', bold, 12, 1.3, 0.08), textTransform: 'uppercase' },
    /** Money amounts. The amount and its format come from the backend (MoneyAmount). */
    amount: style('latin', 'Amount', bold, 22, 1.25),
    /** Website hero only (desktop). Mobile web uses `display`. */
    webDisplay: style('latin', 'Web Display', bold, 52, 1.16, -0.015),
  },
  ethiopic: {
    display: style('ethiopic', 'Display', bold, 32, 1.35),
    titleL: style('ethiopic', 'Title L', bold, 24, 1.4),
    titleM: style('ethiopic', 'Title M', semibold, 20, 1.45),
    titleS: style('ethiopic', 'Title S', semibold, 17, 1.5),
    bodyL: style('ethiopic', 'Body L', regular, 16, 1.6),
    bodyM: style('ethiopic', 'Body M', regular, 15, 1.55),
    bodyS: style('ethiopic', 'Body S', regular, 13, 1.55),
    labelL: style('ethiopic', 'Label L', semibold, 16, 1.4),
    labelM: style('ethiopic', 'Label M', semibold, 14, 1.4),
    labelS: style('ethiopic', 'Label S', semibold, 12, 1.4),
    caption: style('ethiopic', 'Caption', regular, 12, 1.45),
    /** Website hero only (desktop), Ethiopic twin. */
    webDisplay: style('ethiopic', 'Web Display', bold, 52, 1.35),
  },
} as const satisfies Record<Script, Record<string, TextStyle>>;

export type LatinTextStyleName = keyof typeof textStyle.latin;
export type EthiopicTextStyleName = keyof typeof textStyle.ethiopic;

/** A React Native text style: line height and letter spacing in points (pixels). */
export interface NativeTextStyle {
  fontFamily: string;
  /**
   * Left out when `toNativeTextStyle` is given a `resolveFamily`: a family loaded per weight
   * (such as `Figtree_700Bold`) already is that weight, and a `fontWeight` next to it can make
   * Android synthesise bold or fall back to the system font.
   */
  fontWeight?: FontWeight;
  fontSize: number;
  lineHeight: number;
  letterSpacing: number;
  textTransform?: 'uppercase';
}

function roundPx(value: number): number {
  return Math.round(value * 100) / 100;
}

/**
 * Converts a text style for React Native, where line height and letter spacing are points.
 *
 * Without `resolveFamily`, `fontFamily` is the family name (`Figtree`, `Menbere`) and
 * `fontWeight` picks the weight: use that when the app loads one family with every weight.
 * With `resolveFamily`, it maps the family and weight to the name the app loaded that weight
 * under (for example `(family, weight) => …` returning `Figtree_700Bold` with
 * @expo-google-fonts), and `fontWeight` is left out.
 */
export function toNativeTextStyle(
  textStyleValue: TextStyle,
  resolveFamily?: (family: string, weight: FontWeight) => string,
): NativeTextStyle {
  const native: NativeTextStyle = {
    fontFamily:
      resolveFamily === undefined
        ? textStyleValue.fontFamily
        : resolveFamily(textStyleValue.fontFamily, textStyleValue.fontWeight),
    fontSize: textStyleValue.fontSize,
    lineHeight: roundPx(textStyleValue.fontSize * textStyleValue.lineHeightRatio),
    letterSpacing: roundPx(textStyleValue.fontSize * textStyleValue.letterSpacingEm),
  };
  if (resolveFamily === undefined) {
    native.fontWeight = textStyleValue.fontWeight;
  }
  if (textStyleValue.textTransform !== undefined) {
    native.textTransform = textStyleValue.textTransform;
  }
  return native;
}

type NativeTextStyles = {
  readonly [S in Script]: { readonly [N in keyof (typeof textStyle)[S]]: NativeTextStyle };
};

function nativeStyles<S extends Script>(script: S): NativeTextStyles[S] {
  return Object.fromEntries(
    Object.entries(textStyle[script]).map(([name, value]: [string, TextStyle]) => [name, toNativeTextStyle(value)]),
  ) as NativeTextStyles[S];
}

/**
 * Every text style ready for React Native, with the family name and `fontWeight`, for
 * example `{ ...nativeTextStyle.ethiopic.bodyL, color: color.text.primary }`. If the app
 * loads one font per weight, use `toNativeTextStyle(textStyle.…, resolveFamily)` instead.
 */
export const nativeTextStyle: NativeTextStyles = {
  latin: nativeStyles('latin'),
  ethiopic: nativeStyles('ethiopic'),
};

/** A web text style, usable as a React `style` object. */
export interface WebTextStyle {
  fontFamily: string;
  fontWeight: FontWeight;
  fontSize: string;
  lineHeight: number;
  letterSpacing: string;
  textTransform?: 'uppercase';
}

function scriptOf(textStyleValue: TextStyle): Script {
  return textStyleValue.fontFamily === fontFamily.ethiopic ? 'ethiopic' : 'latin';
}

/** Converts a text style for the web: the font stack, px font size and em letter spacing. */
export function toWebTextStyle(textStyleValue: TextStyle): WebTextStyle {
  const web: WebTextStyle = {
    fontFamily: fontStack[scriptOf(textStyleValue)],
    fontWeight: textStyleValue.fontWeight,
    fontSize: `${textStyleValue.fontSize}px`,
    lineHeight: textStyleValue.lineHeightRatio,
    letterSpacing: `${textStyleValue.letterSpacingEm}em`,
  };
  if (textStyleValue.textTransform !== undefined) {
    web.textTransform = textStyleValue.textTransform;
  }
  return web;
}
