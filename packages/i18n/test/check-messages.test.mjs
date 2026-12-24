import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { afterEach, describe, expect, it } from 'vitest';

import { locales } from '../src/index';
import { catalogFor } from '../scripts/catalog.mjs';
import { checkMessages, fingerprint, LOCALES, markReviewed } from '../scripts/check-messages.mjs';

const packageRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const roots = [];

/**
 * Writes a catalogue: { 'en/common.json': {...}, 'needs-review/am/common.json': [...] }.
 * Unless the test gives an Amharic file's review status, every key in it is marked
 * needs-review. src/catalog.ts is generated unless the test writes its own.
 */
function catalogue(files) {
  const root = mkdtempSync(join(tmpdir(), 'i18n-check-'));
  roots.push(root);
  const all = { ...files };
  for (const [file, content] of Object.entries(files)) {
    const amFile = /^am\/(\w+)\.json$/.exec(file);
    if (amFile && typeof content === 'object' && !all[`needs-review/${file}`] && !all[`reviewed/${file}`]) {
      all[`needs-review/${file}`] = Object.keys(content);
    }
  }
  for (const [file, content] of Object.entries(all)) {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), typeof content === 'string' ? content : JSON.stringify(content));
  }
  if (!('src/catalog.ts' in files)) {
    mkdirSync(join(root, 'src'), { recursive: true });
    writeFileSync(join(root, 'src/catalog.ts'), catalogFor(root));
  }
  return root;
}

afterEach(() => {
  for (const root of roots.splice(0)) {
    rmSync(root, { recursive: true, force: true });
  }
});

const en = { hello: 'Hello', visits: '{count, plural, one {# visit} other {# visits}}' };
const am = { hello: 'ሰላም', visits: '{count, plural, one {# ጉብኝት} other {# ጉብኝቶች}}' };

