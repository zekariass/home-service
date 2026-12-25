import type { CacheRow, CacheStore } from './offline-cache';

/** A `CacheStore` in memory: for tests, and for a device whose database cannot be opened. */
export class MemoryCacheStore implements CacheStore {
  readonly rows = new Map<string, CacheRow>();
  version = 0;

  private static id(resource: string, key: string): string {
    return `${resource}\u0000${key}`;
  }

  async schemaVersion(): Promise<number> {
    return this.version;
  }

  async setSchemaVersion(version: number): Promise<void> {
    this.version = version;
  }

  async get(resource: string, key: string): Promise<CacheRow | null> {
    return this.rows.get(MemoryCacheStore.id(resource, key)) ?? null;
  }

  async put(row: CacheRow): Promise<void> {
    this.rows.set(MemoryCacheStore.id(row.resource, row.key), row);
  }

  async delete(resource: string, key: string): Promise<void> {
    this.rows.delete(MemoryCacheStore.id(resource, key));
  }

  async deleteResource(resource: string): Promise<void> {
    for (const [id, row] of this.rows) {
      if (row.resource === resource) {
        this.rows.delete(id);
      }
    }
  }

  async deleteAll(): Promise<void> {
    this.rows.clear();
  }
}
