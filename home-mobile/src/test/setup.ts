// Jest setup: native modules the app calls at start-up that jest-expo does not mock.
jest.mock('expo-splash-screen', () => ({
  preventAutoHideAsync: jest.fn(() => Promise.resolve(true)),
  hideAsync: jest.fn(() => Promise.resolve(true)),
}));

// Font files are not loaded in tests; the text styles are still applied.
jest.mock('expo-font', () => ({ ...jest.requireActual('expo-font'), useFonts: () => [true, null] }));

// The shell renders after an asynchronous start (fonts, language, session) and loads each
// route lazily; on a busy CI runner that takes longer than the 1 s default.
// eslint-disable-next-line @typescript-eslint/no-require-imports
require('@testing-library/react-native').configure({ asyncUtilTimeout: 10_000 });
