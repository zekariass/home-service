// "An Amharic screen renders without broken Ethiopic glyphs" (P1.M0): every character of the
// app's Amharic messages must have a glyph in the Menbere weights the app bundles (src/ui/fonts.ts),
// and every character of its English messages one in Figtree. A character missing from the font
// would draw as an empty box ("tofu") or in another font. The fonts' character maps are read from
// the very files Metro bundles.
/// <reference types="node" />
import fs from 'node:fs';
import path from 'node:path';

import { maskPhone } from '@/sign-in/phone';

/** The message files of the namespaces this app shows (packages/i18n/<lang>/<namespace>.json). */
const NAMESPACES = ['common', 'mobileShell', 'mobileSignIn', 'mobileAccount', 'mobileOrders', 'mobilePayments'] as const;
const MESSAGES_DIR = path.join(__dirname, '..', '..', '..', '..', 'packages', 'i18n');

function messagesOf(lang: 'en' | 'am'): Record<string, string> {
  return Object.assign(
    {},
    ...NAMESPACES.map((namespace) =>
      Object.fromEntries(
        Object.entries(JSON.parse(fs.readFileSync(path.join(MESSAGES_DIR, lang, `${namespace}.json`), 'utf8')) as Record<string, string>).map(
          ([key, message]) => [`${namespace}.${key}`, message],
        ),
      ),
    ),
  );
}

/** The code points a TrueType font maps to a glyph other than .notdef (cmap formats 4 and 12). */
function mappedCodePoints(file: string): Set<number> {
  const font = fs.readFileSync(file);
  const u16 = (offset: number) => font.readUInt16BE(offset);
  const u32 = (offset: number) => font.readUInt32BE(offset);
  let cmap = -1;
  for (let i = 0; i < u16(4); i++) {
    const record = 12 + i * 16;
    if (font.toString('latin1', record, record + 4) === 'cmap') {
      cmap = u32(record + 8);
    }
  }
  if (cmap < 0) {
    throw new Error(`${file} has no cmap table`);
  }
  const subtables = Array.from({ length: u16(cmap + 2) }, (_, i) => ({
    platform: u16(cmap + 4 + i * 8),
    encoding: u16(cmap + 6 + i * 8),
    offset: cmap + u32(cmap + 8 + i * 8),
  }));
  const pick =
    subtables.find((table) => table.platform === 3 && table.encoding === 10) ??
    subtables.find((table) => table.platform === 3 && table.encoding === 1) ??
    subtables.find((table) => table.platform === 0);
  if (pick === undefined) {
    throw new Error(`${file} has no Unicode cmap`);
  }
  const points = new Set<number>();
  const format = u16(pick.offset);
  if (format === 12) {
    const groups = u32(pick.offset + 12);
    for (let g = 0; g < groups; g++) {
      const group = pick.offset + 16 + g * 12;
      for (let c = u32(group); c <= u32(group + 4); c++) {
        points.add(c);
      }
    }
  } else if (format === 4) {
    const segments = u16(pick.offset + 6) / 2;
    const ends = pick.offset + 14;
    const starts = ends + segments * 2 + 2;
    const deltas = starts + segments * 2;
    const rangeOffsets = deltas + segments * 2;
    for (let s = 0; s < segments; s++) {
      const start = u16(starts + s * 2);
      const end = u16(ends + s * 2);
      const delta = u16(deltas + s * 2);
      const rangeOffset = u16(rangeOffsets + s * 2);
      for (let c = start; c <= end && c !== 0xffff; c++) {
        let glyph;
        if (rangeOffset === 0) {
          glyph = (c + delta) & 0xffff;
        } else {
          const raw = u16(rangeOffsets + s * 2 + rangeOffset + (c - start) * 2);
          glyph = raw === 0 ? 0 : (raw + delta) & 0xffff;
        }
        if (glyph !== 0) {
          points.add(c);
        }
      }
    }
  } else {
    throw new Error(`${file}: unsupported cmap format ${format}`);
  }
  return points;
}

const fontFile = (family: 'menbere' | 'figtree', name: string) =>
  require.resolve(`@expo-google-fonts/${family}/${name.split('_')[1]}/${name}.ttf`);

/** The weights src/ui/fonts.ts loads. */
const MENBERE = ['Menbere_400Regular', 'Menbere_600SemiBold', 'Menbere_700Bold'].map((name) => fontFile('menbere', name));
const FIGTREE = ['Figtree_400Regular', 'Figtree_600SemiBold', 'Figtree_700Bold'].map((name) => fontFile('figtree', name));

const ETHIOPIC = /[\u1200-\u139f\u2d80-\u2ddf\uab00-\uab2f]/u;

/** The characters a message shows, without its ICU placeholders (their values are checked where they come from). */
function shownCharacters(message: string): string[] {
  return Array.from(message.replace(/\{[^}]*\}/g, '')).filter((char) => !/\s/u.test(char));
}

function missing(messages: Readonly<Record<string, string>>, fonts: readonly string[], include: (message: string) => boolean) {
  const maps = fonts.map(mappedCodePoints);
  const gaps: string[] = [];
  for (const [key, message] of Object.entries(messages)) {
    if (!include(message)) {
      continue;
    }
    for (const char of shownCharacters(message)) {
      const code = char.codePointAt(0) ?? 0;
      maps.forEach((map, index) => {
        if (!map.has(code)) {
          gaps.push(`${key}: "${char}" (U+${code.toString(16).toUpperCase().padStart(4, '0')}) not in ${fonts[index].split(/[\\/]/).pop()}`);
        }
      });
    }
  }
  return gaps;
}

describe('bundled fonts cover every character the app shows', () => {
  it('reads real character maps (sanity check: Menbere has Ethiopic, Figtree does not)', () => {
    expect(mappedCodePoints(MENBERE[0]).has(0x1200)).toBe(true); // ሀ
    expect(mappedCodePoints(FIGTREE[0]).has(0x1200)).toBe(false);
    expect(mappedCodePoints(FIGTREE[0]).has(0x0041)).toBe(true); // A
  });

  it('Menbere has a glyph for every character of the Amharic messages, in every weight', () => {
    expect(missing(messagesOf('am'), MENBERE, () => true)).toEqual([]);
  });

  it('Figtree has a glyph for every character of the English messages that are set in Latin', () => {
    // Messages with Ethiopic text (the language names, "Language · ቋንቋ") are set in Menbere (lang="am").
    const english = messagesOf('en');
    expect(Object.keys(english).length).toBeGreaterThan(50);
    expect(missing(english, FIGTREE, (message) => !ETHIOPIC.test(message))).toEqual([]);
    expect(missing(english, MENBERE, (message) => ETHIOPIC.test(message))).toEqual([]);
  });

  it('the masked phone number (src/sign-in/phone.ts) has its mask and digits in both fonts', () => {
    // Alone it is set in Latin (lang="en"); inside an Amharic sentence ("Sent by SMS to …"), in Menbere.
    expect(missing({ maskedPhone: maskPhone('+251900000012') }, FIGTREE, () => true)).toEqual([]);
    expect(missing({ maskedPhone: maskPhone('+251900000012') }, MENBERE, () => true)).toEqual([]);
  });
});
