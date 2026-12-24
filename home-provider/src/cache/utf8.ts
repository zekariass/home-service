// UTF-8 encoding without TextEncoder/TextDecoder, which Hermes does not fully provide on
// every React Native version. Amharic (Ethiopic) is three bytes per character.

export function utf8Encode(text: string): Uint8Array {
  const bytes: number[] = [];
  for (const char of text) {
    const code = char.codePointAt(0) ?? 0;
    if (code < 0x80) {
      bytes.push(code);
    } else if (code < 0x800) {
      bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    } else if (code < 0x10000) {
      bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    } else {
      bytes.push(0xf0 | (code >> 18), 0x80 | ((code >> 12) & 0x3f), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    }
  }
  return Uint8Array.from(bytes);
}

export function utf8Decode(bytes: Uint8Array): string {
  let text = '';
  for (let i = 0; i < bytes.length; ) {
    const first = bytes[i];
    let code: number;
    let length: number;
    if (first < 0x80) {
      code = first;
      length = 1;
    } else if (first >= 0xf0) {
      code = first & 0x07;
      length = 4;
    } else if (first >= 0xe0) {
      code = first & 0x0f;
      length = 3;
    } else if (first >= 0xc0) {
      code = first & 0x1f;
      length = 2;
    } else {
      throw new Error('Invalid UTF-8');
    }
    if (i + length > bytes.length) {
      throw new Error('Invalid UTF-8');
    }
    for (let j = 1; j < length; j++) {
      const next = bytes[i + j];
      if ((next & 0xc0) !== 0x80) {
        throw new Error('Invalid UTF-8');
      }
      code = (code << 6) | (next & 0x3f);
    }
    text += String.fromCodePoint(code);
    i += length;
  }
  return text;
}
