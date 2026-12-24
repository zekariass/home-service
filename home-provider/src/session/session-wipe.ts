// What ending a session removes from the device: the session record (secure storage) and the
// offline cache with its key. Sign-out runs it; P1.K1's forced sign-out (expired or revoked
// tokens) must run the same wipe.
//
// The two steps run independently, so a failure in one never skips the other. A "wipe
// pending" flag is stored first and removed only when both succeeded; until then the wipe is
// retried at start-up (before the session loads and before any screen reads the cache) and
// before a new session starts.
import type { OfflineCache } from '@/cache/offline-cache';
import type { PreferenceStore } from '@/preferences/preferences';

import type { SessionStore } from './session-store';

export const WIPE_PENDING_KEY = 'session-wipe-pending';

export class SessionWipe {
  /** Also kept in memory, for when the flag itself could not be stored. */
  private pending = false;

  constructor(
    private readonly services: {
      readonly sessions: SessionStore;
      readonly cache: OfflineCache;
      readonly preferences: PreferenceStore;
    },
  ) {}

  /** Removes the session and the cached data. Never throws; false means it is still pending. */
  async run(): Promise<boolean> {
    const { sessions, cache, preferences } = this.services;
    this.pending = true;
    try {
      await preferences.set(WIPE_PENDING_KEY, 'true');
    } catch {
      // Wipe anyway. Only the in-memory flag remembers a failure for this app run.
    }
    const results = await Promise.allSettled([sessions.clear(), cache.clear()]);
    if (results.some((result) => result.status === 'rejected')) {
      return false;
    }
    this.pending = false;
    try {
      await preferences.delete(WIPE_PENDING_KEY);
    } catch {
      // The flag stays: the next start wipes again, which only signs the provider out.
    }
    return true;
  }

  /**
   * Finishes a wipe that failed or was interrupted (the app was closed during sign-out).
   * Returns false while it still cannot finish: then no session may load or start.
   */
  async completePending(): Promise<boolean> {
    let pending = this.pending;
    if (!pending) {
      try {
        pending = (await this.services.preferences.get(WIPE_PENDING_KEY)) !== null;
      } catch {
        // The flag is in the same database as the cache rows, so those are unreadable too.
        pending = false;
      }
    }
    return pending ? this.run() : true;
  }
}
