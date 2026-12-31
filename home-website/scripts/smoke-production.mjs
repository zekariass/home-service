#!/usr/bin/env node
// CI smoke test (website job, after the build): starts the production build with `next start` and
// checks over HTTP what unit tests cannot, because only the build decides it. A fake home-service
// API (obviously fake data only) answers the website's calls. Three servers are started in turn:
//
// A. Configured: a random session key (not the development key), HOME_WEBSITE_ORIGIN, the fake API.
//    - a session sealed with that key opens the account (200, the customer's own page), the header
//      shows the account, and sign-in offers the phone form: the build did not store "signed out"
//      or "not set up" for every visitor;
//    - sign-out revokes the session at identity and deletes the cookie as a browser applies it
//      (Secure, Path=/, the __Host- name);
//    - CSRF: a post from another origin, or with none, is refused (403) on every path, static files
//      included, and runs no action; the same post from the website's origin does run it;
//    - the visit page shows the check-in code to the signed-in customer only, and is sent with
//      Cache-Control private, no-store (P1.W1b);
//    - the account without a session redirects to sign-in with a real 307, which a browser follows
//      without JavaScript; an account record that does not exist says so in the page as sent;
//    - sign-in without JavaScript: the phone and code steps arrive complete, a plain post of each
//      signs in and returns to `next`, errors are in the page as sent, and sign-in's own redirects
//      are real ones;
//    - paying an invoice (P1.W1c): the checkout and the waiting screen arrive complete (nothing
//      streamed in later, which only a script would show), as do the settings forms; the checkout
//      is sent with no-store, the billing calls carry the
//      website's service key and the customer's address, the pay form works without JavaScript
//      (a plain post starts the attempt with the page's Idempotency-Key and the number in E.164),
//      the waiting page refreshes itself without JavaScript, a card post without JavaScript ends
//      on this website (never a cross-origin redirect, which form-action 'self' would block), and
//      no phone number reaches the log; the gateway's return answers with no-referrer;
//    - the payment-link checkout (P1.D3): opening `/pay/<token>` only moves the token into an
//      HttpOnly, Secure, SameSite=Lax cookie for /pay and answers 303 to a page without it, calling
//      no API operation; the checkout arrives complete (nothing streamed), loads nothing from
//      another site and stays within its JavaScript budget; the token goes to the API in POST
//      bodies only; the pay form, the waiting page and the gateway's return work without
//      JavaScript; and no token or phone number reaches the log;
//    - languages, fonts and the security headers (HSTS included).
// B. The development key configured as the key, with the development flag on: sign-in is not set
//    up, and a cookie sealed with that key does not open the account (A proves the same check
//    passes for a usable key).
// C. No HOME_WEBSITE_ORIGIN: the server refuses to start.
// D, E. No HOME_WEBSITE_SERVICE_KEY, then no HOME_WEBSITE_CLIENT_IP_HEADER: the server refuses to
//    start (the API would rate-limit every customer as one address).
//
// Usage, after `next build`: node home-website/scripts/smoke-production.mjs
// Exit status 0 when every check passes, 1 otherwise. Every server is always stopped.
import { spawn, spawnSync } from "node:child_process";
import { createHash, webcrypto as crypto } from "node:crypto";
import { createServer as createHttpServer, request as httpRequest } from "node:http";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { fileURLToPath } from "node:url";
import { gzipSync } from "node:zlib";

const appDirectory = fileURLToPath(new URL("..", import.meta.url));
const require = createRequire(new URL("../package.json", import.meta.url));
const nextBin = require.resolve("next/dist/bin/next");

// lib/session/keys.ts, lib/session/seal.ts and lib/session/cookies.ts: the public seed of the
// development key, the seal format (2) and the production cookie names.
const DEVELOPMENT_KEY_SEED = "home-website development-only session key: never valid in a production build";
const SESSION_COOKIE = "__Host-hs-session";
const SIGN_IN_COOKIE = "__Host-hs-sign-in";
const encoder = new TextEncoder();

const FAKE_NAME = "Fakename";
const FAKE_PHONE = "+251900000001";
// A sign-in without JavaScript: the code identity accepts, and the tokens it answers with (fake).
const FAKE_OTP = "246810";
// The fake identity's wait before a code may be sent again to the same phone (identity.yaml
// resendAvailableAt): short, so the smoke can press resend before and after it.
const FAKE_RESEND_MS = 2_000;
const FAKE_CHALLENGE_ID = "01942a10-0000-7a00-8000-000000000901";
const FAKE_SIGN_IN_ACCESS = "eyJ.smoke-sign-in-access";
const FAKE_SIGN_IN_REFRESH = "hsrt_smoke-sign-in";
const FAKE_VISIT_ID = "01942a10-0000-7a00-8000-000000000701";
const FAKE_CHECK_IN_CODE = "4829";
const FAKE_INVOICE_ID = "01942a10-0000-7a00-8000-000000000601";
const FAKE_ATTEMPT_ID = "01942a10-0000-7a00-8000-000000000801";
const FAKE_SERVICE_KEY = "test-website-service-key-not-a-secret-00001";
const FAKE_CLIENT_IP = "192.0.2.10";
const FAKE_GATEWAY_URL = "https://checkout.example.test/pay/fake-session";
const FAKE_LINK_TOKEN = `pl_smoke_${"Fake0".repeat(8)}`;
const LINK_COOKIE = "__Secure-hs-pay-link";
// features/payment-link/token.ts tokenFingerprint: the first 8 bytes of the token's SHA-256.
const FAKE_LINK_FINGERPRINT = createHash("sha256").update(FAKE_LINK_TOKEN, "utf8").digest().subarray(0, 8).toString("base64url");
// The most JavaScript, gzipped, the payment-link checkout may load (P1.D3 "minimal JavaScript"):
// measured at 209 KiB, React and the Next.js runtime plus the shared message catalogue, which every
// client component of the website imports whole (follow-up: one catalogue per namespace).
const LINK_SCRIPT_BUDGET_GZIP = 230 * 1024;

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

const children = new Set();
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => (children.forEach(stop), process.exit(1)));

/** Starts `next start` on a free port with the environment `env(origin)` gives. */
async function startWebsite(env) {
  const port = await freePort();
  const origin = `http://127.0.0.1:${port}`;
  const output = [];
  const child = spawn(process.execPath, [nextBin, "start", "--hostname", "127.0.0.1", "--port", String(port)], {
    cwd: appDirectory,
    env: { ...process.env, HOME_WEBSITE_SESSION_KEYS: "", HOME_WEBSITE_ORIGIN: "", HOME_WEBSITE_DEVELOPMENT_SESSION_KEY: "", ...env(origin) },
    detached: process.platform !== "win32",
    stdio: ["ignore", "pipe", "pipe"],
  });
  children.add(child);
  child.stdout.on("data", (chunk) => output.push(String(chunk)));
  child.stderr.on("data", (chunk) => output.push(String(chunk)));
  const exited = new Promise((resolve) => child.once("exit", (code) => resolve(code)));
  return { origin, child, output, exited, stop: () => stop(child) };
}

