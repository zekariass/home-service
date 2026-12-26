// "An Amharic page renders without broken Ethiopic glyphs" (P1.W1): every character of the
// website's Amharic messages has a glyph in the fonts an Amharic page is set in, and every
// character of its English messages one in an English page's fonts (app/globals.css: Amharic is
// Menbere Ethiopic, then Menbere Latin; English is Figtree, then Menbere Ethiopic). A missing
// character would draw as an empty box or in a system font. The character maps are read from the
// very woff2 files next/font serves (app/fonts/, app/fonts.ts).
import { readFileSync } from "node:fs";
import { brotliDecompressSync } from "node:zlib";

import { describe, expect, it } from "vitest";

/** The files app/fonts.ts gives next/font/local, in its order: Figtree, Menbere Ethiopic, Menbere Latin. */
const fontsSource = readFileSync(new URL("../app/fonts.ts", import.meta.url), "utf8");
const [figtreeFile, menbereEthiopicFile, menbereLatinFile] = Array.from(fontsSource.matchAll(/src: "\.\/fonts\/([^"]+\.woff2)"/g), (match) => match[1]!);

/** The website's message namespaces (packages/i18n/<lang>/<namespace>.json). */
const NAMESPACES = ["websiteShell", "websiteSignIn", "websiteAccount", "calendar", "websiteRequests", "websiteOrders", "websitePayments", "websitePaymentLink"] as const;

function messagesOf(language: "en" | "am"): Record<string, string> {
  return Object.assign(
    {},
    ...NAMESPACES.map((namespace) => {
      const file = new URL(`../../packages/i18n/${language}/${namespace}.json`, import.meta.url);
      const messages = JSON.parse(readFileSync(file, "utf8")) as Record<string, string>;
      return Object.fromEntries(Object.entries(messages).map(([key, message]) => [`${namespace}:${key}`, message]));
    }),
  );
}

/**
 * The literal text of an ICU message: what it shows apart from its arguments' values, including
 * every branch of a plural or select ("#" is a number, set in the same font as digits).
 */
export function literalText(message: string): string {
  let index = 0;
  const text = (nested: boolean): string => {
    let out = "";
    while (index < message.length) {
      const char = message[index]!;
      if (char === "}" && nested) return out;
      if (char === "{") {
        index += 1;
        out += argument();
        continue;
      }
      if (char !== "#") out += char;
      index += 1;
    }
    return out;
  };
  const argument = (): string => {
    const header = /^\s*([^,}\s]+)\s*(?:,\s*([a-z]+)\s*)?/.exec(message.slice(index))!;
    index += header[0].length;
    const type = header[2];
    if (message[index] === "}") {
      index += 1;
      return "";
    }
    index += 1; // the comma after the type
    let out = "";
    if (type === "plural" || type === "select" || type === "selectordinal") {
      for (;;) {
        const selector = /^\s*([^\s{}]+)\s*/.exec(message.slice(index));
        if (selector === null) break;
        index += selector[0].length;
        if (message[index] !== "{") break;
        index += 1;
        out += text(true);
        index += 1; // the option's closing brace
      }
      index += /^\s*/.exec(message.slice(index))![0].length + 1; // the argument's closing brace
      return out;
    }
    // A number or date style: no text of its own.
    let depth = 1;
    while (index < message.length && depth > 0) {
      if (message[index] === "{") depth += 1;
      if (message[index] === "}") depth -= 1;
      index += 1;
    }
    return out;
  };
  return text(false);
}

/** The tables of a WOFF2 file, decompressed (W3C WOFF 2.0, sections 4 and 5). */
function woff2Tables(file: string): Map<string, Buffer> {
  const font = readFileSync(new URL(`../app/fonts/${file}`, import.meta.url));
  if (font.toString("latin1", 0, 4) !== "wOF2") throw new Error(`${file} is not a WOFF2 file`);
  const numTables = font.readUInt16BE(12);
  const compressedLength = font.readUInt32BE(20);
  const KNOWN = ["cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ", "fpgm", "glyf", "loca", "prep"];
  let offset = 48;
  const base128 = () => {
    let value = 0;
    for (let i = 0; i < 5; i++) {
      const byte = font[offset++]!;
      value = value * 128 + (byte & 0x7f);
      if ((byte & 0x80) === 0) return value;
    }
    throw new Error("bad UIntBase128");
  };
  const directory: { tag: string; length: number }[] = [];
  for (let i = 0; i < numTables; i++) {
    const flags = font[offset++]!;
    const tagIndex = flags & 0x3f;
    let tag: string;
    if (tagIndex === 63) {
      tag = font.toString("latin1", offset, offset + 4);
      offset += 4;
    } else {
      tag = KNOWN[tagIndex] ?? `#${tagIndex}`;
    }
    const version = flags >> 6;
    const origLength = base128();
    const transformed = tag === "glyf" || tag === "loca" ? version === 0 : version !== 0;
    const length = transformed ? base128() : origLength;
    directory.push({ tag, length });
  }
  const stream = brotliDecompressSync(font.subarray(offset, offset + compressedLength));
  const tables = new Map<string, Buffer>();
  let position = 0;
  for (const { tag, length } of directory) {
    tables.set(tag, stream.subarray(position, position + length));
    position += length;
  }
  return tables;
}

