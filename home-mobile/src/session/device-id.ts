// The device ID sent as `deviceId` with sign-in and every token refresh (identity.yaml,
// `DeviceId`: "A random identifier the app generates once per installation and keeps. The
// session is bound to it: refreshing from another device revokes the session").
//
// Why it is NOT the installation ID (installation.ts; follow-up of PR #65). The installation ID
// lives in the SQLite database, which an iOS iCloud or device backup restores onto a NEW iPhone.
// Two phones would then send the same ID: signing in on the second replaces the first one's
// session (the backend replaces an account's active session on the same device), and the
// binding no longer tells the two apart.
//
// So the device ID lives in secure storage only (secure-store.ts: the iOS Keychain with
// WHEN_UNLOCKED_THIS_DEVICE_ONLY, the Android Keystore), which no backup restores onto another
// device. A restored install finds the first-run marker but no device ID, and makes a new one:
// "the marker exists but the Keychain is empty" is exactly the restore. A fresh install deletes
// every secure-storage key first (SECURE_STORE_KEYS), this one included, so it gets a new ID too.
//
// Fails closed: when secure storage cannot be READ (an iOS app started in the background while
// the phone is locked), no new ID is made, because a new ID would not match the session's and
// would revoke it. The caller then cannot sign in or refresh for now, and keeps the session.
import type { SecureKeyValueStore } from './secure-store';

export const DEVICE_ID_KEY = 'device-id-v1';

/** identity.yaml `DeviceId`. */
const DEVICE_ID_PATTERN = /^[A-Za-z0-9._:-]{8,128}$/;

export class DeviceIdentity {
  private id: string | undefined;
  private pending: Promise<string | null> | null = null;

  constructor(
    private readonly options: {
      readonly secureStore: SecureKeyValueStore;
      /** A new random ID (a UUID). */
      readonly newId: () => string;
    },
  ) {}

  /**
   * The device ID, made and stored the first time. Null when secure storage cannot be read or
   * written now: then nothing that needs it (sign-in, refresh) may run. Never rejects.
   */
  get(): Promise<string | null> {
    if (this.id !== undefined) {
      return Promise.resolve(this.id);
    }
    // One read at a time, so two callers never make two different IDs.
    this.pending ??= this.load().finally(() => {
      this.pending = null;
    });
    return this.pending;
  }

  /** Forgets the ID held in memory, after a fresh-install wipe removed the stored one. */
  forget(): void {
    this.id = undefined;
  }

  private async load(): Promise<string | null> {
    const { secureStore, newId } = this.options;
    let stored: string | null;
    try {
      stored = await secureStore.get(DEVICE_ID_KEY);
    } catch {
      return null; // Unreadable: never replace an ID we could not see.
    }
    if (stored !== null && DEVICE_ID_PATTERN.test(stored)) {
      this.id = stored;
      return stored;
    }
    // None (a new install, or a backup restored onto another phone), or unusable: a new one.
    const id = newId();
    try {
      await secureStore.set(DEVICE_ID_KEY, id);
    } catch {
      return null; // Not kept: a session bound to it could not be refreshed after a restart.
    }
    this.id = id;
    return id;
  }
}
