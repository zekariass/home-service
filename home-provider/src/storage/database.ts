// The app's one SQLite database (expo-sqlite), holding the offline cache and the device
// preferences. Its file lives in the app's private storage. Cache payloads are encrypted by
// the cache itself (src/cache/aes-cipher.ts); preferences hold nothing personal.
import * as SQLite from 'expo-sqlite';

import type { CacheRow, CacheStore } from '@/cache/offline-cache';
import type { PreferenceStore } from '@/preferences/preferences';

const DATABASE_NAME = 'home-provider.db';

let opening: Promise<SQLite.SQLiteDatabase> | undefined;

export function openAppDatabase(): Promise<SQLite.SQLiteDatabase> {
  opening ??= (async () => {
    const db = await SQLite.openDatabaseAsync(DATABASE_NAME);
    await db.execAsync(`
      PRAGMA journal_mode = WAL;
      CREATE TABLE IF NOT EXISTS cache_meta (id INTEGER PRIMARY KEY CHECK (id = 1), schema_version INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS cache_entries (
        resource TEXT NOT NULL,
        key TEXT NOT NULL,
        version INTEGER NOT NULL,
        stored_at INTEGER NOT NULL,
        payload TEXT NOT NULL,
        PRIMARY KEY (resource, key)
      );
      CREATE TABLE IF NOT EXISTS preferences (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
    `);
    return db;
  })().catch((error: unknown) => {
    opening = undefined; // let the next call try again
    throw error;
  });
  return opening;
}

interface CacheRowRecord {
  resource: string;
  key: string;
  version: number;
  stored_at: number;
  payload: string;
}

export class SqliteCacheStore implements CacheStore {
  constructor(private readonly database: () => Promise<SQLite.SQLiteDatabase>) {}

  async schemaVersion(): Promise<number> {
    const db = await this.database();
    const row = await db.getFirstAsync<{ schema_version: number }>('SELECT schema_version FROM cache_meta WHERE id = 1');
    return row?.schema_version ?? 0;
  }

  async setSchemaVersion(version: number): Promise<void> {
    const db = await this.database();
    await db.runAsync(
      'INSERT INTO cache_meta (id, schema_version) VALUES (1, ?) ON CONFLICT (id) DO UPDATE SET schema_version = excluded.schema_version',
      version,
    );
  }

  async get(resource: string, key: string): Promise<CacheRow | null> {
    const db = await this.database();
    const row = await db.getFirstAsync<CacheRowRecord>(
      'SELECT resource, key, version, stored_at, payload FROM cache_entries WHERE resource = ? AND key = ?',
      resource,
      key,
    );
    return row === null
      ? null
      : { resource: row.resource, key: row.key, version: row.version, storedAt: row.stored_at, payload: row.payload };
  }

  async put(row: CacheRow): Promise<void> {
    const db = await this.database();
    await db.runAsync(
      `INSERT INTO cache_entries (resource, key, version, stored_at, payload) VALUES (?, ?, ?, ?, ?)
       ON CONFLICT (resource, key) DO UPDATE SET version = excluded.version, stored_at = excluded.stored_at, payload = excluded.payload`,
      row.resource,
      row.key,
      row.version,
      row.storedAt,
      row.payload,
    );
  }

  async delete(resource: string, key: string): Promise<void> {
    const db = await this.database();
    await db.runAsync('DELETE FROM cache_entries WHERE resource = ? AND key = ?', resource, key);
  }

  async deleteResource(resource: string): Promise<void> {
    const db = await this.database();
    await db.runAsync('DELETE FROM cache_entries WHERE resource = ?', resource);
  }

  async deleteAll(): Promise<void> {
    const db = await this.database();
    await db.runAsync('DELETE FROM cache_entries');
  }
}

export class SqlitePreferenceStore implements PreferenceStore {
  constructor(private readonly database: () => Promise<SQLite.SQLiteDatabase>) {}

  async get(key: string): Promise<string | null> {
    const db = await this.database();
    const row = await db.getFirstAsync<{ value: string }>('SELECT value FROM preferences WHERE key = ?', key);
    return row?.value ?? null;
  }

  async set(key: string, value: string): Promise<void> {
    const db = await this.database();
    await db.runAsync(
      'INSERT INTO preferences (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value',
      key,
      value,
    );
  }

  async delete(key: string): Promise<void> {
    const db = await this.database();
    await db.runAsync('DELETE FROM preferences WHERE key = ?', key);
  }
}
