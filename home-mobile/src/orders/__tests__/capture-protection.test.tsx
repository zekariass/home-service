// Review of PR #85: two holders of the check-in capture protection never release each other.
// The mock keeps the library's rules (expo-screen-capture 58.0.6): capture is allowed again once
// no key is held, and the iOS app-switcher protection is one switch, on or off.
import { render } from '@testing-library/react-native';
import { Platform } from 'react-native';

import { CheckInCaptureProtection } from '../components';

const mockCapture = { keys: new Set<string>(), switcherProtected: false };
jest.mock('expo-screen-capture', () => {
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const { useEffect } = require('react') as typeof import('react');
  return {
    usePreventScreenCapture: (key = 'default') => {
      useEffect(() => {
        mockCapture.keys.add(key);
        return () => {
          mockCapture.keys.delete(key);
        };
      }, [key]);
    },
    enableAppSwitcherProtectionAsync: async () => {
      mockCapture.switcherProtected = true;
    },
    disableAppSwitcherProtectionAsync: async () => {
      mockCapture.switcherProtected = false;
    },
  };
});

async function callsDone() {
  for (let turn = 0; turn < 10; turn += 1) {
    await Promise.resolve();
  }
}

beforeEach(() => {
  mockCapture.keys.clear();
  mockCapture.switcherProtected = false;
  Platform.OS = 'ios';
});

describe('CheckInCaptureProtection', () => {
  it('stays on while one of two holders remains, and goes with the last', async () => {
    const first = await render(<CheckInCaptureProtection />);
    const second = await render(<CheckInCaptureProtection />);
    await callsDone();
    expect(mockCapture.keys.size).toBe(2);
    expect(mockCapture.switcherProtected).toBe(true);

    await second.unmount();
    await callsDone();
    expect(mockCapture.keys.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);

    await first.unmount();
    await callsDone();
    expect(mockCapture.keys.size).toBe(0);
    expect(mockCapture.switcherProtected).toBe(false);
  });

  it('leaves the app switcher alone on Android, where the capture block also blanks Recents', async () => {
    Platform.OS = 'android';
    const view = await render(<CheckInCaptureProtection />);
    await callsDone();
    expect(mockCapture.keys.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(false);
    await view.unmount();
  });
});
