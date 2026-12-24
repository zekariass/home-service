import { utf8Decode, utf8Encode } from '@/cache/utf8';

describe('utf8', () => {
  it.each(['', 'ASCII only', 'ሥራዎች · ጥዋት 2:00', 'Ünïcødé ✓ and an emoji 🧹'])('round-trips %j', (text) => {
    expect(utf8Decode(utf8Encode(text))).toBe(text);
  });

  it('encodes Ethiopic as three bytes per character', () => {
    // U+1225 ETHIOPIC SYLLABLE SZAA, U+122B ETHIOPIC SYLLABLE RAA
    expect(Array.from(utf8Encode('ሥራ ok'))).toEqual([0xe1, 0x88, 0xa5, 0xe1, 0x88, 0xab, 0x20, 0x6f, 0x6b]);
  });

  it('rejects malformed input', () => {
    expect(() => utf8Decode(Uint8Array.from([0xe1, 0x88]))).toThrow('Invalid UTF-8');
    expect(() => utf8Decode(Uint8Array.from([0x80]))).toThrow('Invalid UTF-8');
  });
});