async function waitUntilReady(website) {
  const deadline = Date.now() + 60_000;
  while (Date.now() < deadline) {
    if (website.child.exitCode !== null) throw new Error(`next start exited with ${website.child.exitCode}:\n${website.output.join("")}`);
    try {
      await fetch(`${website.origin}/en`, { redirect: "manual" });
      return;
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
  throw new Error(`next start did not answer within 60 s:\n${website.output.join("")}`);
}

/** The fake API: just enough for the account, the header and sign-out. Records what was called. */
async function startFakeApi() {
  const port = await freePort();
  const calls = [];
  const market = { code: "ET", name: "Ethiopia", timeZone: "Africa/Addis_Ababa", defaultCurrency: { code: "ETB" }, languages: [{ code: "am", name: "Amharic" }, { code: "en", name: "English" }] };
  const profile = { id: "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f", marketCode: "ET", firstName: FAKE_NAME, lastName: "Testperson", email: null, phoneNumber: FAKE_PHONE, language: "en", calendarDisplay: "GREGORIAN", showLocalTime: false, lockVersion: 1, createdAt: "2026-12-01T00:00:00Z" };
  const money = (amount) => ({ amount, currency: "ETB" });
  const wallet = { code: "fake-wallet", group: "MOBILE_MONEY", names: [{ language: "en", name: "Example wallet (fake)" }], customerAction: "APPROVE_ON_PHONE", requiresPhoneNumber: true };
  const card = { code: "fake-card", group: "CARD", names: [{ language: "en", name: "Example card (fake)" }], customerAction: "REDIRECT", requiresPhoneNumber: false };
  const attempt = { id: FAKE_ATTEMPT_ID, status: "AWAITING_CUSTOMER_ACTION", method: "fake-wallet", customerAction: "APPROVE_ON_PHONE", amount: money("8370.00"), phoneNumberMasked: "+**********19", customerActionExpiresAt: "2099-01-01T00:00:00Z", createdAt: "2027-01-05T07:00:00Z" };
  const checkout = {
    marketCode: "ET",
    invoice: { id: FAKE_INVOICE_ID, number: "INV-EXAMPLE-0001", kind: "PERIOD", status: "DUE", total: money("8370.00"), balance: money("8370.00"), lines: [] },
    state: "PAYABLE",
    amountToPay: money("8370.00"),
    attempts: [],
    methods: [wallet, card],
  };
  const lastCodeSent = new Map();
  const server = createHttpServer((request, response) => {
    const chunks = [];
    request.on("data", (chunk) => chunks.push(chunk));
    request.on("end", () => {
      const path = new URL(request.url, "http://fake").pathname;
      calls.push({
        method: request.method,
        path,
        authorization: request.headers.authorization ?? null,
        serviceKey: request.headers["x-service-key"] ?? null,
        clientIp: request.headers["x-client-ip"] ?? null,
        idempotencyKey: request.headers["idempotency-key"] ?? null,
        body: Buffer.concat(chunks).toString("utf8"),
      });
      const send = (status, body) => {
        response.writeHead(status, { "content-type": status >= 400 ? "application/problem+json" : "application/json", "x-correlation-id": "fake-correlation" });
        response.end(body === undefined ? "" : JSON.stringify(body));
      };
      if (path === "/api/v1/markets") return send(200, { items: [market] });
      if (path.endsWith("/cities")) return send(200, { items: [] });
      if (path.endsWith("/address-schema")) return send(200, { fields: [] });
      if (path === "/api/v1/customer/profile") return send(200, profile);
      if (path === "/api/v1/customer/addresses") return send(200, { items: [] });
      if (path === "/api/v1/customer/data-requests") return send(200, { items: [] });
      // P1.W1b: one visit on the way, with its check-in code (fake values).
      if (path === `/api/v1/visits/${FAKE_VISIT_ID}`) return send(200, { occurrenceId: FAKE_VISIT_ID, occurrenceStatus: "EN_ROUTE", startsAt: "2027-01-12T05:00:00Z", endsAt: "2027-01-12T09:00:00Z", timeZone: "Africa/Addis_Ababa", providers: [{ firstName: "Example", role: "LEAD" }], completionPhotoConsent: { granted: false }, rating: { rated: false, canRate: false } });
      if (path === `/api/v1/visits/${FAKE_VISIT_ID}/check-in-code`) return send(200, { code: FAKE_CHECK_IN_CODE, qrValue: "Zm9yLWV4YW1wbGVzLW9ubHktZmFrZQ", validFrom: "2027-01-12T04:30:00Z", validUntil: "2027-01-12T09:30:00Z" });
      // P1.W1c: one invoice to pay, and the attempt its payment starts (fake values).
      if (path === `/api/v1/invoices/${FAKE_INVOICE_ID}/checkout`) return send(200, checkout);
      if (path === `/api/v1/invoices/${FAKE_INVOICE_ID}/payment-attempts` && request.method === "POST") {
        const started = JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}");
        // A card (REDIRECT) start answers with the gateway's page on another origin.
        const shown = started.method === "fake-card" ? { ...attempt, method: "fake-card", customerAction: "REDIRECT", checkoutUrl: FAKE_GATEWAY_URL, phoneNumberMasked: undefined, customerActionExpiresAt: undefined } : attempt;
        return send(201, { attempt: shown, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 });
      }
      if (path === `/api/v1/payment-attempts/${FAKE_ATTEMPT_ID}` || (path === `/api/v1/payment-attempts/${FAKE_ATTEMPT_ID}/return` && request.method === "POST")) return send(200, { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 });
      if (path === "/api/v1/markets/ET/payment-methods") return send(200, { items: [wallet] });
      // P1.D3: the same invoice through a payment link; the token must arrive in the body.
      if (path.startsWith("/api/v1/payment-links/")) {
        const linkBody = (() => {
          try {
            return JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}");
          } catch {
            return {};
          }
        })();
        if (request.method !== "POST" || linkBody.token !== FAKE_LINK_TOKEN) return send(404, { status: 404 });
        if (path === "/api/v1/payment-links/checkout") return send(200, { link: { expiresAt: "2099-01-01T00:00:00Z" }, checkout });
        if (path === "/api/v1/payment-links/attempts") {
          const shown = linkBody.method === "fake-card" ? { ...attempt, method: "fake-card", customerAction: "REDIRECT", checkoutUrl: FAKE_GATEWAY_URL, phoneNumberMasked: undefined, customerActionExpiresAt: undefined } : attempt;
          return send(201, { attempt: shown, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 });
        }
        if (path === `/api/v1/payment-links/attempts/${FAKE_ATTEMPT_ID}/status` || path === `/api/v1/payment-links/attempts/${FAKE_ATTEMPT_ID}/return`) return send(200, { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 });
      }
      if (path === "/api/v1/auth/sessions/current" && request.method === "DELETE") return (response.writeHead(204), response.end());
      if (path === "/api/v1/auth/otp/challenges" && request.method === "POST") {
        const now = Date.now();
        const phoneNumber = (() => {
          try {
            return String(JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}").phoneNumber);
          } catch {
            return "";
          }
        })();
        // As identity: a new code for the same phone before resendAvailableAt is answered 429.
        const resendAt = (lastCodeSent.get(phoneNumber) ?? 0) + FAKE_RESEND_MS;
        if (now < resendAt) {
          response.writeHead(429, { "content-type": "application/problem+json", "x-correlation-id": "fake-correlation", "retry-after": String(Math.ceil((resendAt - now) / 1000)) });
          return response.end(JSON.stringify({ status: 429 }));
        }
        lastCodeSent.set(phoneNumber, now);
        return send(201, { challengeId: FAKE_CHALLENGE_ID, codeLength: 6, expiresAt: new Date(now + 600_000).toISOString(), resendAvailableAt: new Date(now + FAKE_RESEND_MS).toISOString() });
      }
      if (path === "/api/v1/auth/otp/verifications" && request.method === "POST") {
        const verification = JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}");
        if (verification.challengeId !== FAKE_CHALLENGE_ID || verification.code !== FAKE_OTP) return send(401, { status: 401 });
        return send(200, { tokenType: "Bearer", accessToken: FAKE_SIGN_IN_ACCESS, expiresIn: 600, refreshToken: FAKE_SIGN_IN_REFRESH, refreshTokenExpiresAt: "2099-01-01T00:00:00Z", sessionId: "01942a10-0000-7a00-8000-000000000902", accountId: profile.id, accountType: "CUSTOMER" });
      }
      send(404, { status: 404 });
    });
  });
  await new Promise((resolve) => server.listen(port, "127.0.0.1", resolve));
  return { baseUrl: `http://127.0.0.1:${port}`, calls, close: () => new Promise((resolve) => server.close(resolve)) };
}

