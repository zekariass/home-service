// Primitive colours: the Figma variable collection "Primitives" (mode "Value").
//
// Taken from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx, page Foundations) on
// 2026-12-24. Figma names them `<family>/<shade>`, for example `teal/700`, with the web code
// syntax `var(--hs-teal-700)`. Apps should use the semantic colours in ./color.ts, which
// alias these; the primitives are exported for illustration and for the rare case the
// design itself uses a raw shade.

export const palette = {
  teal: {
    50: '#EEF6F5',
    100: '#E3F0EE',
    200: '#B2D7D2',
    300: '#82BBB4',
    400: '#4F9B93',
    500: '#2A7F78',
    600: '#166963',
    700: '#0F5C5A',
    800: '#0B4746',
    900: '#083434',
  },
  clay: {
    50: '#FCF1EC',
    100: '#F8E7DE',
    300: '#E59A7A',
    500: '#C8613B',
    700: '#A04A28',
    800: '#7E3A20',
  },
  sand: {
    0: '#FFFFFF',
    50: '#F8F6F2',
    100: '#F1EDE6',
    200: '#E6E1D8',
    300: '#CFC8BC',
  },
  stone: {
    400: '#8A9492',
    500: '#6B7674',
    600: '#5A6664',
    700: '#3E4948',
    900: '#1E2726',
  },
  green: {
    100: '#E2F1E7',
    600: '#2F7A4E',
    800: '#1F5536',
  },
  amber: {
    100: '#FBEFD9',
    400: '#E0A841',
    600: '#9A6412',
  },
  red: {
    100: '#FBE5E3',
    600: '#B3261E',
    700: '#8F1D17',
  },
  blue: {
    100: '#E4EEFB',
    600: '#2B5FAD',
  },
} as const;

export type Palette = typeof palette;
export type PaletteFamily = keyof Palette;

/** A primitive by its Figma name, for example `'teal/700'`. */
export type PaletteRef = {
  [F in PaletteFamily]: `${F}/${keyof Palette[F] & number}`;
}[PaletteFamily];

/** The hex value of a primitive, given its Figma name. */
export function resolvePaletteRef(ref: PaletteRef): string {
  const [family, shade] = ref.split('/') as [PaletteFamily, string];
  const shades: Readonly<Record<string, string>> = palette[family];
  const value = shades[shade];
  if (value === undefined) {
    throw new Error(`Unknown primitive colour ${ref}`);
  }
  return value;
}

/**
 * Every primitive as `[figmaName, hex]`, in the order of the Figma collection. (JavaScript
 * orders integer keys ascending, which is also the collection's order.)
 */
export function paletteEntries(): [PaletteRef, string][] {
  return Object.entries(palette).flatMap(([family, shades]) =>
    Object.entries(shades).map(([shade, hex]): [PaletteRef, string] => [`${family}/${shade}` as PaletteRef, hex]),
  );
}
