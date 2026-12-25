/*
 * Sealed cookie values: AES-256-GCM (Web Crypto) with a random 96-bit IV per value, so a cookie is
 * both secret and tamper-proof. The cookie's purpose is part of the additional authenticated data,
 * so a value sealed for one cookie (the sign-in state) cannot be replayed as another (the session).
 *
 * Format 2 (written): base64url( 0x02 | key ID | iv (12 bytes) | ciphertext and tag ), with the
 *   purpose, the version byte and the key ID as additional data. The key ID is the first byte of a
 *   SHA-256 of the key, so a rotated set of keys opens a value with the key that sealed it (two keys
 *   may share an ID, one in 256: then each of them is tried).
 * Format 1 (still opened, never written): base64url( 0x01 | iv | ciphertext and tag ), with the
 *   purpose as additional data; every configured key is tried.
 *
 * Several keys may be configured for rotation: the first seals, every one unseals. A sealed value
 * is at most MAX_SEALED_LENGTH characters, one browser cookie (4096 bytes for name and value, RFC
 * 6265bis); sealing a longer one throws, rather than set a cookie the browser drops.
 *
 * No `import "server-only"`: proxy.ts uses this module too. Keys never leave the server.
 */

const VERSION_1 = 1;
const VERSION = 2;
const IV_BYTES = 12;
const KEY_BYTES = 32;
const TAG_BYTES = 16;

/** The longest sealed value written or opened, in characters (base64url). */
export const MAX_SEALED_LENGTH = 4000;

export type SealPurpose = "session" | "sign-in";

export interface SealKey {
  /** One byte derived from the key (see the file comment). */
  readonly id: number;
  readonly key: CryptoKey;
}

export interface SealKeys {
  readonly keys: readonly SealKey[];
}

export class SealedValueTooLongError extends Error {
  constructor(length: number) {
    super(`A sealed cookie value would be ${length} characters, more than ${MAX_SEALED_LENGTH}`);
    this.name = "SealedValueTooLongError";
  }
}

const encoder = new TextEncoder();
const decoder = new TextDecoder();

async function keyId(material: Uint8Array): Promise<number> {
  const label = encoder.encode("home-website seal key id\0");
  const input = new Uint8Array(label.byteLength + material.byteLength);
  input.set(label);
  input.set(material, label.byteLength);
  return new Uint8Array(await crypto.subtle.digest("SHA-256", input))[0]!;
}

function additionalData(purpose: SealPurpose, header: Uint8Array): Uint8Array {
  const label = encoder.encode(purpose);
  const data = new Uint8Array(label.byteLength + header.byteLength);
  data.set(label);
  data.set(header, label.byteLength);
  return data;
}

export async function importSealKeys(material: readonly Uint8Array[]): Promise<SealKeys> {
  if (material.length === 0) throw new Error("No sealing key");
  const keys = await Promise.all(
    material.map(async (bytes) => {
      if (bytes.byteLength !== KEY_BYTES) throw new Error("A sealing key must be 32 bytes");
      const key = await crypto.subtle.importKey("raw", bytes as BufferSource, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
      return { id: await keyId(bytes), key };
    }),
  );
  return { keys };
}

export async function seal(keys: SealKeys, purpose: SealPurpose, payload: unknown): Promise<string> {
  const { id, key } = keys.keys[0]!;
  const header = new Uint8Array([VERSION, id]);
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const ciphertext = new Uint8Array(
    await crypto.subtle.encrypt(
      { name: "AES-GCM", iv, additionalData: additionalData(purpose, header) as BufferSource },
      key,
      encoder.encode(JSON.stringify(payload)),
    ),
  );
  const sealed = new Uint8Array(header.byteLength + IV_BYTES + ciphertext.byteLength);
  sealed.set(header);
  sealed.set(iv, header.byteLength);
  sealed.set(ciphertext, header.byteLength + IV_BYTES);
  const value = Buffer.from(sealed).toString("base64url");
  if (value.length > MAX_SEALED_LENGTH) throw new SealedValueTooLongError(value.length);
  return value;
}

async function open(candidates: readonly SealKey[], iv: Uint8Array, ciphertext: Uint8Array, data: Uint8Array): Promise<unknown> {
  for (const { key } of candidates) {
    try {
      const plain = await crypto.subtle.decrypt(
        { name: "AES-GCM", iv: iv as BufferSource, additionalData: data as BufferSource },
        key,
        ciphertext as BufferSource,
      );
      return JSON.parse(decoder.decode(plain)) as unknown;
    } catch {
      // Not this key (or tampered with): try the next one.
    }
  }
  return null;
}

/** The payload, or null for anything that was not sealed by one of the keys for this purpose. */
export async function unseal(keys: SealKeys, purpose: SealPurpose, value: string | undefined): Promise<unknown> {
  if (value === undefined || value.length === 0 || value.length > MAX_SEALED_LENGTH || !/^[A-Za-z0-9_-]+$/.test(value)) return null;
  const sealed = new Uint8Array(Buffer.from(value, "base64url"));
  if (sealed[0] === VERSION) {
    if (sealed.byteLength < 2 + IV_BYTES + TAG_BYTES) return null;
    const candidates = keys.keys.filter((key) => key.id === sealed[1]);
    return open(candidates, sealed.subarray(2, 2 + IV_BYTES), sealed.subarray(2 + IV_BYTES), additionalData(purpose, sealed.subarray(0, 2)));
  }
  if (sealed[0] === VERSION_1) {
    if (sealed.byteLength < 1 + IV_BYTES + TAG_BYTES) return null;
    return open(keys.keys, sealed.subarray(1, 1 + IV_BYTES), sealed.subarray(1 + IV_BYTES), encoder.encode(purpose));
  }
  return null;
}
