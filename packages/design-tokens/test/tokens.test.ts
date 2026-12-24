import { describe, expect, expectTypeOf, it } from 'vitest';

import {
  type ColorGroup,
  colorAliases,
  color,
  cssColorVariable,
  designWidth,
  elevation,
  figmaColorName,
  fontFamily,
  fontStack,
  nativeTextStyle,
  palette,
  paletteEntries,
  radius,
  semanticColorEntries,
  shadow,
  size,
  space,
  textStyle,
  toNativeTextStyle,
  toWebTextStyle,
} from '../src/index';
import {
  figmaColors,
  figmaEffectStyles,
  figmaPrimitives,
  figmaSpacing,
  figmaTextPairs,
  figmaTextStyles,
} from './figma-export';

// WCAG 2.2 relative luminance and contrast ratio (https://www.w3.org/TR/WCAG22/#dfn-contrast-ratio).
function luminance(hex: string): number {
  const channels = [1, 3, 5].map((start) => Number.parseInt(hex.slice(start, start + 2), 16) / 255);
  const [r, g, b] = channels.map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)) as [
    number,
    number,
    number,
  ];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const [light, dark] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (light + 0.05) / (dark + 0.05);
}

function camel(name: string): string {
  return name.replace(/-([a-z0-9])/g, (_, letter: string) => letter.toUpperCase());
}

/** `text/on-brand` -> the hex of `color.text.onBrand`. */
function semantic(path: string): string {
  const [group, name] = path.split('/') as [ColorGroup, string];
  const value = (color[group] as Record<string, string | undefined>)[camel(name)];
  if (value === undefined) {
    throw new Error(`No semantic colour ${path}`);
  }
  return value;
}

const weightOf: Record<string, string> = { Regular: '400', SemiBold: '600', Bold: '700' };

