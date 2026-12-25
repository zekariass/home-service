// The offline cache: API data the app keeps on the device so it stays readable without a
// network (Design §16: "job details cached in the provider app"; the States page, "Offline: keep
// cached content readable"). The market list is cached here now; job details follow (P1.K1).
// The customer app's copy (home-mobile/src/cache, P1.M1) brought back here (P1.K1), with the
// fixes of issue #55 (`read` checks the epoch, and a stale "unusable key" error can no longer
// discard a newer key), the lock of the PR #65 review and the per-account sealing.
//
// - Every value is encrypted at rest (`CacheCipher`), whatever it holds. Job details contain
//   personal data, so the cache never decides per entry whether something is "sensitive".
// - Each payload is bound to its row (schema version, resource, key, version and stored time)
//   as AES-GCM associated data: a payload moved to another row, or a row whose age or version
//   was edited, does not decrypt and is a miss.
// - Tokens and other credentials never go here: they belong in secure storage (src/session).
// - `CACHE_SCHEMA_VERSION` versions the storage layout: a mismatch on open wipes the cache.
//   `CachedResource.version` versions one resource's data shape: a mismatch is a miss.
// - Sign-out calls `clear()`. It first moves the cache to a new epoch, so a write that started
//   before (a refresh still on the network) is dropped, then destroys the key, which makes
//   every payload unreadable at once, then deletes the rows.
// - While `clear()` runs, and after one that failed, the cache is LOCKED (security review of
//   PR #65): every read is a miss and every write is dropped, until a `clear()` succeeds. Only
//   then does a new epoch become usable, so a request started during sign-out (a screen
//   refreshing when the network comes back) cannot save the ended session's data for the next.
// - Personal resources (`personal: true`) are sealed with the signed-in account's ID as well
//   (`setAccount`): a payload written for one account never decrypts for another, and nothing
//   personal is read or written without an account. A second safeguard behind the epoch.

/**
 * Bump when the layout of stored rows changes; every entry is then dropped on next open.
 * 2: payloads carry associated data.
 */
export const CACHE_SCHEMA_VERSION = 2;

/** One kind of cached data, for example the market list or a job's details. */
export interface CachedResource<T> {
  /** Stable name, for example `markets` or `jobDetails`. */
  readonly name: string;
  /** Bump when the shape of `T` changes; older entries are then ignored and deleted. */
  readonly version: number;
  /**
   * How long an entry may be shown, in milliseconds. Each resource sets its own: for personal
   * data the retention is a product decision, not a cache default.
   */
  readonly maxAgeMs: number;
  /** Checks a decoded value; return `undefined` to treat it as a miss. */
  readonly parse?: (value: unknown) => T | undefined;
  /**
   * The provider's own data (job offers, jobs and their details): bound to the signed-in
   * account (`OfflineCache.setAccount`). Reference data (markets) is not.
   */
  readonly personal?: boolean;
}

/** A stored row. `payload` is ciphertext. */
export interface CacheRow {
  readonly resource: string;
  readonly key: string;
  readonly version: number;
  /** Milliseconds since the epoch, from the injected clock. */
  readonly storedAt: number;
  readonly payload: string;
}

/** Where rows live (SQLite on the device, memory in tests). */
export interface CacheStore {
  schemaVersion(): Promise<number>;
  setSchemaVersion(version: number): Promise<void>;
  get(resource: string, key: string): Promise<CacheRow | null>;
  put(row: CacheRow): Promise<void>;
  delete(resource: string, key: string): Promise<void>;
  deleteResource(resource: string): Promise<void>;
  deleteAll(): Promise<void>;
}

/**
 * Encrypts and decrypts payloads with authenticated associated data. `destroyKey` makes
 * everything encrypted so far unreadable.
 */
export interface CacheCipher {
  encrypt(plaintext: string, associatedData: string): Promise<string>;
  /** Throws when the payload cannot be decrypted: another key, other associated data, or no key. */
  decrypt(payload: string, associatedData: string): Promise<string>;
  destroyKey(): Promise<void>;
  /**
   * After a `CacheKeyUnusableError`: deletes the stored key, and then runs `onDiscarded` (which
   * deletes the rows), but only if the stored key is still the one that failed. A key that a
   * concurrent write created in the meantime is kept, and so are its rows. Key creation waits
   * until both are done.
   */
  discardUnusableKey(onDiscarded: () => Promise<void>): Promise<void>;
}

