import { describe, expect, it } from 'vitest';

import * as admin from '../src/admin';
import { createTranslator, isLocale, locales } from '../src/index';
import * as mobile from '../src/mobile';
import * as provider from '../src/provider';
import * as website from '../src/website';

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

describe('app entries', () => {
  it("translate the app's own namespaces and the shared ones", () => {
    expect(admin.createTranslator('en', 'adminShell')('app.title')).toBe('Admin console');
    expect(website.createTranslator('en', 'websiteShell')('brand.name')).toBe('home-service');
    expect(mobile.createTranslator('en', 'mobileShell')('tabs.home')).toBe('Home');
    expect(provider.createTranslator('en', 'providerShell')('tabs.jobs')).toBe('Jobs');
    expect(website.createTranslator('am', 'common')('welcome')).toBe('እንኳን ደህና መጡ');
  });

  it("do not know another app's namespaces", () => {
    // @ts-expect-error: adminShell is not in the website's catalogue
    expect(() => website.createTranslator('en', 'adminShell')('app.title')).toThrow();
    // @ts-expect-error: the root entry has the shared namespaces only
    expect(() => createTranslator('en', 'websiteShell')('brand.name')).toThrow();
  });
});
