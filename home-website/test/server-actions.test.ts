import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";

import { describe, expect, it } from "vitest";

/*
 * Every server action repeats the same-origin check itself (lib/security/server-action.ts), so it
 * holds whatever path a post reaches. This fails for a "use server" file that exports anything not
 * wrapped in sameOriginAction.
 */

const ROOT = join(__dirname, "..");

function sourceFiles(directory: string): string[] {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name);
    if (statSync(path).isDirectory()) return name === "node_modules" || name.startsWith(".") ? [] : sourceFiles(path);
    return /\.(ts|tsx)$/.test(name) ? [path] : [];
  });
}

const actionFiles = ["app", "features", "lib"]
  .flatMap((directory) => sourceFiles(join(ROOT, directory)))
  .filter((path) => /^\s*["']use server["'];/.test(readFileSync(path, "utf8")));

describe("server actions", () => {
  it("are found", () => {
    expect(actionFiles.map((path) => relative(ROOT, path).replace(/\\/g, "/")).sort()).toEqual([
      "app/actions.ts",
      "features/addresses/actions.ts",
      "features/orders/actions.ts",
      "features/payment-link/actions.ts",
      "features/payments/actions.ts",
      "features/requests/actions.ts",
      "features/settings/actions.ts",
      "features/sign-in/actions.ts",
    ]);
  });

  it.each(actionFiles.map((path) => [relative(ROOT, path).replace(/\\/g, "/"), path]))("%s exports only same-origin actions", (_name, path) => {
    const source = readFileSync(path, "utf8");
    const exports = source.split(/\r?\n/).filter((line) => /^export\b/.test(line));
    expect(exports.length).toBeGreaterThan(0);
    for (const line of exports) expect(line).toMatch(/^export const (\w+) = sameOriginAction\(async function \1\(/);
  });
});
