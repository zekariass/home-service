import { isDevelopmentBuild, runtimeVariable } from "@/lib/runtime/environment";

import { importSealKeys, type SealKeys } from "./seal";

/*
 * The keys that seal the website's session and sign-in cookies.
 *
 * HOME_WEBSITE_SESSION_KEYS: one or more 32-byte keys, base64 or base64url, separated by commas.
 * The first seals new cookies; every one opens existing ones, so a key can be rotated by putting
 * the new one first and removing the old one when the longest session has ended. They come from
 * the environment's secret store and are never committed.
 *
 * DEVELOPMENT-ONLY FALLBACK. Without configured keys, `next dev` uses one fixed key derived from a
 * public text, so a developer can sign in without creating a secret. It is used only when both
 * hold: the code was compiled by `next dev` (isDevelopmentBuild, inlined at compile time, so a
 * production build drops it) and the server runs with HOME_WEBSITE_DEVELOPMENT_SESSION_KEY=enabled
 * (set by the committed .env.development, which only `next dev` loads). A production build that
 * is given that same key on purpose refuses it, so a cookie sealed in development never opens there.
 * Without usable keys, no session is read and sign-in shows a configuration error.
 */

export const SESSION_KEYS_VARIABLE = "HOME_WEBSITE_SESSION_KEYS";
export const DEVELOPMENT_SESSION_KEY_FLAG = "HOME_WEBSITE_DEVELOPMENT_SESSION_KEY";

/** Public text, so the key it gives is no secret: development only. */
const DEVELOPMENT_KEY_SEED = "home-website development-only session key: never valid in a production build";

export async function developmentKeyMaterial(): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(DEVELOPMENT_KEY_SEED)));
}

function decodeKey(text: string): Uint8Array | null {
  const trimmed = text.trim();
  if (!/^[A-Za-z0-9+/_-]+={0,2}$/.test(trimmed)) return null;
  const bytes = Buffer.from(trimmed.replace(/-/g, "+").replace(/_/g, "/"), "base64");
  return bytes.byteLength === 32 ? new Uint8Array(bytes) : null;
}

const sameBytes = (a: Uint8Array, b: Uint8Array) => a.byteLength === b.byteLength && a.every((byte, index) => byte === b[index]);

/**
 * The key material to use, or null when sessions cannot work: no keys outside development, a key
 * that is not 32 bytes (fail closed rather than run with part of the configuration), or the
 * development key in a production build.
 */
export async function sessionKeyMaterial(
  env: Readonly<Record<string, string | undefined>> = process.env,
  developmentBuild: boolean = isDevelopmentBuild(),
): Promise<Uint8Array[] | null> {
  const configured = runtimeVariable(SESSION_KEYS_VARIABLE, env)?.trim();
  const developmentKey = await developmentKeyMaterial();
  if (configured) {
    const keys = configured.split(",").map(decodeKey);
    if (keys.some((key) => key === null)) return null;
    const material = keys as Uint8Array[];
    if (!developmentBuild && material.some((key) => sameBytes(key, developmentKey))) return null;
    return material;
  }
  if (developmentBuild && runtimeVariable(DEVELOPMENT_SESSION_KEY_FLAG, env) === "enabled") return [developmentKey];
  return null;
}

let cached: { readonly source: string; readonly keys: Promise<SealKeys | null> } | null = null;

/** The sealing keys of this server, imported once per configuration. */
export function sessionKeys(): Promise<SealKeys | null> {
  const source = `${runtimeVariable(SESSION_KEYS_VARIABLE) ?? ""}|${runtimeVariable(DEVELOPMENT_SESSION_KEY_FLAG) ?? ""}`;
  if (cached === null || cached.source !== source) {
    cached = {
      source,
      keys: sessionKeyMaterial().then((material) => (material === null ? null : importSealKeys(material))),
    };
  }
  return cached.keys;
}