/** Thrown by a cipher whose stored key exists but cannot be used (for example, corrupt). */
export class CacheKeyUnusableError extends Error {
  constructor(cause: unknown) {
    super('The offline cache key cannot be used', { cause });
    this.name = 'CacheKeyUnusableError';
  }
}

/** `clear()` could not finish every step. The steps that could run did. */
export class CacheClearError extends Error {
  readonly failures: readonly unknown[];

  constructor(failures: readonly unknown[]) {
    super(`Clearing the offline cache failed in ${failures.length} step(s)`, { cause: failures[0] });
    this.name = 'CacheClearError';
    this.failures = failures;
  }
}

export interface CacheEntry<T> {
  readonly value: T;
  readonly storedAt: Date;
}

export interface OfflineCacheOptions {
  readonly store: CacheStore;
  readonly cipher: CacheCipher;
  readonly now: () => Date;
}

export interface WriteOptions {
  /**
   * The `epoch` read before the value was fetched. The write is dropped if `clear()` ran since:
   * data loaded for one session never lands in the next. Defaults to the epoch at the call.
   */
  readonly epoch?: number;
}

/**
 * The associated data a payload is sealed with: it names the row the payload belongs to and,
 * for a personal resource, the account it was written for (null for reference data).
 */
export function associatedDataFor(
  row: Pick<CacheRow, 'resource' | 'key' | 'version' | 'storedAt'>,
  accountId: string | null = null,
): string {
  return JSON.stringify([CACHE_SCHEMA_VERSION, row.resource, row.key, row.version, row.storedAt, accountId]);
}

export class OfflineCache {
  private readonly store: CacheStore;
  private readonly cipher: CacheCipher;
  private readonly now: () => Date;
  private ready: Promise<void> | undefined;
  private currentEpoch = 0;
  private clearController = new AbortController();
  /** True while `clear()` runs, after one that failed, and after `lock()`: see the file comment. */
  private isLocked = false;
  private clearsRunning = 0;
  private accountId: string | null = null;

  constructor(options: OfflineCacheOptions) {
    this.store = options.store;
    this.cipher = options.cipher;
    this.now = options.now;
  }

  /** Changes on every `clear()`. Read it before fetching and pass it to `write`. */
  get epoch(): number {
    return this.currentEpoch;
  }

  /** Aborts when `clear()` starts and when it ends: pass it on so requests for the ended session stop. */
  get clearSignal(): AbortSignal {
    return this.clearController.signal;
  }

  /** True while nothing may be read or written: see the file comment. */
  get locked(): boolean {
    return this.isLocked;
  }

  /**
   * Makes the cache unreadable and unwritable until a `clear()` succeeds. For a sign-out wipe
   * that is pending but cannot run or finish (session-wipe.ts).
   */
  lock(): void {
    if (!this.isLocked) {
      this.isLocked = true;
      this.nextEpoch();
    }
  }

  /**
   * The signed-in account, or null when signed out (or signed in without an account, as the
   * development placeholder is). Personal resources are sealed with it. Set it synchronously
   * whenever the session changes, before any screen of the new session renders.
   */
  setAccount(accountId: string | null): void {
    this.accountId = accountId;
  }

  /** A new epoch: pending writes are dropped and pending requests aborted. */
  private nextEpoch(): void {
    this.currentEpoch += 1;
    const ended = this.clearController;
    this.clearController = new AbortController();
    ended.abort();
  }

  /** The account a personal resource is sealed with; undefined when it may not be used now. */
  private accountFor(resource: CachedResource<unknown>): string | null | undefined {
    if (resource.personal !== true) {
      return null;
    }
    return this.accountId ?? undefined;
  }

  /** Drops every entry if the stored layout is not `CACHE_SCHEMA_VERSION`. A failed open is retried next time. */
  private open(): Promise<void> {
    this.ready ??= (async () => {
      if ((await this.store.schemaVersion()) !== CACHE_SCHEMA_VERSION) {
        await this.store.deleteAll();
        await this.store.setSchemaVersion(CACHE_SCHEMA_VERSION);
      }
    })().catch((error: unknown) => {
      this.ready = undefined;
      throw error;
    });
    return this.ready;
  }

  /** The stored key cannot be used: nothing sealed with it can be read again, so start over. */
  private discardUnusableKey(): Promise<void> {
    return this.cipher.discardUnusableKey(() => this.store.deleteAll());
  }

