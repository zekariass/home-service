#!/usr/bin/env node
// CI smoke test (admin job, after the build): starts the production build with `next start` and
// checks, over HTTP, what unit tests cannot: that the build itself keeps the development sign-in
// placeholder shut and sends the security headers. Usage, after `next build`:
//   node home-admin/scripts/smoke-production.mjs
// The server is started with HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled and asked on 127.0.0.1, so the
// run-time flag and the loopback host would both allow the placeholder: only the build may refuse.
// Exit status 0 when every check passes, 1 otherwise. The server is always stopped.
import { spawn, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { fileURLToPath } from "node:url";

const appDirectory = fileURLToPath(new URL("..", import.meta.url));
const require = createRequire(new URL("../package.json", import.meta.url));
const nextBin = require.resolve("next/dist/bin/next");

const SESSION_COOKIE = "hs-admin-dev-session";
const LOCALE_COOKIE = "hs-admin-locale";

/** A free TCP port on the loopback interface. */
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

/** The server action IDs of app/actions.ts, by exported name, from the build's manifest. */
function actionIds() {
  const manifest = JSON.parse(readFileSync(new URL("../.next/server/server-reference-manifest.json", import.meta.url), "utf8"));
  const ids = {};
  for (const [id, action] of Object.entries(manifest.node ?? {})) {
    if (String(action.filename).replace(/\\/g, "/").endsWith("app/actions.ts")) ids[action.exportedName] = id;
  }
  return ids;
}

/**
 * The body React sends for `action(previousState, formData)`, as its encodeReply writes it:
 * the FormData as reference "$K1" with its fields prefixed "_1_", then the argument list in field
 * "0", last (react-server-dom processReply, React 19.3; the server decodes the parts as they
 * stream in, so the FormData's fields must come before the list that refers to them).
 */
function actionBody(args, fields) {
  const body = new FormData();
  for (const [name, value] of Object.entries(fields)) body.append(`_1_${name}`, value);
  body.append("0", JSON.stringify(args));
  return body;
}

function setCookies(response) {
  return response.headers.getSetCookie();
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
      await fetch(`${origin}/sign-in`, { redirect: "manual" });
      return;
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
  throw new Error(`next start did not answer within 60 s:\n${output.join("")}`);
}

const failures = [];
function check(condition, description) {
  console.log(`${condition ? "ok  " : "FAIL"} ${description}`);
  if (!condition) failures.push(description);
}

const port = await freePort();
const origin = `http://127.0.0.1:${port}`;
const output = [];
const child = spawn(process.execPath, [nextBin, "start", "--hostname", "127.0.0.1", "--port", String(port)], {
  cwd: appDirectory,
  env: { ...process.env, HOME_ADMIN_DEVELOPMENT_SIGN_IN: "enabled", HOME_SERVICE_API_BASE_URL: "http://127.0.0.1:9" },
  detached: process.platform !== "win32",
  stdio: ["ignore", "pipe", "pipe"],
});
child.stdout.on("data", (chunk) => output.push(String(chunk)));
child.stderr.on("data", (chunk) => output.push(String(chunk)));
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => (stop(child), process.exit(1)));

try {
  await waitUntilReady(origin, child, output);
  const ids = actionIds();
  check(ids.signInForDevelopment !== undefined && ids.selectLocale !== undefined, "the build's manifest lists the sign-in and language actions");

  // 1. The sign-in page offers no development form, and every response carries the headers.
  const page = await fetch(`${origin}/sign-in`, { redirect: "manual" });
  const html = await page.text();
  check(page.status === 200, `GET /sign-in answers 200 (got ${page.status})`);
  check(!html.includes('name="displayName"'), 'GET /sign-in has no name="displayName" field');
  check(html.includes("Staff sign-in is not available yet"), "GET /sign-in says staff sign-in is not available yet");
  const csp = page.headers.get("content-security-policy") ?? "";
  for (const directive of ["frame-ancestors 'none'", "base-uri 'self'", "form-action 'self'", "object-src 'none'"]) {
    check(csp.includes(directive), `Content-Security-Policy has ${directive}`);
  }
  check(page.headers.get("x-frame-options") === "DENY", "X-Frame-Options is DENY");
  check(page.headers.get("x-content-type-options") === "nosniff", "X-Content-Type-Options is nosniff");
  check(page.headers.get("referrer-policy") === "no-referrer", "Referrer-Policy is no-referrer");
  check(!page.headers.has("x-powered-by"), "no X-Powered-By header");

  const post = (id, body) =>
    fetch(`${origin}/sign-in`, {
      method: "POST",
      redirect: "manual",
      headers: { "Next-Action": id, Origin: origin, Accept: "text/x-component" },
      body,
    });

  // 2. Positive control: the same hand-made request does reach an action that sets a cookie, so a
  //    missing session cookie below means the action refused, not that the request was malformed.
  const locale = await post(ids.selectLocale, actionBody(["$K1"], { locale: "am" }));
  await locale.arrayBuffer();
  check(
    setCookies(locale).some((cookie) => cookie.startsWith(`${LOCALE_COOKIE}=am`)),
    `control: the language action sets ${LOCALE_COOKIE} (status ${locale.status})`,
  );

  // 3. The sign-in action, called by hand with a valid form, sets no session cookie.
  const signIn = await post(
    ids.signInForDevelopment,
    actionBody([{ error: null }, "$K1"], { displayName: "Smoke Test", permissions: "markets.view" }),
  );
  await signIn.arrayBuffer();
  check(
    !setCookies(signIn).some((cookie) => cookie.startsWith(`${SESSION_COOKIE}=`)),
    `the sign-in action sets no ${SESSION_COOKIE} cookie (status ${signIn.status})`,
  );

  // 4. A hand-made session cookie is not read either: the console still sends the visitor to sign in.
  const forged = Buffer.from(JSON.stringify({ n: "Smoke Test", p: ["markets.view"] }), "utf8").toString("base64url");
  const console_ = await fetch(`${origin}/markets`, { redirect: "manual", headers: { Cookie: `${SESSION_COOKIE}=${forged}` } });
  await console_.arrayBuffer();
  check(
    console_.status >= 300 && console_.status < 400 && (console_.headers.get("location") ?? "").endsWith("/sign-in"),
    `GET /markets with a forged session cookie redirects to /sign-in (status ${console_.status})`,
  );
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
