#!/usr/bin/env node
// CI smoke test (admin job, after the build): starts the production build with `next start` and
// checks, over HTTP, what unit tests cannot. Usage, after `next build`:
//   node home-admin/scripts/smoke-production.mjs
// A. A server configured as in production, with HOME_ADMIN_ORIGIN, against a fake API that records
//    every call:
//    - the build keeps the development sign-in placeholder shut. The server is started with
//      HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled and asked on 127.0.0.1, so the run-time flag and the
//      loopback host would both allow it: only the build may refuse;
//    - the security headers are sent;
//    - CSRF (H-5): a server action posted without an Origin, with the "null" Origin or from another
//      origin is refused with 403 on every path, its own and static files' included, and runs
//      nothing and calls no API; the same post from HOME_ADMIN_ORIGIN does run it.
// B. A server without HOME_ADMIN_ORIGIN refuses to start, and says why.
// Exit status 0 when every check passes, 1 otherwise. The servers are always stopped.
import { spawn, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { createServer as createHttpServer, request as httpRequest } from "node:http";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { fileURLToPath } from "node:url";

const appDirectory = fileURLToPath(new URL("..", import.meta.url));
const require = createRequire(new URL("../package.json", import.meta.url));
const nextBin = require.resolve("next/dist/bin/next");

const SESSION_COOKIE = "hs-admin-dev-session";
const LOCALE_COOKIE = "hs-admin-locale";
const REQUEST_ID = "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f";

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

/** The server action IDs of the "use server" file ending in `file`, by exported name, from the build's manifest. */
function actionIds(file) {
  const manifest = JSON.parse(readFileSync(new URL("../.next/server/server-reference-manifest.json", import.meta.url), "utf8"));
  const ids = {};
  for (const [id, action] of Object.entries(manifest.node ?? {})) {
    if (String(action.filename).replace(/\\/g, "/").endsWith(file)) ids[action.exportedName] = id;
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

/** A FormData as the bytes and content type fetch would send. */
async function encoded(form) {
  const response = new Response(form);
  return { body: Buffer.from(await response.arrayBuffer()), contentType: response.headers.get("content-type") };
}

/** A raw HTTP request: the path is sent exactly as given (fetch would resolve "/sign-in/../icons/x"). */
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

const setCookiesOf = (response) => [].concat(response.headers["set-cookie"] ?? []);

/** A fake home-service API: records every call and answers each with 503. */
async function startFakeApi() {
  const calls = [];
  const server = createHttpServer((request, response) => {
    calls.push({ method: request.method, path: request.url });
    request.resume();
    response.writeHead(503, { "Content-Type": "application/problem+json" });
    response.end(JSON.stringify({ type: "about:blank", title: "Unavailable (smoke test)", status: 503 }));
  });
  const port = await freePort();
  await new Promise((resolve) => server.listen(port, "127.0.0.1", resolve));
  return { baseUrl: `http://127.0.0.1:${port}`, calls, close: () => new Promise((resolve) => server.close(resolve)) };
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

const children = [];
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => (children.forEach(stop), process.exit(1)));

/** Starts `next start` on a free port with the environment `env(origin)` gives. */
async function startAdmin(env) {
  const port = await freePort();
  const origin = `http://127.0.0.1:${port}`;
  const output = [];
  const child = spawn(process.execPath, [nextBin, "start", "--hostname", "127.0.0.1", "--port", String(port)], {
    cwd: appDirectory,
    env: { ...process.env, HOME_ADMIN_ORIGIN: "", ...env(origin) },
    detached: process.platform !== "win32",
    stdio: ["ignore", "pipe", "pipe"],
  });
  children.push(child);
  child.stdout.on("data", (chunk) => output.push(String(chunk)));
  child.stderr.on("data", (chunk) => output.push(String(chunk)));
  const exited = new Promise((resolve) => child.once("exit", (code) => resolve(code)));
  return { origin, child, output, exited, stop: () => stop(child) };
}

async function waitUntilReady({ origin, child, output }) {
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

const api = await startFakeApi();

try {
  // ---------- A. Configured as in production.
  const a = await startAdmin((origin) => ({ HOME_ADMIN_DEVELOPMENT_SIGN_IN: "enabled", HOME_SERVICE_API_BASE_URL: api.baseUrl, HOME_ADMIN_ORIGIN: origin }));
  try {
    await waitUntilReady(a);
    const { origin } = a;
    const ids = actionIds("app/actions.ts");
    const requestIds = actionIds("app/(console)/requests/actions.ts");
    check(ids.signInForDevelopment !== undefined && ids.selectLocale !== undefined, "the build's manifest lists the sign-in and language actions");
    check(requestIds.declineRequestAction !== undefined, "the build's manifest lists the decline-request action");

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

    /** Calls the action `id` as the console's own JavaScript does, with `headers` (Origin included or not) on `path`. */
    const callAction = async (id, form, { path = "/sign-in", headers = {} } = {}) => {
      const { body, contentType } = await encoded(form);
      return rawRequest(origin, {
        method: "POST",
        path,
        headers: { "Next-Action": id, Accept: "text/x-component", "Content-Type": contentType, "Content-Length": body.length, ...headers },
        body,
      });
    };
    const OWN = { Origin: origin };

    // 2. Positive control: the language action, posted by hand from the console's origin, runs and
    //    sets its cookie, so a missing cookie below means the action was refused, not that the
    //    request was malformed.
    const languageForm = () => actionBody(["$K1"], { locale: "am" });
    const setsLocale = (response) => setCookiesOf(response).some((cookie) => cookie.startsWith(`${LOCALE_COOKIE}=am`));
    const locale = await callAction(ids.selectLocale, languageForm(), { headers: OWN });
    check(setsLocale(locale), `control: the language action posted from HOME_ADMIN_ORIGIN sets ${LOCALE_COOKIE} (status ${locale.status})`);

    // 3. The sign-in action, called by hand from the console's origin with a valid form, sets no session cookie.
    const signIn = await callAction(ids.signInForDevelopment, actionBody([{ error: null }, "$K1"], { displayName: "Smoke Test", permissions: "markets.view" }), {
      headers: OWN,
    });
    check(
      !setCookiesOf(signIn).some((cookie) => cookie.startsWith(`${SESSION_COOKIE}=`)),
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

    // 5. CSRF (H-5): a post that does not come from HOME_ADMIN_ORIGIN is refused on every path,
    //    runs nothing and calls no API. Next.js alone lets a post without an Origin through.
    const FOREIGN = [
      ["without an Origin", {}],
      ['with the "null" Origin', { Origin: "null" }],
      ["from another origin", { Origin: "https://evil.example" }],
    ];
    const PATHS = ["/sign-in", "/", "/icons/x", "/_next/x", "/_next/static/x", "/favicon.ico", "/sign-in/../icons/x"];
    for (const [how, headers] of FOREIGN) {
      for (const path of how === "without an Origin" ? PATHS : ["/sign-in", "/icons/x"]) {
        const before = api.calls.length;
        const response = await callAction(ids.selectLocale, languageForm(), { path, headers });
        check(
          response.status === 403 && !setsLocale(response) && api.calls.length === before,
          `the language action posted ${how} to ${path} is refused, sets no cookie and calls no API (${response.status})`,
        );
      }
    }

    // The same as a form posted without JavaScript ($ACTION_ID_ field), with its own control.
    const noScriptForm = async () => {
      const form = new FormData();
      form.append(`$ACTION_ID_${ids.selectLocale}`, "");
      form.append("locale", "am");
      return encoded(form);
    };
    const postForm = async (path, headers) => {
      const { body, contentType } = await noScriptForm();
      return rawRequest(origin, { method: "POST", path, headers: { "Content-Type": contentType, "Content-Length": body.length, ...headers }, body });
    };
    const formControl = await postForm("/sign-in", OWN);
    check(setsLocale(formControl), `control: the language form posted without JavaScript from HOME_ADMIN_ORIGIN sets ${LOCALE_COOKIE} (status ${formControl.status})`);
    for (const path of ["/sign-in", "/icons/x"]) {
      const before = api.calls.length;
      const response = await postForm(path, {});
      check(
        response.status === 403 && !setsLocale(response) && api.calls.length === before,
        `the language form posted without JavaScript and without an Origin to ${path} is refused and calls no API (${response.status})`,
      );
    }

    // A console action (declining a request). A production build has no staff session yet (D5), so
    //    when it runs it sends the caller to sign in; refused, it answers 403 and calls no API.
    const declineForm = () => actionBody([{ status: "idle" }, "$K1"], { market: "ET", requestId: REQUEST_ID, lockVersion: "1", reason: "Smoke test" });
    const declineControl = await callAction(requestIds.declineRequestAction, declineForm(), { path: `/requests/${REQUEST_ID}`, headers: OWN });
    check(
      declineControl.status !== 403 && (String(declineControl.headers["x-action-redirect"] ?? declineControl.headers.location ?? "")).includes("/sign-in"),
      `control: the decline-request action posted from HOME_ADMIN_ORIGIN runs and sends the caller to sign in (${declineControl.status})`,
    );
    for (const path of [`/requests/${REQUEST_ID}`, "/icons/x"]) {
      const before = api.calls.length;
      const response = await callAction(requestIds.declineRequestAction, declineForm(), { path });
      check(
        response.status === 403 && api.calls.length === before,
        `the decline-request action posted without an Origin to ${path} is refused and calls no API (${response.status})`,
      );
    }
  } finally {
    a.stop();
  }

  // ---------- B. No HOME_ADMIN_ORIGIN.
  const b = await startAdmin(() => ({ HOME_SERVICE_API_BASE_URL: api.baseUrl }));
  try {
    const code = await Promise.race([b.exited, new Promise((resolve) => setTimeout(() => resolve("still running"), 30_000))]);
    check(code !== "still running" && code !== 0, `without HOME_ADMIN_ORIGIN the server refuses to start (exit ${code})`);
    check(b.output.join("").includes("HOME_ADMIN_ORIGIN is required"), "and says why");
  } finally {
    b.stop();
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