describe('checkMessages', () => {
  it('passes the real catalogue', () => {
    expect(checkMessages(packageRoot).errors).toEqual([]);
  });

  it('checks the same languages the package exports', () => {
    expect(LOCALES).toEqual([...locales]);
  });

  it('passes a complete catalogue and lists the keys marked needs-review', () => {
    const result = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': am,
        'needs-review/am/common.json': ['hello'],
        'reviewed/am/common.json': { visits: fingerprint(am.visits) },
      }),
    );
    expect(result.errors).toEqual([]);
    expect(result.needsReview).toEqual([{ locale: 'am', namespace: 'common', key: 'hello', message: 'ሰላም' }]);
  });

  it('fails when an Amharic message is neither marked needs-review nor reviewed', () => {
    const { errors } = checkMessages(
      catalogue({ 'en/common.json': en, 'am/common.json': am, 'needs-review/am/common.json': ['hello'] }),
    );
    expect(errors).toHaveLength(1);
    expect(errors[0]).toMatch(/^am\/common\.json "visits": no review status; add it to needs-review\/am\/common\.json/);
  });

  it('fails when a reviewed message was edited after its review', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': { ...am, hello: 'ሰላም!' },
        'reviewed/am/common.json': { hello: fingerprint('ሰላም'), visits: fingerprint(am.visits) },
      }),
    );
    expect(errors).toHaveLength(1);
    expect(errors[0]).toMatch(/^am\/common\.json "hello": changed since a native speaker reviewed it/);
  });

  it('fails when a key is both needs-review and reviewed', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': am,
        'needs-review/am/common.json': ['hello', 'visits'],
        'reviewed/am/common.json': { hello: fingerprint(am.hello) },
      }),
    );
    expect(errors).toEqual([
      'am/common.json "hello": listed in both needs-review/am/common.json and reviewed/am/common.json; keep one',
    ]);
  });

  it('fails when reviewed names a key that does not exist', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': am,
        'needs-review/am/common.json': ['hello', 'visits'],
        'reviewed/am/common.json': { gone: '0123456789abcdef' },
      }),
    );
    expect(errors).toEqual(['reviewed/am/common.json: key "gone" is not in am/common.json']);
  });

  it('marks keys reviewed with the fingerprint of the current message', () => {
    const root = catalogue({ 'en/common.json': en, 'am/common.json': am });
    markReviewed(root, 'am/common', ['hello']);
    expect(JSON.parse(readFileSync(join(root, 'needs-review/am/common.json'), 'utf8'))).toEqual(['visits']);
    expect(JSON.parse(readFileSync(join(root, 'reviewed/am/common.json'), 'utf8'))).toEqual({
      hello: fingerprint('ሰላም'),
    });
    expect(checkMessages(root).errors).toEqual([]);

    markReviewed(root, 'am/common', ['visits']);
    expect(existsSync(join(root, 'needs-review/am/common.json'))).toBe(false);
    expect(checkMessages(root).needsReview).toEqual([]);
  });

  it('fails when src/catalog.ts does not match the message files', () => {
    const { errors } = checkMessages(
      catalogue({ 'en/common.json': en, 'am/common.json': am, 'src/catalog.ts': '// stale\n' }),
    );
    expect(errors).toEqual(['src/catalog.ts: out of date with the message files; run npm run i18n:generate']);
  });

  it('fails when Amharic is missing a key that English has', () => {
    const { errors } = checkMessages(catalogue({ 'en/common.json': en, 'am/common.json': { hello: 'ሰላም' } }));
    expect(errors).toEqual(['am/common.json: missing key "visits" that en/common.json has']);
  });

  it('fails when Amharic is missing a whole namespace', () => {
    const { errors } = checkMessages(
      catalogue({ 'en/common.json': en, 'en/checkout.json': { pay: 'Pay' }, 'am/common.json': am }),
    );
    expect(errors).toEqual(['am/checkout.json: missing; en/checkout.json has it']);
  });

  it('fails when Amharic has a key that English lacks', () => {
    const { errors } = checkMessages(
      catalogue({ 'en/common.json': en, 'am/common.json': { ...am, stale: 'ያረጀ' } }),
    );
    expect(errors).toEqual([
      'am/common.json: key "stale" is not in en/common.json; remove it or add it there',
    ]);
  });

  it('fails on invalid ICU syntax and on a plural without "other"', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': { hello: 'ሰላም {name', visits: '{count, plural, one {# ጉብኝት}}' },
      }),
    );
    expect(errors).toHaveLength(2);
    expect(errors[0]).toMatch(/^am\/common\.json "hello": invalid ICU message/);
    expect(errors[1]).toMatch(/^am\/common\.json "visits": invalid ICU message/);
  });

  it('fails when a translation drops or renames an argument', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': { ...am, visits: '{n, plural, one {# ጉብኝት} other {# ጉብኝቶች}}' },
      }),
    );
    expect(errors).toEqual(['am/common.json "visits": uses arguments {n} but English uses {count}']);
  });

  it('fails on a plural category the language does not have', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': { ...am, visits: '{count, plural, one {# ጉብኝት} few {# ጉብኝቶች} other {# ጉብኝቶች}}' },
      }),
    );
    expect(errors).toEqual([
      'am/common.json "visits": plural category "few" does not exist in "am" (it has one, other)',
    ]);
  });

  it('fails when needs-review names a key that does not exist', () => {
    const { errors } = checkMessages(
      catalogue({
        'en/common.json': en,
        'am/common.json': am,
        'needs-review/am/common.json': ['hello', 'visits', 'gone'],
      }),
    );
    expect(errors).toEqual(['needs-review/am/common.json: key "gone" is not in am/common.json']);
  });

  it('fails when a message file is not valid JSON', () => {
    const { errors } = checkMessages(catalogue({ 'en/common.json': en, 'am/common.json': '{ "hello": ' }));
    expect(errors).toHaveLength(1);
    expect(errors[0]).toMatch(/^am\/common\.json: not valid JSON/);
  });
});
