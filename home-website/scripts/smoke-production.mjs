#!/usr/bin/env node
// CI smoke test (website job, after the build): starts the production build with `next start` and
// checks over HTTP what unit tests cannot, because only the build decides it:
// - the development session key stays shut: the server is started with the development flag on and
//   with the development key itself configured as its key, and must refuse both (sign-in says it
//   is not set up, and a cookie sealed with that key is not read);
// - a form post from another site, or without an Origin, is refused (403);
// - a path without a language is redirected to one, and pages carry their language;
// - the fonts are the website's own files, never Google's; the security headers are sent.
// Usage, after `next build`: node home-website/scripts/smoke-production.mjs
// Exit status 0 when every check passes, 1 otherwise. The server is always stopped.
import { spawn, spawnSync } from "node:child_process";
import { webcrypto as crypto } from "node:crypto";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { fileURLToPath } from "node:url";

const appDirectory = fileURLToPath(new URL("..", import.meta.url));
const require = createRequire(new URL("../package.json", import.meta.url));
const nextBin = require.resolve("next/dist/bin/next");

// lib/session/keys.ts and lib/session/cookies.ts: the public seed of the development key, and the
// production cookie name.
const DEVELOPMENT_KEY_SEED = "home-website development-only session key: never valid in a production build";
const SESSION_COOKIE = "__Host-hs-session";

function freePort() {
  return new Promise((resolve, reject) => {
    const server = createServer();
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

function stop(child) {
  if (child.exitCode !== null || child.signalCode !== null) return;
  if (process.platform === "win32") {
    spawnSync("taskkill", ["/pid", String(child.pid), "/T", "/F"], { stdio: "ignore" });
  } else {
    try {
      process.kill(-child.pid, "SIGTERM");
    } catch {
      child.kill("SIGTERM");
    }
  }
}

async function waitUntilReady(origin, child, output) {
  const deadline = Date.now() + 60_000;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`next start exited with ${child.exitCode}:\n${output.join("")}`);
    try {
      await fetch(`${origin}/en`, { redirect: "manual" });
      return;
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
  throw new Error(`next start did not answer within 60 s:\n${output.join("")}`);
}

/** A session cookie as lib/session/seal.ts writes it, sealed with the development key. */
async function sealedWithDevelopmentKey() {
  const material = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(DEVELOPMENT_KEY_SEED)));
  const key = await crypto.subtle.importKey("raw", material, { name: "AES-GCM" }, false, ["encrypt"]);
  const now = Date.now();
  const payload = {
    sessionId: "01941f6c-8a00-7b2c-8d3e-1a2b3c4d5e6f",
    accountId: "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f",
    market: "ET",
    deviceId: "smoke-test-device",
    refreshToken: "hsrt_smoke-test",
    refreshTokenExpiresAt: now + 86_400_000,
    accessToken: "eyJ.smoke-test",
    accessTokenExpiresAt: now + 600_000,
  };
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: new TextEncoder().encode("session") }, key, new TextEncoder().encode(JSON.stringify(payload))),
  );
  return { material, value: Buffer.concat([Buffer.from([1]), Buffer.from(iv), Buffer.from(ciphertext)]).toString("base64url") };
}

const failures = [];
function check(condition, description) {
  console.log(`${condition ? "ok  " : "FAIL"} ${description}`);
  if (!condition) failures.push(description);
}

const developmentCookie = await sealedWithDevelopmentKey();
const port = await freePort();
const origin = `http://127.0.0.1:${port}`;
const output = [];
const child = spawn(process.execPath, [nextBin, "start", "--hostname", "127.0.0.1", "--port", String(port)], {
  cwd: appDirectory,
  env: {
    ...process.env,
    HOME_WEBSITE_DEVELOPMENT_SESSION_KEY: "enabled",
    HOME_WEBSITE_SESSION_KEYS: Buffer.from(developmentCookie.material).toString("base64"),
    HOME_WEBSITE_DEFAULT_MARKET: "ET",
    // Nothing listens there: the website must answer without the API.
    HOME_SERVICE_API_BASE_URL: "http://127.0.0.1:9",
  },
  detached: process.platform !== "win32",
  stdio: ["ignore", "pipe", "pipe"],
});
child.stdout.on("data", (chunk) => output.push(String(chunk)));
child.stderr.on("data", (chunk) => output.push(String(chunk)));
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => (stop(child), process.exit(1)));

