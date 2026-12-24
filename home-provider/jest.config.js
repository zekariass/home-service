// Jest with the jest-expo preset (https://docs.expo.dev/develop/unit-testing/). Packages that
// ship untranspiled ESM or JSX must be transformed; @home-service/* are workspace links outside
// node_modules, so they are transformed anyway.
module.exports = {
  preset: 'jest-expo',
  transformIgnorePatterns: [
    'node_modules/(?!((jest-)?react-native|@react-native(-community)?)|expo(nent)?|@expo(nent)?/.*|@expo-google-fonts/.*|react-navigation|@react-navigation/.*|standard-navigation|intl-messageformat|@formatjs/.*)',
  ],
  setupFilesAfterEnv: ['<rootDir>/src/test/setup.ts'],
  testTimeout: 30_000,
  testPathIgnorePatterns: ['/node_modules/', '/dist/'],
};
