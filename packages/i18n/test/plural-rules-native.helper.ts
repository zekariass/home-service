// Shared by the plural-rules-native-*.test.ts files. Each scenario runs in its own test file
// because Vitest isolates files, not tests: the polyfill in node_modules runs once per file.
export async function pluralsAfterNativePolyfill() {
  await import('../src/plural-rules.native');
  const { createTranslator } = await import('../src/index');
  return {
    amZero: new Intl.PluralRules('am').select(0),
    enZero: new Intl.PluralRules('en').select(0),
    amMessage: createTranslator('am', 'common')('visitCount', { count: 0 }),
    enMessage: createTranslator('en', 'common')('visitCount', { count: 0 }),
  };
}

/** Amharic counts 0 as "one"; English counts it as "other". */
export const correctPlurals = { amZero: 'one', enZero: 'other', amMessage: '0 ጉብኝት', enMessage: '0 visits' };
