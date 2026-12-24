import { describe, expect, it } from 'vitest';

import { color, fontFamily, fontStack, radius, spacing } from '../src/index';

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

describe('design tokens', () => {
  it.each([
    ['text', color.text, 'background', color.background],
    ['text', color.text, 'surface', color.surface],
    ['textMuted', color.textMuted, 'background', color.background],
    ['textMuted', color.textMuted, 'surface', color.surface],
    ['onPrimary', color.onPrimary, 'primary', color.primary],
    ['danger', color.danger, 'background', color.background],
    ['success', color.success, 'background', color.background],
  ])('%s on %s meets WCAG AA contrast for body text', (_fg, fg, _bg, bg) => {
    expect(contrast(fg, bg)).toBeGreaterThanOrEqual(4.5);
  });

  it('names an Ethiopic font and puts it first in the web stack', () => {
    expect(fontFamily.ethiopic).toBe('Noto Sans Ethiopic');
    expect(fontStack.ethiopic.startsWith(`"${fontFamily.ethiopic}"`)).toBe(true);
  });

  it('uses non-negative whole numbers for lengths', () => {
    for (const value of [...Object.values(spacing), ...Object.values(radius)]) {
      expect(Number.isInteger(value) && value >= 0).toBe(true);
    }
  });
});
