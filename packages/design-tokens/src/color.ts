// Semantic colours: the Figma variable collection "Color". Each one aliases a primitive.
//
// Taken from the approved Figma file (key o3uJHPhtwjYuePqhtAIzMx, page Foundations) on
// 2026-12-24. The collection has one mode, "Light"; the file defines no dark mode.
//
// Figma names them `color/<group>/<name>`, for example `color/bg/brand-pressed`, with the web
// code syntax `var(--color-bg-brand-pressed)`. Here the group is an object and the name is
// camelCase: `color.bg.brandPressed`. `figmaColorName` and `cssColorVariable` give the other
// two spellings.

import { type PaletteRef, resolvePaletteRef } from './primitives';

/** Which primitive each semantic colour aliases, in the order of the Figma collection. */
export const colorAliases = {
  bg: {
    canvas: 'sand/50',
    surface: 'sand/0',
    subtle: 'sand/100',
    disabled: 'sand/200',
    brand: 'teal/700',
    brandPressed: 'teal/800',
    brandSubtle: 'teal/100',
    accentSubtle: 'clay/100',
    successSubtle: 'green/100',
    warningSubtle: 'amber/100',
    dangerSubtle: 'red/100',
    infoSubtle: 'blue/100',
    danger: 'red/600',
    dangerPressed: 'red/700',
    inverse: 'stone/900',
  },
  text: {
    primary: 'stone/900',
    secondary: 'stone/600',
    tertiary: 'stone/500',
    disabled: 'stone/400',
    onBrand: 'sand/0',
    brand: 'teal/700',
    accent: 'clay/700',
    success: 'green/600',
    warning: 'amber/600',
    danger: 'red/600',
    info: 'blue/600',
  },
  border: {
    default: 'sand/200',
    strong: 'sand/300',
    brand: 'teal/700',
    focus: 'teal/500',
    danger: 'red/600',
  },
  icon: {
    primary: 'stone/900',
    secondary: 'stone/600',
    brand: 'teal/700',
    onBrand: 'sand/0',
    accent: 'clay/700',
    success: 'green/600',
    warning: 'amber/600',
    danger: 'red/600',
    disabled: 'stone/400',
  },
} as const satisfies Record<string, Record<string, PaletteRef>>;

type ColorAliases = typeof colorAliases;
export type ColorGroup = keyof ColorAliases;

/** Semantic colours as hex strings, grouped as in Figma. */
export type SemanticColors = { readonly [G in ColorGroup]: { readonly [N in keyof ColorAliases[G]]: string } };

function resolveGroup<G extends ColorGroup>(group: G): SemanticColors[G] {
  return Object.fromEntries(
    Object.entries(colorAliases[group]).map(([name, ref]) => [name, resolvePaletteRef(ref)]),
  ) as SemanticColors[G];
}

/** The Light mode, the only mode the Figma file defines. */
export const semanticColor: SemanticColors = {
  bg: resolveGroup('bg'),
  text: resolveGroup('text'),
  border: resolveGroup('border'),
  icon: resolveGroup('icon'),
};

/**
 * Semantic colours (Light mode). Use these, not `palette`: `color.text.primary`,
 * `color.bg.brand`, `color.border.focus`.
 */
export const color = {
  ...semanticColor,
  /**
   * @deprecated The placeholder token the starter screens use. It is `color.text.brand`
   * now; use that. It goes once the website and mobile app stop importing it.
   */
  primary: semanticColor.text.brand,
} as const;

function kebab(name: string): string {
  return name.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`);
}

/** The Figma variable name, for example `color/bg/brand-pressed`. */
export function figmaColorName(group: ColorGroup, name: string): string {
  return `color/${group}/${kebab(name)}`;
}

/** The CSS custom property, for example `--color-bg-brand-pressed` (Figma's web code syntax). */
export function cssColorVariable(group: ColorGroup, name: string): string {
  return `--color-${group}-${kebab(name)}`;
}

/** Every semantic colour as `{ group, name, alias, value }`, in the order of the Figma collection. */
export function semanticColorEntries(): { group: ColorGroup; name: string; alias: PaletteRef; value: string }[] {
  return (Object.keys(colorAliases) as ColorGroup[]).flatMap((group) =>
    Object.entries(colorAliases[group]).map(([name, alias]: [string, PaletteRef]) => ({
      group,
      name,
      alias,
      value: resolvePaletteRef(alias),
    })),
  );
}