async function keyId(material) {
  const label = encoder.encode("home-website seal key id\0");
  return new Uint8Array(await crypto.subtle.digest("SHA-256", Buffer.concat([Buffer.from(label), Buffer.from(material)])))[0];
}

/** A session cookie as lib/session/seal.ts writes it (format 2), sealed with the given key. */
async function sealedSession(material) {
  const key = await crypto.subtle.importKey("raw", material, { name: "AES-GCM" }, false, ["encrypt"]);
  const header = Buffer.from([2, await keyId(material)]);
  const now = Date.now();
  const payload = {
    sessionId: "01941f6c-8a00-7b2c-8d3e-1a2b3c4d5e6f",
    accountId: "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f",
    market: "ET",
    deviceId: "smoke-test-device",
    refreshToken: "hsrt_smoke-test",
    refreshTokenExpiresAt: now + 86_400_000,
    accessToken: "eyJ.smoke-test-access",
    accessTokenExpiresAt: now + 600_000,
  };
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const additionalData = Buffer.concat([Buffer.from(encoder.encode("session")), header]);
  const ciphertext = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData }, key, encoder.encode(JSON.stringify(payload))));
  return Buffer.concat([header, Buffer.from(iv), Buffer.from(ciphertext)]).toString("base64url");
}

/** A raw HTTP request: the path is sent exactly as given (fetch would resolve "/am/../icons/x"). */
function rawRequest(origin, { method = "GET", path, headers = {}, body }) {
  const url = new URL(origin);
  return new Promise((resolve, reject) => {
    const request = httpRequest({ host: url.hostname, port: url.port, method, path, headers }, (response) => {
      const chunks = [];
      response.on("data", (chunk) => chunks.push(chunk));
      response.on("end", () => resolve({ status: response.statusCode, headers: response.headers, body: Buffer.concat(chunks).toString("utf8") }));
    });
    request.on("error", reject);
    request.end(body);
  });
}

/** A form post's body and content type, as a browser without JavaScript sends a server action. */
async function actionForm(actionField, values) {
  const form = new FormData();
  form.append(actionField, "");
  for (const [name, value] of Object.entries(values)) form.append(name, value);
  const encoded = new Response(form);
  return { body: Buffer.from(await encoded.arrayBuffer()), contentType: encoded.headers.get("content-type") };
}

const unescapeHtml = (value) => value.replace(/&quot;/g, '"').replace(/&#x27;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");

/** The hidden fields of the form whose HTML contains `marker`, as a browser without JavaScript posts them. */
function hiddenFieldsOf(html, marker) {
  for (const form of html.match(/<form[\s\S]*?<\/form>/g) ?? []) {
    if (!form.includes(marker)) continue;
    return [...form.matchAll(/<input type="hidden" name="([^"]+)"(?: value="([^"]*)")?/g)].map(([, name, value]) => [unescapeHtml(name), unescapeHtml(value ?? "")]);
  }
  return null;
}

/** The `$ACTION_ID_…` field of the form whose HTML contains `marker`. */
function actionFieldOf(html, marker) {
  for (const form of html.match(/<form[\s\S]*?<\/form>/g) ?? []) {
    const field = form.match(/name="(\$ACTION_ID_[0-9a-f]+)"/)?.[1];
    if (field && form.includes(marker)) return field;
  }
  return null;
}

const failures = [];
function check(condition, description) {
  console.log(`${condition ? "ok  " : "FAIL"} ${description}`);
  if (!condition) failures.push(description);
}

const api = await startFakeApi();
const sessionKey = crypto.getRandomValues(new Uint8Array(32));
const developmentKey = new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(DEVELOPMENT_KEY_SEED)));
const common = { HOME_WEBSITE_DEFAULT_MARKET: "ET", HOME_SERVICE_API_BASE_URL: api.baseUrl };

