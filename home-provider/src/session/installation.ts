// The first-run marker: a random installation ID in the app's SQLite database.
//
// Why it exists: on iOS, Keychain items (expo-secure-store) can outlive the app, while its
// database does not survive an uninstall. So a database without the marker means a fresh
// install, and whatever secure storage still holds belongs to an earlier one: it is wiped
// before anything reads it.
//
// What it does NOT prove. On iOS the database, marker and installation ID included, IS part of
// iCloud and device backups, while this app's Keychain items (WHEN_UNLOCKED_THIS_DEVICE_ONLY,
// secure-store.ts) are not. A restore onto a new iPhone therefore brings the marker and the
// same installation ID, with an empty Keychain. Android does not back the database up: the
// expo-secure-store plugin's backup rules include only shared preferences (and exclude secure
// storage), so there a restore starts without the marker and the wipe finds nothing.
// That is why sessions are NOT bound to the installation ID: the `deviceId` of sign-in and token
// refresh is a separate ID kept in secure storage only (device-id.ts), which a restore onto
// another phone does not bring, so the restored app makes a new one (P1.M1, follow-up of PR #65).
import type { PreferenceStore } from '@/preferences/preferences';

import type { SecureKeyValueStore } from './secure-store';

export const INSTALLATION_ID_KEY = 'installation-id';

export class Installation {
  private id: string | undefined;
  /** The check under way: concurrent callers share it (follow-up of PR #71). */
  private pending: Promise<string | null> | null = null;

  constructor(
    private readonly options: {
      readonly preferences: PreferenceStore;
      readonly secureStore: SecureKeyValueStore;
      /** Secure-storage keys an earlier install may have left behind. */
      readonly secureKeys: readonly string[];
      readonly newId: () => string;
      /** After the fresh-install wipe: forget what was read from the deleted keys (the device ID). */
      readonly onWiped?: () => void;
    },
  ) {}

  /**
   * The installation ID, after wiping an earlier install's secure storage on a fresh install.
   * Null when that cannot be done or checked (the database or secure storage failed): then no
   * session may load or start for this app run. Never rejects.
   *
   * SINGLE-FLIGHT (follow-up of PR #71): start-up, the active-app re-check and a sign-in can ask
   * at the same moment. Without it, two callers on a fresh install would each find no marker, and
   * the second one's wipe could delete the device ID the first one had just made for its sign-in.
   */
  ensure(): Promise<string | null> {
    if (this.id !== undefined) {
      return Promise.resolve(this.id);
    }
    this.pending ??= this.check().finally(() => {
      this.pending = null;
    });
    return this.pending;
  }

  private async check(): Promise<string | null> {
    const { preferences, secureStore, secureKeys, newId } = this.options;
    try {
      const stored = await preferences.get(INSTALLATION_ID_KEY);
      if (stored !== null) {
        this.id = stored;
        return stored;
      }
      // Fresh install: nothing of an earlier one may be read. Every key must go first.
      await Promise.all(secureKeys.map((key) => secureStore.delete(key)));
      this.options.onWiped?.();
      const id = newId();
      await preferences.set(INSTALLATION_ID_KEY, id);
      this.id = id;
      return id;
    } catch {
      return null;
    }
  }
}
