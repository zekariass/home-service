// An engine whose own Intl.PluralRules only knows English would pick the wrong Amharic
// plural. The native polyfill must replace it, not keep it.
import { expect, it } from 'vitest';

import { correctPlurals, pluralsAfterNativePolyfill } from './plural-rules-native.helper';

// A correct English implementation (it passes the polyfill's own feature probe) that
// applies English rules to every locale, so Amharic 0 would wrongly be "other".
class EnglishOnlyPluralRules {
  readonly #fractionDigits: number;
  constructor(_locales?: string | string[], options?: { minimumFractionDigits?: number }) {
    this.#fractionDigits = options?.minimumFractionDigits ?? 0;
  }
  static supportedLocalesOf(locales: string | string[]): string[] {
    return ([] as string[]).concat(locales).filter((locale) => locale.startsWith('en'));
  }
  select(n: number): string {
    // "1.00" is plural in English: only a bare 1 is "one".
    return n === 1 && this.#fractionDigits === 0 ? 'one' : 'other';
  }
  resolvedOptions() {
    return { locale: 'en', pluralCategories: ['one', 'other'] };
  }
}

it('replaces an engine implementation that only knows English', async () => {
  Object.defineProperty(Intl, 'PluralRules', { value: EnglishOnlyPluralRules, configurable: true, writable: true });
  expect(new Intl.PluralRules('am').select(0)).toBe('other');

  expect(await pluralsAfterNativePolyfill()).toEqual(correctPlurals);
});