describe('primitive colours', () => {
  it('match the Figma Primitives collection, name for name', () => {
    expect(paletteEntries().map(([name, hex]) => [name, hex])).toEqual(
      figmaPrimitives.map(([name, hex]) => [name, hex]),
    );
  });

  it('use upper-case six-digit hex', () => {
    for (const [, hex] of paletteEntries()) {
      expect(hex).toMatch(/^#[0-9A-F]{6}$/);
    }
  });
});

describe('semantic colours', () => {
  it('alias the primitives Figma aliases, with Figma names and code syntax', () => {
    expect(
      semanticColorEntries().map(({ group, name, alias }) => [
        figmaColorName(group, name),
        alias,
        `var(${cssColorVariable(group, name)})`,
      ]),
    ).toEqual(figmaColors.map((row) => [...row]));
  });

  it('resolve to the hex value of their primitive', () => {
    const primitives = new Map(figmaPrimitives.map(([name, hex]) => [name, hex]));
    for (const [figmaName, alias] of figmaColors) {
      expect(semantic(figmaName.replace(/^color\//, '')), figmaName).toBe(primitives.get(alias));
    }
  });

  it('keep the deprecated color.primary as text/brand', () => {
    expect(color.primary).toBe(color.text.brand);
    expect(color.primary).toBe(palette.teal[700]);
  });

  it('has one group per Figma group and nothing else', () => {
    expect(Object.keys(colorAliases)).toEqual(['bg', 'text', 'border', 'icon']);
  });
});

describe('contrast (WCAG 2.2 AA)', () => {
  // Pairs the Figma file uses whose text fails 4.5:1. All are 12 to 17 px, so the large-text
  // threshold (3:1) does not apply. Reported to design (see README.md, "Known gaps"); when
  // the file fixes one, it moves to the passing pairs and this list must shrink.
  const knownGaps = [
    'text/tertiary on bg/canvas',
    'text/tertiary on bg/subtle',
    'text/tertiary on bg/disabled',
    'text/success on bg/success-subtle',
    'text/warning on bg/warning-subtle',
  ];

  const pairs = figmaTextPairs.map(([fg, bg]) => ({ label: `${fg} on ${bg}`, fg: semantic(fg), bg: semantic(bg) }));

  it.each(pairs.filter(({ label }) => !knownGaps.includes(label)))(
    '$label meets 4.5:1 for body text',
    ({ fg, bg }) => {
      expect(contrast(fg, bg)).toBeGreaterThanOrEqual(4.5);
    },
  );

  it('fails AA only for the known gaps', () => {
    const failing = pairs.filter(({ fg, bg }) => contrast(fg, bg) < 4.5).map(({ label }) => label);
    expect(failing.sort()).toEqual([...knownGaps].sort());
  });

  it.each(['canvas', 'surface'])('every text colour but disabled and tertiary meets 4.5:1 on bg/%s', (bg) => {
    for (const name of Object.keys(color.text)) {
      if (name === 'disabled' || name === 'tertiary' || name === 'onBrand') continue;
      expect(contrast(color.text[name as keyof typeof color.text], color.bg[bg as 'canvas' | 'surface']), name)
        .toBeGreaterThanOrEqual(4.5);
    }
  });

  it('text/tertiary meets 4.5:1 on bg/surface', () => {
    expect(contrast(color.text.tertiary, color.bg.surface)).toBeGreaterThanOrEqual(4.5);
  });

  it.each(['canvas', 'surface'])('the focus ring meets 3:1 on bg/%s (WCAG 1.4.11 non-text contrast)', (bg) => {
    expect(contrast(color.border.focus, color.bg[bg as 'canvas' | 'surface'])).toBeGreaterThanOrEqual(3);
  });

  it.each(['primary', 'secondary', 'brand', 'accent', 'success', 'warning', 'danger'] as const)(
    'icon/%s meets 3:1 on bg/canvas and bg/surface (non-text contrast)',
    (name) => {
      expect(contrast(color.icon[name], color.bg.canvas)).toBeGreaterThanOrEqual(3);
      expect(contrast(color.icon[name], color.bg.surface)).toBeGreaterThanOrEqual(3);
    },
  );
});

describe('spacing, radius and size', () => {
  it('match the Figma Spacing collection', () => {
    const ours = [
      ...Object.entries(space).map(([name, value]) => [`space/${name}`, value, `var(--space-${name})`]),
      ...Object.entries(radius).map(([name, value]) => [`radius/${name}`, value, `var(--radius-${name})`]),
      ...Object.entries(size).map(([name, value]) => {
        const kebab = name.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`);
        return [`size/${kebab}`, value, `var(--size-${kebab})`];
      }),
    ];
    expect(ours).toEqual(figmaSpacing.map((row) => [...row]));
  });

  it('key each space by its value, in increasing order', () => {
    const entries = Object.entries(space);
    for (const [name, value] of entries) {
      expect(value).toBe(Number(name));
    }
    const values = entries.map(([, value]) => value);
    expect(values).toEqual([...values].sort((a, b) => a - b));
    expect(new Set(values).size).toBe(values.length);
  });

  it('has increasing radii', () => {
    const values = Object.values(radius);
    expect(values).toEqual([...values].sort((a, b) => a - b));
  });

  it('keeps touch targets at 48', () => {
    expect(size.touchMin).toBe(48);
  });

  it('records the Handoff frame widths', () => {
    expect(designWidth).toEqual({
      mobile: 360,
      mobileIos: 393,
      webDesktop: 1440,
      webTablet: 1024,
      webMobile: 390,
      admin: 1440,
    });
  });
});

describe('typography', () => {
  const ours = Object.values(textStyle).flatMap((styles) => Object.values(styles));

  it('has the 26 Figma text styles', () => {
    expect(ours.map((s) => s.figmaName).sort()).toEqual(figmaTextStyles.map(([name]) => name).sort());
  });

  it.each(figmaTextStyles.map((row) => ({ name: row[0], row })))('$name matches Figma', ({ row }) => {
    const [name, family, weight, fontSize, lineHeightPercent, letterSpacingPercent, textCase] = row;
    const style = ours.find((s) => s.figmaName === name);
    expect(style).toBeDefined();
    expect(style?.fontFamily).toBe(family);
    expect(style?.fontWeight).toBe(weightOf[weight]);
    expect(style?.fontSize).toBe(fontSize);
    expect(style?.lineHeightRatio).toBeCloseTo(lineHeightPercent / 100, 6);
    expect(style?.letterSpacingEm).toBeCloseTo(letterSpacingPercent / 100, 6);
    expect(style?.textTransform).toBe(textCase === 'UPPER' ? 'uppercase' : undefined);
  });

  it('gives every Ethiopic twin the Latin size and weight and a taller line height', () => {
    for (const [name, ethiopic] of Object.entries(textStyle.ethiopic)) {
      const latin = textStyle.latin[name as keyof typeof textStyle.latin];
      expect(ethiopic.fontSize, name).toBe(latin.fontSize);
      expect(ethiopic.fontWeight, name).toBe(latin.fontWeight);
      expect(ethiopic.lineHeightRatio, name).toBeGreaterThan(latin.lineHeightRatio);
    }
  });

  it('never sets body text below 13 px', () => {
    for (const styles of Object.values(textStyle)) {
      for (const [name, style] of Object.entries(styles)) {
        if (name.startsWith('body')) expect(style.fontSize, name).toBeGreaterThanOrEqual(13);
      }
    }
  });

  it('names Figtree and Menbere and puts each first in its web stack', () => {
    expect(fontFamily).toEqual({ latin: 'Figtree', ethiopic: 'Menbere' });
    expect(fontStack.latin.startsWith('"Figtree"')).toBe(true);
    expect(fontStack.ethiopic.startsWith('"Menbere", "Noto Sans Ethiopic"')).toBe(true);
  });

  it('converts for React Native with pixel line height and letter spacing', () => {
    expect(toNativeTextStyle(textStyle.latin.display)).toEqual({
      fontFamily: 'Figtree',
      fontWeight: '700',
      fontSize: 32,
      lineHeight: 38.4,
      letterSpacing: -0.32,
    });
    expect(toNativeTextStyle(textStyle.latin.titleS).lineHeight).toBe(22.95);
    expect(toNativeTextStyle(textStyle.latin.overline)).toMatchObject({ letterSpacing: 0.96, textTransform: 'uppercase' });
  });

  it('leaves out fontWeight when the family is resolved per weight', () => {
    const native = toNativeTextStyle(textStyle.ethiopic.titleM, (family, weight) => `${family}_${weight}`);
    expect(native).toEqual({ fontFamily: 'Menbere_600', fontSize: 20, lineHeight: 29, letterSpacing: 0 });
    expect('fontWeight' in native).toBe(false);
  });

  it('has every style ready for React Native', () => {
    expect(nativeTextStyle.latin.bodyL).toEqual({
      fontFamily: 'Figtree',
      fontWeight: '400',
      fontSize: 16,
      lineHeight: 24,
      letterSpacing: 0,
    });
    expect(nativeTextStyle.ethiopic.bodyL.lineHeight).toBe(25.6);
    expect(nativeTextStyle.latin.overline.textTransform).toBe('uppercase');
    for (const script of ['latin', 'ethiopic'] as const) {
      for (const [name, style] of Object.entries(textStyle[script])) {
        const native = (nativeTextStyle[script] as Record<string, unknown>)[name];
        expect(native, `${script}.${name}`).toEqual(toNativeTextStyle(style));
      }
    }
  });

  it('keeps the raw styles out of React Native line height and letter spacing (type-level)', () => {
    // The keys React Native reads as points. A raw style spread into an RN style must not
    // set them, or Body L would get a 1.5 pt line height and clip its glyphs.
    interface NativeLike {
      fontFamily?: string;
      fontWeight?: string;
      fontSize?: number;
      lineHeight?: number;
      letterSpacing?: number;
      textTransform?: string;
    }
    expectTypeOf(textStyle.latin.bodyL).not.toHaveProperty('lineHeight');
    expectTypeOf(textStyle.latin.bodyL).not.toHaveProperty('letterSpacing');
    // @ts-expect-error -- the ratio is lineHeightRatio, never lineHeight.
    expect(textStyle.latin.bodyL.lineHeight).toBeUndefined();
    const spread: NativeLike = { ...textStyle.latin.bodyL };
    expect(spread.lineHeight).toBeUndefined();
    expect(spread.letterSpacing).toBeUndefined();
    expectTypeOf(nativeTextStyle.latin.bodyL).toExtend<NativeLike>();
  });

  it('converts for the web with the font stack and em letter spacing', () => {
    expect(toWebTextStyle(textStyle.ethiopic.titleL)).toEqual({
      fontFamily: fontStack.ethiopic,
      fontWeight: '700',
      fontSize: '24px',
      lineHeight: 1.4,
      letterSpacing: '0em',
    });
    expect(toWebTextStyle(textStyle.latin.webDisplay).letterSpacing).toBe('-0.015em');
  });
});

describe('elevation', () => {
  it('matches the Figma effect styles', () => {
    expect(
      Object.values(elevation).map((e) => [
        e.figmaName,
        e.description,
        e.layers.map((l) => [l.offsetX, l.offsetY, l.blur, l.spread, l.opacity]),
      ]),
    ).toEqual(figmaEffectStyles.map(([name, description, layers]) => [name, description, layers.map((l) => [...l])]));
    for (const e of Object.values(elevation)) {
      for (const l of e.layers) expect(l.color).toBe('#1E2726');
    }
  });

  it('renders box-shadow strings', () => {
    expect(shadow.card).toBe('0px 1px 2px 0px rgba(30, 39, 38, 0.05), 0px 2px 6px 0px rgba(30, 39, 38, 0.06)');
    expect(shadow.overlay).toBe('0px 12px 32px 0px rgba(30, 39, 38, 0.14)');
  });
});