  /**
   * The saved value, or null. Also null when `clear()` ran while the read was under way: a value
   * of the ended session is never returned into the next one, whoever calls this.
   */
  async read<T>(resource: CachedResource<T>, key: string): Promise<CacheEntry<T> | null> {
    const epoch = this.currentEpoch;
    const accountId = this.accountFor(resource);
    if (this.isLocked || accountId === undefined) {
      return null;
    }
    await this.open();
    const row = await this.store.get(resource.name, key);
    if (row === null || epoch !== this.currentEpoch) {
      return null;
    }
    const age = this.now().getTime() - row.storedAt;
    if (row.version !== resource.version || age > resource.maxAgeMs || age < 0) {
      await this.store.delete(resource.name, key);
      return null;
    }
    let value: T | undefined;
    try {
      const decoded: unknown = JSON.parse(await this.cipher.decrypt(row.payload, associatedDataFor(row, accountId)));
      value = resource.parse === undefined ? (decoded as T) : resource.parse(decoded);
    } catch (error) {
      if (error instanceof CacheKeyUnusableError) {
        await this.discardUnusableKey();
        return null;
      }
      value = undefined;
    }
    if (epoch !== this.currentEpoch) {
      return null; // Signed out while decrypting: the row is gone or going, and so is its key.
    }
    if (value === undefined) {
      // Unreadable (key gone, for example after a restore from backup; a moved or edited row;
      // another account's) or the wrong shape.
      await this.store.delete(resource.name, key);
      return null;
    }
    return { value, storedAt: new Date(row.storedAt) };
  }

  /**
   * Saves a value. Returns false when it was dropped: `clear()` ran since `options.epoch`, the
   * cache is locked, or a personal resource has no account.
   */
  async write<T>(resource: CachedResource<T>, key: string, value: T, options: WriteOptions = {}): Promise<boolean> {
    const epoch = options.epoch ?? this.currentEpoch;
    const accountId = this.accountFor(resource);
    if (epoch !== this.currentEpoch || this.isLocked || accountId === undefined) {
      return false; // checked before encrypting, so no key is created for a stale write
    }
    await this.open();
    const storedAt = this.now().getTime();
    const plaintext = JSON.stringify(value);
    const associatedData = associatedDataFor({ resource: resource.name, key, version: resource.version, storedAt }, accountId);
    let payload: string;
    for (let attempt = 1; ; attempt++) {
      if (epoch !== this.currentEpoch) {
        return false;
      }
      try {
        payload = await this.cipher.encrypt(plaintext, associatedData);
        break;
      } catch (error) {
        if (!(error instanceof CacheKeyUnusableError) || attempt > 1) {
          throw error;
        }
        await this.discardUnusableKey(); // the next attempt creates a new key
      }
    }
    // No await between this check and the put: a clear() that starts later deletes the row,
    // and the payload is sealed with the key that clear() destroys first.
    if (epoch !== this.currentEpoch) {
      return false;
    }
    await this.store.put({ resource: resource.name, key, version: resource.version, storedAt, payload });
    return true;
  }

  async remove(resource: CachedResource<unknown>, key: string): Promise<void> {
    await this.open();
    await this.store.delete(resource.name, key);
  }

  /** Invalidates every entry of one resource, for example after the server says it changed. */
  async removeResource(resource: CachedResource<unknown>): Promise<void> {
    await this.open();
    await this.store.deleteResource(resource.name);
  }

  /**
   * Sign-out. In this order: the cache locks and moves to a new epoch (pending writes are
   * dropped, pending requests are aborted), the key is destroyed (every payload is unreadable
   * from here on), the rows are deleted. Each step runs even if an earlier one failed; any
   * failure throws `CacheClearError` afterwards and the cache stays locked, so the caller can
   * retry (see src/session/session-wipe.ts). Only when every step succeeded does it unlock, in
   * another new epoch: anything started while it ran is dropped too.
   */
  async clear(): Promise<void> {
    this.isLocked = true;
    this.nextEpoch();
    this.clearsRunning += 1;
    const failures: unknown[] = [];
    try {
      try {
        await this.cipher.destroyKey();
      } catch (error) {
        failures.push(error);
      }
      try {
        // Not through open(): a failed schema check must not keep the rows.
        await this.store.deleteAll();
      } catch (error) {
        failures.push(error);
      }
    } finally {
      this.clearsRunning -= 1;
    }
    if (failures.length > 0) {
      throw new CacheClearError(failures);
    }
    // Another clear() still running unlocks when it succeeds.
    if (this.clearsRunning === 0) {
      this.nextEpoch();
      this.isLocked = false;
    }
  }
}
