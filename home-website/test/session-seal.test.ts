import { describe, expect, it } from "vitest";

import { developmentKeyMaterial, sessionKeyMaterial } from "@/lib/session/keys";
import { ACCESS_TOKEN_MAX_LENGTH, openSession, REFRESH_TOKEN_MAX_LENGTH, sealSession } from "@/lib/session/cookies";
import { importSealKeys, MAX_SEALED_LENGTH, seal, SealedValueTooLongError, unseal } from "@/lib/session/seal";

import { NOW, session } from "./fixtures";

const key = (byte: number) => Buffer.alloc(32, byte).toString("base64url");

describe("session keys", () => {
  it("uses the configured keys, the first one first", async () => {
    const material = await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: `${key(1)},${key(2)}` }, false);
    expect(material?.map((bytes) => bytes[0])).toEqual([1, 2]);
  });

  it("fails closed on a key that is not 32 bytes", async () => {
    expect(await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: `${key(1)},short` }, false)).toBeNull();
    expect(await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: Buffer.alloc(16, 1).toString("base64") }, false)).toBeNull();
  });

  it("has no keys in a production build without configuration, even with the development flag", async () => {
    expect(await sessionKeyMaterial({}, false)).toBeNull();
    expect(await sessionKeyMaterial({ HOME_WEBSITE_DEVELOPMENT_SESSION_KEY: "enabled" }, false)).toBeNull();
  });

  it("uses the development key only in a development build with the flag", async () => {
    const development = await developmentKeyMaterial();
    expect(await sessionKeyMaterial({ HOME_WEBSITE_DEVELOPMENT_SESSION_KEY: "enabled" }, true)).toEqual([development]);
    expect(await sessionKeyMaterial({}, true)).toBeNull();
  });

  it("refuses the development key when a production build is given it as a configured key", async () => {
    const development = Buffer.from(await developmentKeyMaterial()).toString("base64");
    expect(await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: development }, false)).toBeNull();
    expect(await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: `${key(1)},${development}` }, false)).toBeNull();
  });
});

describe("sealed cookies", () => {
  it("round-trips a session, and the sealed text shows none of its tokens", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const sealed = await sealSession(keys, session);
    expect(sealed).not.toContain("hsrt_");
    expect(sealed).not.toContain("eyJ");
    expect(Buffer.from(sealed, "base64url").toString("latin1")).not.toContain("refresh");
    expect(await openSession(keys, sealed, NOW)).toEqual(session);
  });

  it("refuses a tampered value, another key and another purpose", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const sealed = await seal(keys, "session", { a: 1 });
    const bytes = Buffer.from(sealed, "base64url");
    bytes[bytes.length - 1] = (bytes[bytes.length - 1] ?? 0) ^ 1;
    expect(await unseal(keys, "session", bytes.toString("base64url"))).toBeNull();
    expect(await unseal(await importSealKeys([Buffer.alloc(32, 8)]), "session", sealed)).toBeNull();
    expect(await unseal(keys, "sign-in", sealed)).toBeNull();
    expect(await unseal(keys, "session", "not base64url!")).toBeNull();
    expect(await unseal(keys, "session", undefined)).toBeNull();
  });

  it("opens a value sealed with an older key after rotation", async () => {
    const old = await importSealKeys([Buffer.alloc(32, 1)]);
    const sealed = await seal(old, "session", { a: 1 });
    const rotated = await importSealKeys([Buffer.alloc(32, 2), Buffer.alloc(32, 1)]);
    expect(await unseal(rotated, "session", sealed)).toEqual({ a: 1 });
  });

  it("does not open a session whose refresh token has expired", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const sealed = await sealSession(keys, session);
    expect(await openSession(keys, sealed, session.refreshTokenExpiresAt + 1)).toBeNull();
  });

  it("does not open a cookie sealed with the development key on a production server", async () => {
    const development = await importSealKeys([await developmentKeyMaterial()]);
    const sealed = await sealSession(development, session);
    const production = await importSealKeys((await sessionKeyMaterial({ HOME_WEBSITE_SESSION_KEYS: key(3) }, false))!);
    expect(await openSession(production, sealed, NOW)).toBeNull();
  });

  it("writes format 2: the version byte, then the sealing key's ID", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const bytes = Buffer.from(await seal(keys, "session", { a: 1 }), "base64url");
    expect(bytes[0]).toBe(2);
    expect(bytes[1]).toBe(keys.keys[0]!.id);
  });

  it("opens with the key the ID names, and refuses a value whose key ID was changed", async () => {
    const rotated = await importSealKeys([Buffer.alloc(32, 2), Buffer.alloc(32, 1)]);
    expect(rotated.keys[0]!.id).not.toBe(rotated.keys[1]!.id);
    const sealed = await seal(await importSealKeys([Buffer.alloc(32, 1)]), "session", { a: 1 });
    expect(await unseal(rotated, "session", sealed)).toEqual({ a: 1 });
    const bytes = Buffer.from(sealed, "base64url");
    bytes[1] = rotated.keys[0]!.id;
    expect(await unseal(rotated, "session", bytes.toString("base64url"))).toBeNull();
  });

  it("still opens a format 1 value (sealed before the key ID was added)", async () => {
    const material = Buffer.alloc(32, 1);
    const key = await crypto.subtle.importKey("raw", material, { name: "AES-GCM" }, false, ["encrypt"]);
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ciphertext = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: new TextEncoder().encode("session") }, key, new TextEncoder().encode(JSON.stringify({ a: 1 })));
    const v1 = Buffer.concat([Buffer.from([1]), Buffer.from(iv), Buffer.from(ciphertext)]).toString("base64url");
    const rotated = await importSealKeys([Buffer.alloc(32, 2), material]);
    expect(await unseal(rotated, "session", v1)).toEqual({ a: 1 });
    expect(await unseal(rotated, "sign-in", v1)).toBeNull();
  });

  it("fits the longest session it accepts in one cookie", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const longest = {
      ...session,
      deviceId: "d".repeat(128),
      refreshToken: "r".repeat(REFRESH_TOKEN_MAX_LENGTH),
      accessToken: "a".repeat(ACCESS_TOKEN_MAX_LENGTH),
      refreshTokenExpiresAt: Number.MAX_SAFE_INTEGER,
      accessTokenExpiresAt: Number.MAX_SAFE_INTEGER,
    };
    const sealed = await sealSession(keys, longest);
    expect(sealed.length).toBeLessThanOrEqual(MAX_SEALED_LENGTH);
    expect(await openSession(keys, sealed, NOW)).toEqual(longest);
  });

  it("refuses to seal a value too long for a cookie, and to open one", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    await expect(seal(keys, "session", { a: "x".repeat(MAX_SEALED_LENGTH) })).rejects.toBeInstanceOf(SealedValueTooLongError);
    expect(await unseal(keys, "session", "A".repeat(MAX_SEALED_LENGTH + 1))).toBeNull();
  });
});
