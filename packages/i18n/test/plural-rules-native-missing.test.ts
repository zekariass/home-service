// React Native's Hermes engine has no Intl.PluralRules. This test removes it, loads the
// native-only polyfill module the way Metro does on Android and iOS, and checks the plurals.
import { expect, it } from 'vitest';

import { correctPlurals, pluralsAfterNativePolyfill } from './plural-rules-native.helper';

it('installs Intl.PluralRules with Amharic and English data when the engine has none', async () => {
  Reflect.deleteProperty(Intl, 'PluralRules');
  expect(typeof Intl.PluralRules).toBe('undefined');

  expect(await pluralsAfterNativePolyfill()).toEqual(correctPlurals);
});