try {
  // ---------- A. Configured.
  const a = await startWebsite((origin) => ({
    ...common,
    HOME_WEBSITE_SESSION_KEYS: Buffer.from(sessionKey).toString("base64url"),
    HOME_WEBSITE_ORIGIN: origin,
    HOME_WEBSITE_SERVICE_KEY: FAKE_SERVICE_KEY,
    HOME_WEBSITE_CLIENT_IP_HEADER: "x-real-ip",
  }));
  try {
    await waitUntilReady(a);
    const { origin } = a;
    const cookie = `${SESSION_COOKIE}=${await sealedSession(sessionKey)}`;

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
    // Referrer-Policy same-origin, never no-referrer on a page: under no-referrer Chrome sends
    // `Origin: null` with a form posted without JavaScript, which the CSRF check refuses (403), so
    // every form without JavaScript would fail. This harness sends Origin itself and cannot show
    // what a browser sends, so it checks the policy that decides it, on every kind of page, and
    // that a post with `Origin: null` is still refused.
    check(english.headers.get("referrer-policy") === "same-origin", `Referrer-Policy is same-origin (${english.headers.get("referrer-policy")})`);
    check(/^max-age=\d{8,}; includeSubDomains$/.test(english.headers.get("strict-transport-security") ?? ""), `Strict-Transport-Security is sent (${english.headers.get("strict-transport-security")})`);
    check(!english.headers.has("x-powered-by"), "no X-Powered-By header");
    check(/\/_next\/static\/media\/[^"]+\.woff2/.test(englishHtml), "the page preloads a font from the website's own files");
    check(!/fonts\.(googleapis|gstatic)\.com/.test(englishHtml + amharic), "no page refers to Google Fonts");

    // 3. A signed-in customer gets their own pages: nothing visitor-dependent was fixed at build time.
    for (const locale of ["en", "am"]) {
      const account = await fetch(`${origin}/${locale}/account`, { redirect: "manual", headers: { Cookie: cookie } });
      const html = await account.text();
      check(account.status === 200 && html.includes(FAKE_NAME) && !html.includes(`/${locale}/sign-in?next=`), `GET /${locale}/account with a session answers 200 with the customer's own page (${account.status})`);
      check(!html.includes("hsrt_smoke-test") && !html.includes("eyJ.smoke-test-access"), `GET /${locale}/account shows no token`);
    }
    const signedInHome = await (await fetch(`${origin}/en`, { headers: { Cookie: cookie } })).text();
    check(signedInHome.includes("My account") && !englishHtml.includes("My account"), "the header shows the account to a signed-in customer only");
    // A real redirect, which a browser follows without JavaScript (proxy.ts). A redirect thrown while
    // the page renders comes after the response has begun: a 200 that only a script redirects.
    const sendsToSignIn = (response, path) => response.status === 307 && response.headers.get("location")?.endsWith(`/en/sign-in?next=${encodeURIComponent(path)}`) === true;
    const signedOut = await fetch(`${origin}/en/account`, { redirect: "manual" });
    check(sendsToSignIn(signedOut, "/en/account") && !(await signedOut.text()).includes(FAKE_NAME), `the account without a session redirects to sign-in, returning to it (${signedOut.status} ${signedOut.headers.get("location")})`);
    // The check-in code (P1.W1b) is the signed-in customer's only, and its page is never stored by a cache.
    const visitPath = `/en/account/visits/${FAKE_VISIT_ID}`;
    const visitPage = await fetch(`${origin}${visitPath}`, { redirect: "manual", headers: { Cookie: cookie } });
    const visitHtml = await visitPage.text();
    const visitCache = visitPage.headers.get("cache-control") ?? "";
    check(visitPage.status === 200 && visitHtml.includes(FAKE_CHECK_IN_CODE.split("").join(" ")), `GET ${visitPath} with a session shows the check-in code (${visitPage.status})`);
    check(/\bno-store\b/.test(visitCache) && /\bprivate\b/.test(visitCache), `the visit page with the check-in code is sent with Cache-Control private, no-store (${visitCache})`);
    const visitSignedOut = await fetch(`${origin}${visitPath}`, { redirect: "manual" });
    check(sendsToSignIn(visitSignedOut, visitPath) && !(await visitSignedOut.text()).includes(FAKE_CHECK_IN_CODE.split("").join(" ")), `the visit page without a session redirects to sign-in and shows no code (${visitSignedOut.status})`);
    const paySignedOut = await fetch(`${origin}/en/account/invoices/${FAKE_INVOICE_ID}/pay`, { redirect: "manual" });
    check(sendsToSignIn(paySignedOut, `/en/account/invoices/${FAKE_INVOICE_ID}/pay`), `the checkout without a session redirects to sign-in, returning to it (${paySignedOut.status})`);
    // Content of a <Suspense> boundary that was not ready when the page began is sent later, hidden:
    // <template id="B:…"> marks its place, <div hidden id="S:…"> after the page holds it, and only a
    // script moves it in. Without JavaScript it never shows, and a slow phone shows it only after
    // the scripts have run.
    const streamed = (html) => html.includes("<!--$?-->") || /<template id="B:/.test(html) || /<div hidden id="S:/.test(html);
    // `marker` is in the page as sent, before any block streamed in later, and not only in a
    // script (the page's data for React repeats its text in <script> tags).
    const shownWithoutScript = (html, marker) => {
      const page = html.replace(/<script\b[^>]*>[\s\S]*?<\/script>/g, "");
      const at = page.indexOf(marker);
      const hidden = page.search(/<div hidden id="S:/);
      return at !== -1 && (hidden === -1 || at < hidden);
    };
    // P1.W1c: paying an invoice from the account, without JavaScript.
    const payPath = `/en/account/invoices/${FAKE_INVOICE_ID}/pay`;
    const payPage = await fetch(`${origin}${payPath}`, { headers: { Cookie: cookie, "x-real-ip": FAKE_CLIENT_IP } });
    const payHtml = await payPage.text();
    const payCache = payPage.headers.get("cache-control") ?? "";
    check(payPage.status === 200 && payHtml.includes('name="expectedAmount" value="8370.00"'), `GET ${payPath} with a session shows the pay form with the API's amount (${payPage.status})`);
    check(/\bno-store\b/.test(payCache) && /\bprivate\b/.test(payCache) && payPage.headers.get("referrer-policy") === "same-origin", `the checkout is sent with Cache-Control private, no-store and Referrer-Policy same-origin (${payCache})`);
    const checkoutCall = api.calls.findLast((call) => call.path === `/api/v1/invoices/${FAKE_INVOICE_ID}/checkout`);
    check(checkoutCall?.serviceKey === FAKE_SERVICE_KEY && checkoutCall?.clientIp === FAKE_CLIENT_IP, "the checkout call carries the website's service key and the customer's address");
    const payFields = hiddenFieldsOf(payHtml, 'name="expectedAmount"');
    const payKey = payFields?.find(([name]) => name === "idempotencyKey")?.[1];
    check(payFields !== null && /^[0-9a-f-]{36}$/.test(payKey ?? ""), "the pay form carries one Idempotency-Key for the page");
    const payForm = new FormData();
    for (const [name, value] of payFields ?? []) payForm.append(name, value);
    payForm.append("method", "fake-wallet");
    payForm.append("phone", "0900 000 019");
    const payBody = new Response(payForm);
    const payBytes = Buffer.from(await payBody.arrayBuffer());
    const paid = await rawRequest(origin, {
      method: "POST",
      path: payPath,
      headers: { Origin: origin, Cookie: cookie, "Content-Type": payBody.headers.get("content-type"), "Content-Length": payBytes.length },
      body: payBytes,
    });
    const attemptPath = `/en/account/invoices/${FAKE_INVOICE_ID}/payments/${FAKE_ATTEMPT_ID}`;
    check(paid.status === 303 && paid.headers.location === attemptPath, `the pay form posted without JavaScript starts the payment and shows the waiting screen (${paid.status} ${paid.headers.location})`);
    const startCall = api.calls.findLast((call) => call.method === "POST" && call.path === `/api/v1/invoices/${FAKE_INVOICE_ID}/payment-attempts`);
    const startBody = startCall === undefined ? {} : JSON.parse(startCall.body || "{}");
    check(startCall?.idempotencyKey === payKey && startBody.phoneNumber === "+251900000019" && startBody.expectedAmount?.amount === "8370.00" && startBody.acknowledgeEarlierAttemptAwaiting === false, "it sends the page's key, the shown amount and the number in E.164");
    const waiting = await fetch(`${origin}${attemptPath}`, { headers: { Cookie: cookie } });
    const waitingHtml = await waiting.text();
    check(waiting.headers.get("referrer-policy") === "same-origin", "the waiting screen is sent with Referrer-Policy same-origin");
    check(waiting.status === 200 && waitingHtml.includes('<noscript><meta http-equiv="refresh" content="5"></noscript>') && waitingHtml.includes('role="timer"'), `the waiting screen counts down and refreshes itself without JavaScript (${waiting.status})`);
    check(/\bno-store\b/.test(waiting.headers.get("cache-control") ?? ""), "the waiting screen is sent with no-store");
    // Coming back from the gateway's page: the return route records the return and shows the
    // waiting screen, with no-referrer (next.config.ts), so the gateway's address goes nowhere.
    const accountBack = await rawRequest(origin, { path: `${attemptPath}/return?gatewayRef=fake`, headers: { Cookie: cookie } });
    const accountReturnCall = api.calls.findLast((call) => call.method === "POST" && call.path === `/api/v1/payment-attempts/${FAKE_ATTEMPT_ID}/return`);
    check(accountBack.status === 303 && accountBack.headers.location === attemptPath && accountReturnCall !== undefined, `coming back from the gateway to the account records the return and shows the waiting screen (${accountBack.status} ${accountBack.headers.location})`);
    check(accountBack.headers["referrer-policy"] === "no-referrer" && /\bno-store\b/.test(accountBack.headers["cache-control"] ?? ""), `and answers with Referrer-Policy no-referrer and no-store (${accountBack.headers["referrer-policy"]})`);
    check(!a.output.join("").includes("900000019") && !a.output.join("").includes(FAKE_SERVICE_KEY), "the website's log has no phone number and no service key");
    // A card (REDIRECT) post without JavaScript: the CSP's form-action 'self' also covers the
    // redirects after a form post, so the answer must stay on this website (its waiting screen
    // links to the gateway), never a Location on the gateway's origin.
    const cardForm = new FormData();
    for (const [name, value] of payFields ?? []) cardForm.append(name, name === "idempotencyKey" ? crypto.randomUUID() : value);
    cardForm.append("method", "fake-card");
    const cardBody = new Response(cardForm);
    const cardBytes = Buffer.from(await cardBody.arrayBuffer());
    const cardPaid = await rawRequest(origin, {
      method: "POST",
      path: payPath,
      headers: { Origin: origin, Cookie: cookie, "Content-Type": cardBody.headers.get("content-type"), "Content-Length": cardBytes.length },
      body: cardBytes,
    });
    check(cardPaid.status === 303 && cardPaid.headers.location === attemptPath, `a card payment posted without JavaScript ends on this website's waiting screen, never a cross-origin Location (${cardPaid.status} ${cardPaid.headers.location})`);
    check(/form-action 'self'/.test(english.headers.get("content-security-policy") ?? ""), "with the CSP's form-action 'self' unchanged");

    // P1.D3: the payment-link checkout, without JavaScript.
    const callsBeforeLink = api.calls.length;
    const opened = await rawRequest(origin, { path: `/pay/${FAKE_LINK_TOKEN}`, headers: { "Accept-Language": "en" } });
    const linkCookieHeader = [opened.headers["set-cookie"] ?? []].flat().find((value) => value.startsWith(`${LINK_COOKIE}=`)) ?? "";
    const linkCookieAttributes = linkCookieHeader.toLowerCase().split(/;\s*/);
    check(opened.status === 303 && opened.headers.location === "/pay/en/checkout", `GET /pay/<token> answers 303 to the checkout, whose address has no token (${opened.status} ${opened.headers.location})`);
    check(
      linkCookieHeader.startsWith(`${LINK_COOKIE}=${FAKE_LINK_TOKEN};`) && ["path=/pay", "httponly", "secure", "samesite=lax"].every((part) => linkCookieAttributes.includes(part)) && !/max-age|expires/.test(linkCookieHeader.toLowerCase()),
      `and keeps the token in an HttpOnly, Secure, SameSite=Lax session cookie for /pay (${linkCookieHeader.replace(FAKE_LINK_TOKEN, "<token>")})`,
    );
    check(/\bno-store\b/.test(opened.headers["cache-control"] ?? "") && opened.headers["referrer-policy"] === "no-referrer", `with no-store and Referrer-Policy no-referrer, not the pages' same-origin (${opened.headers["referrer-policy"]})`);
    check(api.calls.length === callsBeforeLink, "opening the link calls no API operation (a link-preview bot changes nothing)");
    const linkCookie = `${LINK_COOKIE}=${FAKE_LINK_TOKEN}`;
    const linkPage = await fetch(`${origin}/pay/en/checkout`, { headers: { Cookie: linkCookie, "x-real-ip": FAKE_CLIENT_IP } });
    const linkHtml = await linkPage.text();
    const linkCache = linkPage.headers.get("cache-control") ?? "";
    check(linkPage.status === 200 && linkHtml.includes('name="expectedAmount" value="8370.00"'), `GET /pay/en/checkout with the link's cookie shows the pay form with the API's amount (${linkPage.status})`);
    check(/\bno-store\b/.test(linkCache) && linkPage.headers.get("referrer-policy") === "same-origin", `the link's checkout is sent with no-store and Referrer-Policy same-origin (${linkCache})`);
    check(!/<meta name="referrer" content="(?!same-origin")/.test(linkHtml), "and no <meta name=\"referrer\"> on it asks for less (a browser would send Origin: null with its form)");
    check(!streamed(linkHtml), "the link's checkout arrives complete, with nothing streamed in later (it works without JavaScript)");
    // The same for the account's checkout and waiting screen (app/[locale]/account/layout.tsx).
    check(!streamed(payHtml) && shownWithoutScript(payHtml, 'name="expectedAmount" value="8370.00"'), "the account's checkout arrives complete: its pay form is in the page as sent, not in a hidden block streamed in later");
    check(
      !streamed(waitingHtml) && shownWithoutScript(waitingHtml, 'role="timer"') && shownWithoutScript(waitingHtml, '<noscript><meta http-equiv="refresh" content="5"></noscript>'),
      "the account's waiting screen arrives complete: its status and its refresh are in the page as sent",
    );
    // A record named by something that is not an ID, or one the API does not know: the page says
    // "Page not found" in the page as sent, not indexed (features/shell/NotFoundView.tsx). The
    // status stays 200: with Cache Components a 404 comes only with notFound(), whose document has
    // an empty body that a script fills in, blank without JavaScript. (Such a page is done before
    // the header's market and account parts, which may then stream in later: their placeholders
    // show until then, so only the page's own content is checked here.)
    for (const [path, what] of [
      ["/en/account/invoices/not-a-uuid", "an invoice address with no ID"],
      [`/en/account/invoices/${FAKE_INVOICE_ID}/payments/not-an-id`, "an attempt address with no ID"],
      ["/en/account/invoices/01942a10-0000-7a00-8000-0000000006ff", "an invoice the API does not know"],
    ]) {
      const missing = await rawRequest(origin, { path, headers: { Cookie: cookie } });
      check(
        missing.status === 200 && shownWithoutScript(missing.body, '<h1 class="text-title-l">Page not found</h1>') && /<meta name="robots" content="noindex/.test(missing.body),
        `${what} shows "Page not found" in the page as sent, not indexed (${missing.status})`,
      );
    }
    // Control: the detector finds streaming where it happens, so the checks above pass because the
    // pages arrive complete. React's own markup for a boundary streamed in later (react-dom/server):
    const streamedFixture = '<main><!--$?--><template id="B:0"></template><p>Loading</p><!--/$--></main><div hidden id="S:0"><form><input type="tel"/></form></div><script>$RC("B:0","S:0")</script>';
    check(streamed(streamedFixture) && !shownWithoutScript(streamedFixture, 'type="tel"') && shownWithoutScript(streamedFixture, "Loading"), "control: a page streamed inside <Suspense> is detected, its content hidden and its fallback shown");
    check(!/(?:src|href|action)="(?:https?:)?\/\//.test(linkHtml), "the link's checkout loads nothing from another site");
    check(!linkHtml.includes(FAKE_LINK_TOKEN), "the link's checkout does not contain the token");
    const linkCheckoutCall = api.calls.findLast((call) => call.path === "/api/v1/payment-links/checkout");
    check(linkCheckoutCall?.serviceKey === FAKE_SERVICE_KEY && linkCheckoutCall?.clientIp === FAKE_CLIENT_IP && JSON.parse(linkCheckoutCall.body || "{}").token === FAKE_LINK_TOKEN, "the link's checkout call carries the token in its body, the service key and the customer's address");
    const missing = await (await fetch(`${origin}/pay/en/checkout`)).text();
    check(missing.includes("Open your payment link again") && !missing.includes('name="expectedAmount"'), "the link's checkout without the cookie asks to open the link again");

    // The JavaScript the link's checkout loads: the pay form, the poller and the runtime they need.
    // None blocks rendering (all async; the page is complete HTML and its forms post without it),
    // and the polyfills a modern browser skips (nomodule) are not counted.
    const scriptTags = [...linkHtml.matchAll(/<script\b[^>]*\bsrc="([^"]+)"[^>]*>/g)];
    const loaded = scriptTags.filter(([tag]) => !/\bnoModule\b/i.test(tag));
    let scriptBytes = 0;
    let scriptGzipBytes = 0;
    for (const [, src] of loaded) {
      const bytes = Buffer.from(await (await fetch(`${origin}${unescapeHtml(src)}`)).arrayBuffer());
      scriptBytes += bytes.length;
      scriptGzipBytes += gzipSync(bytes).length;
    }
    console.log(`The link's checkout loads ${loaded.length} script(s): ${Math.round(scriptBytes / 1024)} KiB, ${Math.round(scriptGzipBytes / 1024)} KiB gzipped.`);
    check(loaded.every(([tag, src]) => src.startsWith("/_next/static/") && /\basync\b/.test(tag)), "every script of the link's checkout is the website's own and loads async, never blocking the page");
    check(scriptGzipBytes <= LINK_SCRIPT_BUDGET_GZIP, `the link's checkout stays within its JavaScript budget (${Math.round(scriptGzipBytes / 1024)} KiB gzipped, budget ${LINK_SCRIPT_BUDGET_GZIP / 1024} KiB)`);

    const linkFields = hiddenFieldsOf(linkHtml, 'name="expectedAmount"');
    const linkKey = linkFields?.find(([name]) => name === "idempotencyKey")?.[1];
    check(linkFields !== null && /^[0-9a-f-]{36}$/.test(linkKey ?? "") && !linkFields.some(([name]) => name === "token"), "the link's pay form carries one Idempotency-Key and no token");
    const linkForm = new FormData();
    for (const [name, value] of linkFields ?? []) linkForm.append(name, value);
    linkForm.append("method", "fake-wallet");
    linkForm.append("phone", "0900 000 019");
    const linkBody = new Response(linkForm);
    const linkBytes = Buffer.from(await linkBody.arrayBuffer());
    const linkPaid = await rawRequest(origin, {
      method: "POST",
      path: "/pay/en/checkout",
      headers: { Origin: origin, Cookie: linkCookie, "Content-Type": linkBody.headers.get("content-type"), "Content-Length": linkBytes.length },
      body: linkBytes,
    });
    const linkAttemptPath = `/pay/en/attempts/${FAKE_ATTEMPT_ID}?link=${FAKE_LINK_FINGERPRINT}`;
    check(linkPaid.status === 303 && linkPaid.headers.location === linkAttemptPath, `the link's pay form posted without JavaScript starts the payment and shows the waiting screen (${linkPaid.status} ${linkPaid.headers.location})`);
    const linkStart = api.calls.findLast((call) => call.method === "POST" && call.path === "/api/v1/payment-links/attempts");
    const linkStartBody = linkStart === undefined ? {} : JSON.parse(linkStart.body || "{}");
    check(linkStart?.idempotencyKey === linkKey && linkStartBody.token === FAKE_LINK_TOKEN && linkStartBody.phoneNumber === "+251900000019" && linkStartBody.expectedAmount?.amount === "8370.00", "it sends the token in the body, the page's key, the shown amount and the number in E.164");
    const linkWaiting = await fetch(`${origin}${linkAttemptPath}`, { headers: { Cookie: linkCookie } });
    const linkWaitingHtml = await linkWaiting.text();
    check(linkWaiting.headers.get("referrer-policy") === "same-origin", "the link's waiting screen is sent with Referrer-Policy same-origin");
    check(linkWaiting.status === 200 && linkWaitingHtml.includes('<noscript><meta http-equiv="refresh" content="5"></noscript>') && /role="status" aria-live="polite"/.test(linkWaitingHtml) && !streamed(linkWaitingHtml), `the link's waiting screen arrives complete, is announced and refreshes itself without JavaScript (${linkWaiting.status})`);
    check(linkFields?.some(([name, value]) => name === "link" && value === FAKE_LINK_FINGERPRINT) === true, "the link's pay form names the link by its token's fingerprint, never the token");
    // The same form, posted from a page that was for another link of this browser.
    const startsBefore = api.calls.filter((call) => call.path === "/api/v1/payment-links/attempts").length;
    const otherForm = new FormData();
    for (const [name, value] of linkFields ?? []) otherForm.append(name, name === "link" ? "fp_OTHERxx1" : value);
    otherForm.append("method", "fake-wallet");
    otherForm.append("phone", "0900 000 019");
    const otherBody = new Response(otherForm);
    const otherBytes = Buffer.from(await otherBody.arrayBuffer());
    const other = await rawRequest(origin, {
      method: "POST",
      path: "/pay/en/checkout",
      headers: { Origin: origin, Cookie: linkCookie, "Content-Type": otherBody.headers.get("content-type"), "Content-Length": otherBytes.length },
      body: otherBytes,
    });
    check(
      other.status === 303 && other.headers.location === "/pay/en/checkout?link=changed" && api.calls.filter((call) => call.path === "/api/v1/payment-links/attempts").length === startsBefore,
      `a post from a page for another link of this browser pays nothing and shows the current link's checkout (${other.status} ${other.headers.location})`,
    );
    // A card (REDIRECT) post without JavaScript stays on this website (CSP form-action 'self').
    const linkCardForm = new FormData();
    for (const [name, value] of linkFields ?? []) linkCardForm.append(name, name === "idempotencyKey" ? crypto.randomUUID() : value);
    linkCardForm.append("method", "fake-card");
    const linkCardBody = new Response(linkCardForm);
    const linkCardBytes = Buffer.from(await linkCardBody.arrayBuffer());
    const linkCard = await rawRequest(origin, {
      method: "POST",
      path: "/pay/en/checkout",
      headers: { Origin: origin, Cookie: linkCookie, "Content-Type": linkCardBody.headers.get("content-type"), "Content-Length": linkCardBytes.length },
      body: linkCardBytes,
    });
    check(linkCard.status === 303 && linkCard.headers.location === linkAttemptPath, `a card payment through the link posted without JavaScript ends on this website's waiting screen, never a cross-origin Location (${linkCard.status} ${linkCard.headers.location})`);
    // What a browser sends under Referrer-Policy no-referrer: `Origin: null`. Still refused.
    const nullOrigin = await rawRequest(origin, {
      method: "POST",
      path: "/pay/en/checkout",
      headers: { Origin: "null", Cookie: linkCookie, "Content-Type": linkCardBody.headers.get("content-type"), "Content-Length": linkCardBytes.length },
      body: linkCardBytes,
    });
    check(nullOrigin.status === 403, `a post with Origin: null is still refused (${nullOrigin.status})`);
    const back = await rawRequest(origin, { path: `/pay/return/${FAKE_ATTEMPT_ID}?gatewayRef=fake`, headers: { Cookie: linkCookie } });
    check(back.headers["referrer-policy"] === "no-referrer", `the gateway's return answers with Referrer-Policy no-referrer (${back.headers["referrer-policy"]})`);
    const returnCall = api.calls.findLast((call) => call.path === `/api/v1/payment-links/attempts/${FAKE_ATTEMPT_ID}/return`);
    check(back.status === 303 && back.headers.location === linkAttemptPath && JSON.parse(returnCall?.body || "{}").token === FAKE_LINK_TOKEN, `coming back from the gateway records the return and shows the waiting screen (${back.status} ${back.headers.location})`);
    check(!a.output.join("").includes(FAKE_LINK_TOKEN) && !a.output.join("").includes("900000019"), "the website's log has no payment-link token and no phone number");

    const signIn = await (await fetch(`${origin}/en/sign-in`)).text();
    check(signIn.includes('type="tel"') && !signIn.includes("Sign-in is not set up on this website yet."), "sign-in offers the phone form on a configured server");

    // Sign-in without JavaScript, from the account's checkout to the checkout signed in. Each page
    // arrives complete (app/[locale]/sign-in/layout.tsx), and each form works as a plain post.
    const signInNext = `/en/account/invoices/${FAKE_INVOICE_ID}/pay`;
    const phonePage = await rawRequest(origin, { path: `/en/sign-in?next=${encodeURIComponent(signInNext)}` });
    check(phonePage.status === 200 && !streamed(phonePage.body) && shownWithoutScript(phonePage.body, 'type="tel"'), `the phone step arrives complete: its form is in the page as sent (${phonePage.status})`);
    const phoneFields = hiddenFieldsOf(phonePage.body, 'type="tel"') ?? [];
    check(phoneFields.some(([name, value]) => name === "next" && value === signInNext), "and carries where the customer was going");
    // A plain post answers a number the form cannot read with the page again (200), its error shown
    // and nothing sent to identity. Before the page arrived complete, that answer, streamed inside
    // <Suspense>, showed only the loading state: without JavaScript nothing seemed to happen.
    const postSignIn = async (path, fields, values, cookie = "") => {
      const form = new FormData();
      for (const [name, value] of fields) form.append(name, value);
      for (const [name, value] of Object.entries(values)) form.append(name, value);
      const encoded = new Response(form);
      const bytes = Buffer.from(await encoded.arrayBuffer());
      return rawRequest(origin, { method: "POST", path, headers: { Origin: origin, Cookie: cookie, "Content-Type": encoded.headers.get("content-type"), "Content-Length": bytes.length }, body: bytes });
    };
    const challengesBeforeInvalid = api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").length;
    const unreadable = await postSignIn(`/en/sign-in?next=${encodeURIComponent(signInNext)}`, phoneFields, { phone: "12" });
    check(
      unreadable.status === 200 && shownWithoutScript(unreadable.body, "Enter a valid phone number.") && !streamed(unreadable.body) && api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").length === challengesBeforeInvalid,
      `a number the form cannot read answers 200 with its error in the page as sent, and asks identity for nothing (${unreadable.status})`,
    );
    const phoneForm = new FormData();
    for (const [name, value] of phoneFields) phoneForm.append(name, value);
    phoneForm.append("phone", "0900 000 019");
    const phoneBody = new Response(phoneForm);
    const phoneBytes = Buffer.from(await phoneBody.arrayBuffer());
    const challengesBefore = api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").length;
    const phonePosted = await rawRequest(origin, {
      method: "POST",
      path: `/en/sign-in?next=${encodeURIComponent(signInNext)}`,
      headers: { Origin: origin, "x-real-ip": FAKE_CLIENT_IP, "Content-Type": phoneBody.headers.get("content-type"), "Content-Length": phoneBytes.length },
      body: phoneBytes,
    });
    const challengeCall = api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").at(challengesBefore);
    let signInCookie = [phonePosted.headers["set-cookie"] ?? []].flat().find((line) => line.startsWith(`${SIGN_IN_COOKIE}=`) && !line.startsWith(`${SIGN_IN_COOKIE}=;`))?.split(";")[0];
    check(phonePosted.status === 303 && phonePosted.headers.location === "/en/sign-in/code" && signInCookie !== undefined, `the phone form posted without JavaScript asks for a code and shows the code step (${phonePosted.status} ${phonePosted.headers.location})`);
    check(JSON.parse(challengeCall?.body || "{}").phoneNumber === "+251900000019", "it sends the number to identity in E.164");
    // H-6: identity limits codes per client, so the website sends its key and the visitor's address.
    check(challengeCall?.serviceKey === FAKE_SERVICE_KEY && challengeCall?.clientIp === FAKE_CLIENT_IP, "with the website server's key and the visitor's address (X-Service-Key, X-Client-IP)");
    const codePage = await rawRequest(origin, { path: "/en/sign-in/code", headers: { Cookie: signInCookie ?? "" } });
    check(codePage.status === 200 && !streamed(codePage.body) && shownWithoutScript(codePage.body, 'name="code"'), `the code step arrives complete: its form is in the page as sent (${codePage.status})`);
    // Resend without JavaScript: the button is enabled in the page as sent (the countdown that
    // disables it needs JavaScript). A press before the wait is over gets identity's 429, shown as
    // the usual message; a press after it sends a new code.
    const resendButton = codePage.body.match(/<button[^>]*>Send a new code<\/button>/)?.[0] ?? "";
    check(resendButton !== "" && !/\sdisabled(=|\s|>)/.test(resendButton), `the resend button is enabled without JavaScript (${resendButton})`);
    const resendFields = hiddenFieldsOf(codePage.body, "Send a new code") ?? [];
    const challengesBeforeResend = api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").length;
    const earlyResend = await postSignIn("/en/sign-in/code", resendFields, {}, signInCookie ?? "");
    check(
      earlyResend.status === 200 && shownWithoutScript(earlyResend.body, "Too many codes were asked for.") && !streamed(earlyResend.body) && api.calls.filter((call) => call.path === "/api/v1/auth/otp/challenges").length === challengesBeforeResend + 1,
      `a resend pressed before the wait asks identity, and its 429 answers 200 with the message in the page as sent (${earlyResend.status})`,
    );
    await new Promise((resolve) => setTimeout(resolve, FAKE_RESEND_MS + 250));
    const resend = await postSignIn("/en/sign-in/code", resendFields, {}, signInCookie ?? "");
    const resentCookie = [resend.headers["set-cookie"] ?? []].flat().find((line) => line.startsWith(`${SIGN_IN_COOKIE}=`) && !line.startsWith(`${SIGN_IN_COOKIE}=;`))?.split(";")[0];
    check(resend.status === 303 && resend.headers.location === "/en/sign-in/code?resent=1" && resentCookie !== undefined, `a resend pressed after the wait without JavaScript sends a new code and shows the code step again (${resend.status} ${resend.headers.location})`);
    signInCookie = resentCookie ?? signInCookie;
    const resentPage = await rawRequest(origin, { path: "/en/sign-in/code?resent=1", headers: { Cookie: signInCookie ?? "" } });
    check(resentPage.status === 200 && shownWithoutScript(resentPage.body, "We sent a new code."), `and says a new code was sent (${resentPage.status})`);
    const codeFields = hiddenFieldsOf(codePage.body, 'name="code"') ?? [];
    const wrongCode = await postSignIn("/en/sign-in/code", codeFields, { code: "135799" }, signInCookie ?? "");
    check(
      wrongCode.status === 200 && shownWithoutScript(wrongCode.body, "That code did not work.") && !streamed(wrongCode.body) && ![wrongCode.headers["set-cookie"] ?? []].flat().some((line) => line.startsWith(`${SESSION_COOKIE}=`)),
      `a wrong code answers 200 with its error in the page as sent, and starts no session (${wrongCode.status})`,
    );
    const codeForm = new FormData();
    for (const [name, value] of codeFields) codeForm.append(name, value);
    codeForm.append("code", FAKE_OTP);
    const codeBody = new Response(codeForm);
    const codeBytes = Buffer.from(await codeBody.arrayBuffer());
    const codePosted = await rawRequest(origin, {
      method: "POST",
      path: "/en/sign-in/code",
      headers: { Origin: origin, Cookie: signInCookie ?? "", "Content-Type": codeBody.headers.get("content-type"), "Content-Length": codeBytes.length },
      body: codeBytes,
    });
    const codeCookies = [codePosted.headers["set-cookie"] ?? []].flat();
    const newSession = codeCookies.find((line) => line.startsWith(`${SESSION_COOKIE}=`) && !line.startsWith(`${SESSION_COOKIE}=;`))?.split(";")[0];
    check(codePosted.status === 303 && codePosted.headers.location === signInNext && newSession !== undefined, `the code posted without JavaScript starts the session and returns to the checkout (${codePosted.status} ${codePosted.headers.location})`);
    check(codeCookies.some((line) => line.startsWith(`${SIGN_IN_COOKIE}=;`) && /Max-Age=0/i.test(line)), "and ends the sign-in step (its cookie is deleted)");
    check(!codeCookies.join("").includes(FAKE_SIGN_IN_ACCESS) && !codeCookies.join("").includes(FAKE_SIGN_IN_REFRESH), "the browser gets neither token in clear");
    // Sign-in's own redirects are real ones too (proxy.ts): a sign-in with a session goes where it
    // was going, and the code step without a sign-in in progress back to the phone step.
    const signedInSignIn = await rawRequest(origin, { path: `/en/sign-in?next=${encodeURIComponent(signInNext)}`, headers: { Cookie: newSession ?? "" } });
    check(signedInSignIn.status === 307 && signedInSignIn.headers.location?.endsWith(signInNext) === true, `sign-in with a session redirects where it was going (${signedInSignIn.status} ${signedInSignIn.headers.location})`);
    const codeWithout = await rawRequest(origin, { path: "/en/sign-in/code" });
    check(codeWithout.status === 307 && codeWithout.headers.location?.endsWith("/en/sign-in?expired=1") === true, `the code step without a sign-in in progress redirects to the phone step (${codeWithout.status} ${codeWithout.headers.location})`);
    const signedInPay = await rawRequest(origin, { path: signInNext, headers: { Cookie: newSession ?? "" } });
    check(signedInPay.status === 200 && signedInPay.body.includes('name="expectedAmount" value="8370.00"'), `the new session opens the checkout (${signedInPay.status})`);
    check(!a.output.join("").includes("900000019") && !a.output.join("").includes(FAKE_OTP) && !a.output.join("").includes(FAKE_SIGN_IN_ACCESS), "the website's log has no phone number, no code and no token");
    const developmentSealed = await fetch(`${origin}/en/account`, { redirect: "manual", headers: { Cookie: `${SESSION_COOKIE}=${await sealedSession(developmentKey)}` } });
    check(sendsToSignIn(developmentSealed, "/en/account") && !(await developmentSealed.text()).includes(FAKE_NAME), "a cookie sealed with another key does not open the account");

    // 4. CSRF on every path. The market switcher's action (a visitor's) sets hs-market when it runs.
    const marketAction = actionFieldOf(englishHtml, 'name="market"');
    check(marketAction !== null, "the home page has the market switcher's form");
    const marketForm = await actionForm(marketAction ?? "$ACTION_ID_0", { locale: "en", market: "ET" });
    const post = (path, headers = {}) =>
      rawRequest(origin, { method: "POST", path, headers: { "Content-Type": marketForm.contentType, "Content-Length": marketForm.body.length, ...headers }, body: marketForm.body });
    const ran = (response) => String(response.headers["set-cookie"] ?? "").includes("hs-market=");
    const control = await post("/en", { Origin: origin });
    check(control.status === 303 && ran(control), `control: the same post from the website's origin runs the action (${control.status})`);
    const crossSite = await post("/en", { Origin: "https://evil.example" });
    check(crossSite.status === 403 && !ran(crossSite), `a post from another origin is refused and runs nothing (${crossSite.status})`);
    for (const path of ["/en", "/en/account/settings", "/icons/x", "/_next/x", "/_next/static/x", "/favicon.ico", "/favicon.icox", "/robots.txt", "/am/../icons/x"]) {
      const response = await post(path);
      check(response.status === 403 && !ran(response), `a post without an Origin to ${path} is refused and runs nothing (${response.status})`);
    }

    // 5. Sign-out: identity revokes the session, and the browser is told to delete the cookie.
    const settings = await (await fetch(`${origin}/en/account/settings`, { headers: { Cookie: cookie } })).text();
    const signOutAction = actionFieldOf(settings, "Sign out");
    check(signOutAction !== null, "the settings page has the sign-out form");
    check(!streamed(settings) && shownWithoutScript(settings, 'aria-labelledby="preferences-title"') && shownWithoutScript(settings, "Sign out"), "the settings page arrives complete: its language and sign-out forms are in the page as sent");
    const signOutForm = await actionForm(signOutAction ?? "$ACTION_ID_0", { locale: "en" });
    const before = api.calls.length;
    const refused = await rawRequest(origin, {
      method: "POST",
      path: "/icons/x",
      headers: { Cookie: `${cookie}; ${SIGN_IN_COOKIE}=x`, "Content-Type": signOutForm.contentType, "Content-Length": signOutForm.body.length },
      body: signOutForm.body,
    });
    check(refused.status === 403 && api.calls.slice(before).every((call) => call.method !== "DELETE"), `sign-out posted to a static path without an Origin is refused, with nothing revoked (${refused.status})`);
    const signOut = await rawRequest(origin, {
      method: "POST",
      path: "/en/account/settings",
      headers: { Origin: origin, Cookie: `${cookie}; ${SIGN_IN_COOKIE}=x`, "Content-Type": signOutForm.contentType, "Content-Length": signOutForm.body.length },
      body: signOutForm.body,
    });
    const deletions = [].concat(signOut.headers["set-cookie"] ?? []);
    const deleted = (name) => deletions.some((line) => line.startsWith(`${name}=;`) && /;\s*Max-Age=0/i.test(line) && /;\s*Secure/i.test(line) && /;\s*Path=\//i.test(line));
    check(signOut.status === 303, `sign-out redirects (${signOut.status})`);
    check(deleted(SESSION_COOKIE) && deleted(SIGN_IN_COOKIE), "sign-out deletes both __Host- cookies with Secure and Path=/, as a browser requires");
    check(
      api.calls.some((call) => call.method === "DELETE" && call.path === "/api/v1/auth/sessions/current" && call.authorization === "Bearer eyJ.smoke-test-access"),
      "sign-out revokes the session at identity",
    );
  } finally {
    a.stop();
  }

  // ---------- B. The development key and flag on a production build.
  const b = await startWebsite((origin) => ({
    ...common,
    HOME_WEBSITE_DEVELOPMENT_SESSION_KEY: "enabled",
    HOME_WEBSITE_SESSION_KEYS: Buffer.from(developmentKey).toString("base64"),
    HOME_WEBSITE_ORIGIN: origin,
    HOME_WEBSITE_SERVICE_KEY: FAKE_SERVICE_KEY,
    HOME_WEBSITE_CLIENT_IP_HEADER: "x-real-ip",
  }));
  try {
    await waitUntilReady(b);
    const signIn = await (await fetch(`${b.origin}/en/sign-in`)).text();
    check(signIn.includes("Sign-in is not set up on this website yet.") && !signIn.includes('type="tel"'), "development key configured: sign-in is not set up");
    const account = await fetch(`${b.origin}/en/account`, { redirect: "manual", headers: { Cookie: `${SESSION_COOKIE}=${await sealedSession(developmentKey)}` } });
    const html = await account.text();
    check(account.status === 307 && account.headers.get("location")?.endsWith("/en/sign-in?next=%2Fen%2Faccount") === true && !html.includes(FAKE_NAME), `development key configured: a cookie sealed with it does not open the account (${account.status})`);
  } finally {
    b.stop();
  }

  // ---------- C. No HOME_WEBSITE_ORIGIN.
  const c = await startWebsite(() => ({ ...common, HOME_WEBSITE_SESSION_KEYS: Buffer.from(sessionKey).toString("base64url") }));
  try {
    const code = await Promise.race([c.exited, new Promise((resolve) => setTimeout(() => resolve("still running"), 30_000))]);
    check(code !== "still running" && code !== 0, `without HOME_WEBSITE_ORIGIN the server refuses to start (exit ${code})`);
    check(c.output.join("").includes("HOME_WEBSITE_ORIGIN is required"), "and says why");
  } finally {
    c.stop();
  }

  // ---------- D and E. No service key, then no client-address header: the API would count every
  // customer as the website's one address, so the server refuses to start.
  for (const [missing, env] of [
    ["HOME_WEBSITE_SERVICE_KEY", { HOME_WEBSITE_CLIENT_IP_HEADER: "x-real-ip" }],
    ["HOME_WEBSITE_CLIENT_IP_HEADER", { HOME_WEBSITE_SERVICE_KEY: FAKE_SERVICE_KEY }],
  ]) {
    const server = await startWebsite((origin) => ({ ...common, HOME_WEBSITE_SESSION_KEYS: Buffer.from(sessionKey).toString("base64url"), HOME_WEBSITE_ORIGIN: origin, ...env }));
    try {
      const code = await Promise.race([server.exited, new Promise((resolve) => setTimeout(() => resolve("still running"), 30_000))]);
      check(code !== "still running" && code !== 0, `without ${missing} the server refuses to start (exit ${code})`);
      check(server.output.join("").includes(`${missing} is required`) && !server.output.join("").includes(FAKE_SERVICE_KEY), "and says why, without the key's value");
    } finally {
      server.stop();
    }
  }
} catch (error) {
  failures.push(String(error?.stack ?? error));
  console.error(error);
} finally {
  children.forEach(stop);
  await api.close();
}

if (failures.length > 0) {
  console.error(`\nProduction smoke test failed (${failures.length}).`);
  process.exit(1);
}
console.log("\nProduction smoke test passed.");
process.exit(0);
