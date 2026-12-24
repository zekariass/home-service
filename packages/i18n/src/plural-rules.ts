// Browsers and Node have Intl.PluralRules built in, so web bundles install nothing.
// React Native gets plural-rules.native.ts instead: Metro picks the `.native.ts` file for
// Android and iOS.
export {};
