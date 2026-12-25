/*
 * Sealed cookie values: AES-256-GCM (Web Crypto) with a random 96-bit IV per value, so a cookie is
 * both secret and tamper-proof. The cookie's purpose is the additional authenticated data, so a
 * value sealed for one cookie (the sign-in state) cannot be replayed as another (the session).
 *
 * Format: base64url( 0x01 | iv (12 bytes) | ciphertext and tag ). Several keys may be configured
 * for rotation: the first seals, every one unseals.
 *
 * No `import "server-only"`: proxy.ts uses this module too. Keys never leave the server.
 */

const VERSION = 1;
const IV_BYTES = 12;
const KEY_BYTES = 32;

export type SealPurpose = "session" | "sign-in";

export interface SealKeys {
  readonly keys: readonly CryptoKey[];
}

const encoder = new TextEncoder();
const decoder = new TextDecoder();

export async function importSealKeys(material: readonly Uint8Array[]): Promise<SealKeys> {
  if (material.length === 0) throw new Error("No sealing key");
  const keys = await Promise.all(
    material.map((bytes) => {
      if (bytes.byteLength !== KEY_BYTES) throw new Error("A sealing key must be 32 bytes");
      return crypto.subtle.importKey("raw", bytes as BufferSource, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
    }),
  );
  return { keys };
}

export async function seal(keys: SealKeys, purpose: SealPurpose, payload: unknown): Promise<string> {
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const ciphertext = new Uint8Array(
    await crypto.subtle.encrypt(
      { name: "AES-GCM", iv, additionalData: encoder.encode(purpose) },
      keys.keys[0]!,
      encoder.encode(JSON.stringify(payload)),
    ),
  );
  const sealed = new Uint8Array(1 + IV_BYTES + ciphertext.byteLength);
  sealed[0] = VERSION;
  sealed.set(iv, 1);
  sealed.set(ciphertext, 1 + IV_BYTES);
  return Buffer.from(sealed).toString("base64url");
}

/** The payload, or null for anything that was not sealed by one of the keys for this purpose. */
export async function unseal(keys: SealKeys, purpose: SealPurpose, value: string | undefined): Promise<unknown> {
  if (value === undefined || value.length === 0 || value.length > 4000 || !/^[A-Za-z0-9_-]+$/.test(value)) return null;
  const sealed = Buffer.from(value, "base64url");
  if (sealed.byteLength < 1 + IV_BYTES + 16 || sealed[0] !== VERSION) return null;
  const iv = sealed.subarray(1, 1 + IV_BYTES);
  const ciphertext = sealed.subarray(1 + IV_BYTES);
  for (const key of keys.keys) {
    try {
      const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv, additionalData: encoder.encode(purpose) }, key, ciphertext);
      return JSON.parse(decoder.decode(plain)) as unknown;
    } catch {
      // Not this key (or tampered with): try the next one.
    }
  }
  return null;
}
