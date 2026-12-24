// The offline cache: API data the app keeps on the device so it stays readable without a
// network (Design §16: "job details cached in the provider app"; P1.K1 caches job details here).
//
// - Every value is encrypted at rest (`CacheCipher`), whatever it holds. Job details contain
//   personal data, so the cache never decides per entry whether something is "sensitive".
// - Tokens and other credentials never go here: they belong in secure storage (src/session).
// - `CACHE_SCHEMA_VERSION` versions the storage layout: a mismatch on open wipes the cache.
//   `CachedResource.version` versions one resource's data shape: a mismatch is a miss.
// - Sign-out calls `clear()`, which deletes every entry and the encryption key.

/** Bump when the layout of stored rows changes; every entry is then dropped on next open. */
export const CACHE_SCHEMA_VERSION = 1;

/** One kind of cached data, for example a job's details. */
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

/** Encrypts and decrypts payloads. `destroyKey` makes everything encrypted so far unreadable. */
export interface CacheCipher {
  encrypt(plaintext: string): Promise<string>;
  /** Throws when the payload cannot be decrypted, for example after the key was destroyed. */
  decrypt(payload: string): Promise<string>;
  destroyKey(): Promise<void>;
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

export class OfflineCache {
  private readonly store: CacheStore;
  private readonly cipher: CacheCipher;
  private readonly now: () => Date;
  private ready: Promise<void> | undefined;

  constructor(options: OfflineCacheOptions) {
    this.store = options.store;
    this.cipher = options.cipher;
    this.now = options.now;
  }

  /** Drops every entry if the stored layout is not `CACHE_SCHEMA_VERSION`. Runs once. */
  private open(): Promise<void> {
    this.ready ??= (async () => {
      if ((await this.store.schemaVersion()) !== CACHE_SCHEMA_VERSION) {
        await this.store.deleteAll();
        await this.store.setSchemaVersion(CACHE_SCHEMA_VERSION);
      }
    })();
    return this.ready;
  }

  async read<T>(resource: CachedResource<T>, key: string): Promise<CacheEntry<T> | null> {
    await this.open();
    const row = await this.store.get(resource.name, key);
    if (row === null) {
      return null;
    }
    const age = this.now().getTime() - row.storedAt;
    if (row.version !== resource.version || age > resource.maxAgeMs || age < 0) {
      await this.store.delete(resource.name, key);
      return null;
    }
    let value: T | undefined;
    try {
      const decoded: unknown = JSON.parse(await this.cipher.decrypt(row.payload));
      value = resource.parse === undefined ? (decoded as T) : resource.parse(decoded);
    } catch {
      value = undefined;
    }
    if (value === undefined) {
      // Unreadable (key gone, for example after a restore from backup) or the wrong shape.
      await this.store.delete(resource.name, key);
      return null;
    }
    return { value, storedAt: new Date(row.storedAt) };
  }

  async write<T>(resource: CachedResource<T>, key: string, value: T): Promise<void> {
    await this.open();
    const payload = await this.cipher.encrypt(JSON.stringify(value));
    await this.store.put({
      resource: resource.name,
      key,
      version: resource.version,
      storedAt: this.now().getTime(),
      payload,
    });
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

  /** Sign-out: deletes every entry, then the key, so nothing left behind can be read. */
  async clear(): Promise<void> {
    await this.open();
    await this.store.deleteAll();
    await this.cipher.destroyKey();
  }
}
