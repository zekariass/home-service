// The first-run marker. On iOS, Keychain items (expo-secure-store) survive uninstalling the
// app, while the app's SQLite database does not. So a database without the marker means a fresh
// install (or a restore onto a new phone): whatever secure storage still holds belongs to an
// earlier install and is wiped before anything reads it. Android removes secure storage on
// uninstall, and the expo-secure-store plugin keeps it out of Auto Backup, so there the wipe
// finds nothing.
//
// The marker is a random installation ID. P1.M1 sends it as the `deviceId` of sign-in and token
// refresh (identity.yaml), so a session stays bound to this install.
import type { PreferenceStore } from '@/preferences/preferences';

import type { SecureKeyValueStore } from './secure-store';

export const INSTALLATION_ID_KEY = 'installation-id';

export class Installation {
  private id: string | undefined;

  constructor(
    private readonly options: {
      readonly preferences: PreferenceStore;
      readonly secureStore: SecureKeyValueStore;
      /** Secure-storage keys an earlier install may have left behind. */
      readonly secureKeys: readonly string[];
      readonly newId: () => string;
    },
  ) {}

  /**
   * The installation ID, after wiping an earlier install's secure storage on a fresh install.
   * Null when that cannot be done or checked (the database or secure storage failed): then no
   * session may load or start for this app run. Never rejects.
   */
  async ensure(): Promise<string | null> {
    if (this.id !== undefined) {
      return this.id;
    }
    const { preferences, secureStore, secureKeys, newId } = this.options;
    try {
      const stored = await preferences.get(INSTALLATION_ID_KEY);
      if (stored !== null) {
        this.id = stored;
        return stored;
      }
      // Fresh install: nothing of an earlier one may be read. Every key must go first.
      await Promise.all(secureKeys.map((key) => secureStore.delete(key)));
      const id = newId();
      await preferences.set(INSTALLATION_ID_KEY, id);
      this.id = id;
      return id;
    } catch {
      return null;
    }
  }
}
