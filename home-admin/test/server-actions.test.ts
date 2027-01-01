import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";

import { describe, expect, it } from "vitest";

/*
 * Every server action repeats the same-origin check itself (lib/security/server-action.ts), so it
 * holds whatever path a post reaches (H-5). This fails for a "use server" file that exports
 * anything but a type and actions wrapped in sameOriginAction.
 */

const ROOT = join(__dirname, "..");

function sourceFiles(directory: string): string[] {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name);
    if (statSync(path).isDirectory()) return name === "node_modules" || name.startsWith(".") ? [] : sourceFiles(path);
    return /\.(ts|tsx)$/.test(name) ? [path] : [];
  });
}

const actionFiles = ["app", "components", "features", "lib"]
  .flatMap((directory) => sourceFiles(join(ROOT, directory)))
  .filter((path) => /^\s*["']use server["'];?/.test(readFileSync(path, "utf8")));

describe("server actions", () => {
  it("are found", () => {
    expect(actionFiles.map((path) => relative(ROOT, path).replace(/\\/g, "/")).sort()).toEqual([
      "app/(console)/catalogue/actions.ts",
      "app/(console)/follow-up-tasks/actions.ts",
      "app/(console)/market-setup/actions.ts",
      "app/(console)/requests/actions.ts",
      "app/actions.ts",
    ]);
  });

  it("are declared only in files that start with \"use server\"", () => {
    // An inline "use server" inside a function would make an action this check does not see.
    for (const path of ["app", "components", "features", "lib"].flatMap((directory) => sourceFiles(join(ROOT, directory)))) {
      const source = readFileSync(path, "utf8");
      const inline = source.split(/\r?\n/).slice(1).some((line) => /^\s+["']use server["']/.test(line));
      expect(inline, relative(ROOT, path)).toBe(false);
    }
  });

  it.each(actionFiles.map((path) => [relative(ROOT, path).replace(/\\/g, "/"), path]))("%s exports only same-origin actions", (_name, path) => {
    const source = readFileSync(path, "utf8");
    const exports = source.split(/\r?\n/).filter((line) => /^export\b/.test(line));
    const actions = exports.filter((line) => !/^export (?:interface|type) \w+/.test(line));
    expect(actions.length).toBeGreaterThan(0);
    for (const line of actions) expect(line).toMatch(/^export const (\w+) = sameOriginAction\(async function \1\(/);
  });
});