/** The code points a font maps to a glyph other than .notdef (cmap formats 4 and 12). */
function mappedCodePoints(file: string): Set<number> {
  const cmap = woff2Tables(file).get("cmap");
  if (cmap === undefined) throw new Error(`${file} has no cmap table`);
  const u16 = (at: number) => cmap.readUInt16BE(at);
  const u32 = (at: number) => cmap.readUInt32BE(at);
  const subtables = Array.from({ length: u16(2) }, (_, i) => ({ platform: u16(4 + i * 8), encoding: u16(6 + i * 8), offset: u32(8 + i * 8) }));
  const pick =
    subtables.find((table) => table.platform === 3 && table.encoding === 10) ??
    subtables.find((table) => table.platform === 3 && table.encoding === 1) ??
    subtables.find((table) => table.platform === 0);
  if (pick === undefined) throw new Error(`${file} has no Unicode cmap`);
  const points = new Set<number>();
  const format = u16(pick.offset);
  if (format === 12) {
    const groups = u32(pick.offset + 12);
    for (let g = 0; g < groups; g++) {
      const group = pick.offset + 16 + g * 12;
      for (let c = u32(group); c <= u32(group + 4); c++) points.add(c);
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
        let glyph: number;
        if (rangeOffset === 0) glyph = (c + delta) & 0xffff;
        else {
          const raw = u16(rangeOffsets + s * 2 + rangeOffset + (c - start) * 2);
          glyph = raw === 0 ? 0 : (raw + delta) & 0xffff;
        }
        if (glyph !== 0) points.add(c);
      }
    }
  } else {
    throw new Error(`${file}: unsupported cmap format ${format}`);
  }
  return points;
}

const menbereEthiopic = mappedCodePoints(menbereEthiopicFile!);
const menbereLatin = mappedCodePoints(menbereLatinFile!);
const figtree = mappedCodePoints(figtreeFile!);

/** Characters of the messages that none of the fonts has. */
function missing(messages: Readonly<Record<string, string>>, fonts: readonly Set<number>[]): string[] {
  const gaps: string[] = [];
  for (const [key, message] of Object.entries(messages)) {
    for (const char of Array.from(literalText(message))) {
      if (/\s/u.test(char)) continue;
      const code = char.codePointAt(0)!;
      if (!fonts.some((font) => font.has(code))) gaps.push(`${key}: "${char}" (U+${code.toString(16).toUpperCase().padStart(4, "0")})`);
    }
  }
  return gaps;
}

describe("the bundled fonts cover every character the website shows", () => {
  it("reads the three files app/fonts.ts serves", () => {
    expect([figtreeFile, menbereEthiopicFile, menbereLatinFile]).toEqual([
      "figtree-latin-variable.woff2",
      "menbere-ethiopic-variable.woff2",
      "menbere-latin-variable.woff2",
    ]);
  });

  it("reads real character maps (Menbere Ethiopic has ሀ, Figtree has A but not ሀ)", () => {
    expect(menbereEthiopic.has(0x1200)).toBe(true);
    expect(figtree.has(0x0041)).toBe(true);
    expect(figtree.has(0x1200)).toBe(false);
    expect(menbereLatin.has(0x0030)).toBe(true);
  });

  it("extracts the text of plural and select messages", () => {
    expect(literalText("{count, plural, =0 {No saved addresses yet} one {# saved address} other {# saved addresses}}")).toBe(
      "No saved addresses yet saved address saved addresses",
    );
    expect(literalText("Hello, {name}")).toBe("Hello, ");
  });

  it("reports a character the fonts lack (so the checks below can fail)", () => {
    expect(missing({ "x:y": "ሀ \u{1F600}" }, [menbereEthiopic, menbereLatin])).toEqual(['x:y: "\u{1F600}" (U+1F600)']);
  });

  it("an Amharic page has a glyph for every character of the Amharic messages", () => {
    const amharic = messagesOf("am");
    expect(Object.keys(amharic).length).toBeGreaterThan(100);
    expect(missing(amharic, [menbereEthiopic, menbereLatin])).toEqual([]);
  });

  it("an English page has a glyph for every character of the English messages", () => {
    expect(missing(messagesOf("en"), [figtree, menbereEthiopic])).toEqual([]);
  });

  it("loads fonts only from the website's own files, never from Google at run time", () => {
    expect(fontsSource).not.toContain("next/font/google");
    expect(fontsSource).toContain("next/font/local");
  });
});