try {
  await waitUntilReady(origin, child, output);

  // 1. Language in the path.
  const root = await fetch(`${origin}/`, { redirect: "manual", headers: { "Accept-Language": "am-ET,am;q=0.9" } });
  check(root.status === 307 && root.headers.get("location")?.endsWith("/am"), `GET / redirects to /am for an Amharic browser (${root.status} ${root.headers.get("location")})`);
  const english = await fetch(`${origin}/en`, { redirect: "manual" });
  const englishHtml = await english.text();
  check(english.status === 200 && englishHtml.includes('<html lang="en"'), `GET /en answers 200 with lang="en" (${english.status})`);
  const amharic = await (await fetch(`${origin}/am`)).text();
  check(amharic.includes('<html lang="am"') && /[\u1200-\u137f]/u.test(amharic), 'GET /am has lang="am" and Ethiopic text');

  // 2. Headers and fonts.
  const csp = english.headers.get("content-security-policy") ?? "";
  for (const directive of ["frame-ancestors 'none'", "base-uri 'self'", "form-action 'self'", "object-src 'none'"]) check(csp.includes(directive), `Content-Security-Policy has ${directive}`);
  check(english.headers.get("x-frame-options") === "DENY", "X-Frame-Options is DENY");
  check(english.headers.get("x-content-type-options") === "nosniff", "X-Content-Type-Options is nosniff");
  check(english.headers.get("referrer-policy") === "no-referrer", "Referrer-Policy is no-referrer");
  check(!english.headers.has("x-powered-by"), "no X-Powered-By header");
  check(/\/_next\/static\/media\/[^"]+\.woff2/.test(englishHtml), "the page preloads a font from the website's own files");
  check(!/fonts\.(googleapis|gstatic)\.com/.test(englishHtml + amharic), "no page refers to Google Fonts");

  // 3. The development key is refused, even when configured as the key.
  const signIn = await (await fetch(`${origin}/en/sign-in`)).text();
  check(signIn.includes("Sign-in is not set up on this website yet."), "sign-in is not set up: the development key and flag are refused");
  check(!signIn.includes('type="tel"'), "sign-in shows no phone form");
  const account = await fetch(`${origin}/en/account`, { redirect: "manual", headers: { Cookie: `${SESSION_COOKIE}=${developmentCookie.value}` } });
  const accountHtml = await account.text();
  check(!accountHtml.includes("Signed in with") && accountHtml.includes("/en/sign-in?next="), "a cookie sealed with the development key is not read: the account sends to sign-in");

  // 4. CSRF: a post from another site, or with no Origin, is refused before any action runs.
  const crossSite = await fetch(`${origin}/en/account/settings`, { method: "POST", redirect: "manual", headers: { Origin: "https://evil.example", "Next-Action": "x" }, body: "x" });
  check(crossSite.status === 403, `a post from another origin is refused (${crossSite.status})`);
  const noOrigin = await fetch(`${origin}/en/account/settings`, { method: "POST", redirect: "manual", headers: { "Next-Action": "x" }, body: "x" });
  check(noOrigin.status === 403, `a post without an Origin is refused (${noOrigin.status})`);
} catch (error) {
  failures.push(String(error?.stack ?? error));
  console.error(error);
} finally {
  stop(child);
}

if (failures.length > 0) {
  console.error(`\nProduction smoke test failed (${failures.length}).`);
  process.exit(1);
}
console.log("\nProduction smoke test passed.");
process.exit(0);
