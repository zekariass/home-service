#!/usr/bin/env node
// CI check (website job, after the build): no page that depends on the visitor may be prerendered
// as a redirect. With cache components, a page that returns before reading the request (cookies)
// is rendered once at build time, and the build stores the outcome for every visitor. A build made
// without the session keys (as CI builds) once stored the account pages as "307 to sign-in", which
// sent signed-in customers round in a loop (P1.W1 security review). The build writes a .meta file
// next to each prerendered page; this fails when one of those for the account or sign-in pages
// records a redirect status or a Location.
// Usage, after `next build`: node home-website/scripts/check-prerendered-routes.mjs
// Exit status 0 when no such page is a redirect, 1 otherwise.
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";

const appDirectory = fileURLToPath(new URL("..", import.meta.url));
const serverApp = join(appDirectory, ".next", "server", "app");
// Pages that depend on the visitor: account pages, sign-in pages, and the language home pages.
const VISITOR_PAGE = /^(en|am)(\.meta$|\/(account|sign-in)([./]|$))|^pay\//;

if (!existsSync(serverApp)) {
  console.error(`No build output at ${serverApp}: run next build first.`);
  process.exit(1);
}

function metaFiles(directory) {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name);
    if (statSync(path).isDirectory()) return metaFiles(path);
    return name.endsWith(".meta") ? [path] : [];
  });
}

const failures = [];
let checked = 0;
for (const path of metaFiles(serverApp)) {
  const route = relative(serverApp, path).replace(/\\/g, "/");
  if (!VISITOR_PAGE.test(route)) continue;
  checked += 1;
  let meta;
  try {
    meta = JSON.parse(readFileSync(path, "utf8"));
  } catch {
    failures.push(`${route}: not readable`);
    continue;
  }
  const status = Number(meta.status ?? 200);
  const headers = Object.fromEntries(Object.entries(meta.headers ?? {}).map(([name, value]) => [name.toLowerCase(), value]));
  if ((status >= 300 && status < 400) || "location" in headers || "x-nextjs-redirect" in headers) {
    failures.push(`${route}: prerendered as a redirect (status ${status}${headers.location ? `, to ${headers.location}` : ""})`);
  }
}

if (checked === 0) {
  console.error("No prerendered account or sign-in page found: has the build output changed?");
  process.exit(1);
}
for (const failure of failures) console.error(`FAIL ${failure}`);
if (failures.length > 0) {
  console.error(`\n${failures.length} visitor-dependent page(s) prerendered as a redirect: read the request (cookies) before deciding (lib/session/server.ts).`);
  process.exit(1);
}
console.log(`Prerendered routes OK: ${checked} account, sign-in and home pages, none a redirect.`);
