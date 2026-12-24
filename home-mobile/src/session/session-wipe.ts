// What ending a session removes from the device: the session record (secure storage) and the
// offline cache with its key. Sign-out runs it; P1.M1's forced sign-out (a refresh token that
// is expired, revoked or refused after rotation) must run the same wipe, never its own subset.
//
// - The two steps run independently, so a failure in one never skips the other.
// - A "wipe pending" flag is stored first, in two places that fail independently: the
//   preferences (SQLite) and secure storage. It is removed only when both steps succeeded.
//   Until then the wipe is retried at start-up (before the session loads and before any screen
//   reads the cache) and before a new session starts.
// - Fail closed (issue #55): when the flag cannot be read from either place, nobody can tell
//   whether a wipe is pending, so `completePending()` answers false and no session loads or
//   starts for that app run.
import type { OfflineCache } from '@/cache/offline-cache';
import type { PreferenceStore } from '@/preferences/preferences';

import type { SecureKeyValueStore } from './secure-store';
import type { SessionStore } from './session-store';

export const WIPE_PENDING_KEY = 'session-wipe-pending';

export class SessionWipe {
  /** Also kept in memory, for when the flag could be stored in neither place. */
  private pending = false;

  constructor(
    private readonly services: {
      readonly sessions: SessionStore;
      readonly cache: OfflineCache;
      readonly preferences: PreferenceStore;
      readonly secureStore: SecureKeyValueStore;
    },
  ) {}

  /** Removes the session and the cached data. Never throws; false means it is still pending. */
  async run(): Promise<boolean> {
    const { sessions, cache, preferences, secureStore } = this.services;
    this.pending = true;
    // Wipe even if neither flag could be stored: the in-memory flag remembers it for this run.
    await Promise.allSettled([preferences.set(WIPE_PENDING_KEY, 'true'), secureStore.set(WIPE_PENDING_KEY, 'true')]);
    const results = await Promise.allSettled([sessions.clear(), cache.clear()]);
    if (results.some((result) => result.status === 'rejected')) {
      return false;
    }
    this.pending = false;
    // A flag that stays only makes the next start wipe again, which only signs the customer out.
    await Promise.allSettled([preferences.delete(WIPE_PENDING_KEY), secureStore.delete(WIPE_PENDING_KEY)]);
    return true;
  }

  /**
   * Finishes a wipe that failed or was interrupted (the app was closed during sign-out).
   * Returns false while it cannot finish, and when the flag cannot be read at all: then no
   * session may load or start.
   */
  async completePending(): Promise<boolean> {
    if (this.pending) {
      return this.run();
    }
    const { preferences, secureStore } = this.services;
    const flags = await Promise.allSettled([preferences.get(WIPE_PENDING_KEY), secureStore.get(WIPE_PENDING_KEY)]);
    if (flags.some((flag) => flag.status === 'fulfilled' && flag.value !== null)) {
      return this.run();
    }
    if (flags.some((flag) => flag.status === 'rejected')) {
      // One copy could not be read and the other says nothing: a pending wipe cannot be ruled out.
      return false;
    }
    return true;
  }
}
