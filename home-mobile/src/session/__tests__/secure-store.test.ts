// The options every secure-storage call passes (mutation M11 of the PR #65 review survived
// without this): iOS Keychain items readable only while the phone is unlocked, and never
// restored onto another device.
import * as SecureStore from 'expo-secure-store';

import { deviceSecureStore } from '@/session/secure-store';

jest.mock('expo-secure-store', () => ({
  getItemAsync: jest.fn(async () => null),
  setItemAsync: jest.fn(async () => undefined),
  deleteItemAsync: jest.fn(async () => undefined),
  // Distinct stand-ins for the native constants, so a swap to another accessibility is caught.
  AFTER_FIRST_UNLOCK: 'mock-after-first-unlock',
  AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY: 'mock-after-first-unlock-this-device-only',
  ALWAYS: 'mock-always',
  WHEN_UNLOCKED: 'mock-when-unlocked',
  WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'mock-when-unlocked-this-device-only',
  WHEN_PASSCODE_SET_THIS_DEVICE_ONLY: 'mock-when-passcode-set-this-device-only',
}));

const expected = { keychainAccessible: 'mock-when-unlocked-this-device-only' };

describe('deviceSecureStore', () => {
  it('reads, writes and deletes with WHEN_UNLOCKED_THIS_DEVICE_ONLY, and nothing else', async () => {
    await deviceSecureStore.get('fake-key');
    await deviceSecureStore.set('fake-key', 'fake-value');
    await deviceSecureStore.delete('fake-key');

    expect(SecureStore.getItemAsync).toHaveBeenCalledWith('fake-key', expected);
    expect(SecureStore.setItemAsync).toHaveBeenCalledWith('fake-key', 'fake-value', expected);
    expect(SecureStore.deleteItemAsync).toHaveBeenCalledWith('fake-key', expected);
  });
});
