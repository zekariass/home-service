import { describe, expect, it } from 'vitest';

import { createTranslator, isLocale, locales } from '../src/index';

describe('createTranslator', () => {
  it('returns the English and the Amharic message for the same key', () => {
    expect(createTranslator('en', 'common')('welcome')).toBe('Welcome');
    expect(createTranslator('am', 'common')('welcome')).toBe('እንኳን ደህና መጡ');
  });

  it('applies English plural rules: only 1 is "one"', () => {
    const t = createTranslator('en', 'common');
    expect(t('visitCount', { count: 0 })).toBe('0 visits');
    expect(t('visitCount', { count: 1 })).toBe('1 visit');
    expect(t('visitCount', { count: 2 })).toBe('2 visits');
  });

  it('applies Amharic plural rules: 0 and 1 are both "one"', () => {
    const t = createTranslator('am', 'common');
    expect(t('visitCount', { count: 0 })).toBe('0 ጉብኝት');
    expect(t('visitCount', { count: 1 })).toBe('1 ጉብኝት');
    expect(t('visitCount', { count: 2 })).toBe('2 ጉብኝቶች');
  });

  it('fails loudly when a message argument is missing', () => {
    expect(() => createTranslator('en', 'common')('visitCount')).toThrow(/count/);
  });

  it('exposes its locale and namespace', () => {
    const t = createTranslator('am', 'common');
    expect(t.locale).toBe('am');
    expect(t.namespace).toBe('common');
  });
});

describe('isLocale', () => {
  it('accepts exactly the supported locales', () => {
    expect(locales).toEqual(['en', 'am']);
    expect(isLocale('am')).toBe(true);
    expect(isLocale('fr')).toBe(false);
    expect(isLocale(undefined)).toBe(false);
  });
});
