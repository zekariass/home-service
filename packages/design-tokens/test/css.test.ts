import { describe, expect, it } from 'vitest';

import {
  color,
  cssVariableEntries,
  cssVariables,
  fontStack,
  palette,
  radius,
  shadow,
  size,
  space,
  textStyle,
} from '../src/index';
import { figmaColors, figmaPrimitives, figmaSpacing } from './figma-export';
import { isGenerating, tokensCssExists } from './files.mjs';

const variables = new Map(cssVariableEntries());

/** Follows var() references to a final value, as a browser would. */
function resolve(property: string): string {
  const value = variables.get(property);
  if (value === undefined) throw new Error(`No ${property}`);
  const reference = /^var\((--[a-z0-9-]+)\)$/.exec(value);
  return reference?.[1] === undefined ? value : resolve(reference[1]);
}

function property(codeSyntax: string): string {
  return codeSyntax.replace(/^var\((.*)\)$/, '$1');
}

describe('CSS custom properties', () => {
  it('define every Figma variable under its web code syntax', () => {
    for (const [, , codeSyntax] of [...figmaPrimitives, ...figmaColors, ...figmaSpacing]) {
      expect(variables.has(property(codeSyntax)), codeSyntax).toBe(true);
    }
  });

  it('alias semantic colours to primitives with var(), as Figma does', () => {
    for (const [, alias, codeSyntax] of figmaColors) {
      expect(variables.get(property(codeSyntax))).toBe(`var(--hs-${alias.replace('/', '-')})`);
    }
  });

  it('resolve to the TypeScript values', () => {
    expect(resolve('--hs-teal-700')).toBe(palette.teal[700]);
    expect(resolve('--color-bg-canvas')).toBe(color.bg.canvas);
    expect(resolve('--color-text-on-brand')).toBe(color.text.onBrand);
    expect(resolve('--color-border-focus')).toBe(color.border.focus);
    for (const [name, value] of Object.entries(space)) {
      expect(resolve(`--space-${name}`)).toBe(`${value}px`);
    }
    expect(resolve('--radius-2xl')).toBe(`${radius['2xl']}px`);
    expect(resolve('--size-touch-min')).toBe(`${size.touchMin}px`);
    expect(resolve('--font-family-ethiopic')).toBe(fontStack.ethiopic);
    expect(resolve('--text-latin-title-l')).toBe(`700 24px/1.25 ${fontStack.latin}`);
    expect(resolve('--text-ethiopic-body-l')).toBe(`400 16px/1.6 ${fontStack.ethiopic}`);
    expect(resolve('--letter-spacing-latin-overline')).toBe('0.08em');
    expect(resolve('--elevation-raised')).toBe(shadow.raised);
    expect(resolve('--space-0')).toBe('0px');
    expect(resolve('--letter-spacing-latin-body-l')).toBe('0em');
  });

  it('has one font and one letter-spacing property per text style', () => {
    const count = Object.values(textStyle).reduce((sum, styles) => sum + Object.keys(styles).length, 0);
    expect([...variables.keys()].filter((p) => p.startsWith('--text-'))).toHaveLength(count);
    expect([...variables.keys()].filter((p) => p.startsWith('--letter-spacing-'))).toHaveLength(count);
  });

  it('never repeats a property', () => {
    expect(variables.size).toBe(cssVariableEntries().length);
  });

  it('match the checked-in tokens.css (run `npm run generate -w @home-service/design-tokens` to update it)', async () => {
    // vitest writes a missing file snapshot outside CI; only `npm run generate` may create it.
    if (!isGenerating()) {
      expect(tokensCssExists(), 'tokens.css is missing').toBe(true);
    }
    await expect(cssVariables()).toMatchFileSnapshot('../tokens.css');
  });
});
