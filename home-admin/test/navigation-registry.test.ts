import { readFileSync } from "node:fs";

import { describe, expect, it } from "vitest";

import { navigationEntry } from "@/lib/navigation/entry";
import { navigationRegistry } from "@/lib/navigation/registry";
import { appendOnlyViolations, formatLock, parseLock, readLockAtBase } from "@/scripts/navigation-append-only.mjs";

const lockText = readFileSync(new URL("../lib/navigation/registry.lock.jsonl", import.meta.url), "utf8");

describe("navigation registry", () => {
  it("equals registry.lock.jsonl: the same ids, routes and permissions, in its order (append new entries to both)", () => {
    expect(navigationRegistry.map(({ id, href, permission }) => ({ id, href, permission }))).toEqual(parseLock(lockText));
  });

  it("keeps the lock file at one entry per line, as formatLock writes it", () => {
    expect(lockText.replace(/\r\n/g, "\n")).toBe(formatLock(parseLock(lockText)));
  });

  it("has unique ids and routes", () => {
    const ids = navigationRegistry.map((entry) => entry.id);
    const routes = navigationRegistry.map((entry) => entry.href);
    expect(new Set(ids).size).toBe(ids.length);
    expect(new Set(routes).size).toBe(routes.length);
  });

  it("starts with the Markets page of the reference module", () => {
    expect(navigationRegistry[0]).toMatchObject({ id: "markets", href: "/markets", namespace: "adminMarkets" });
  });

  it("rejects a permission that is not in the identity module's format", () => {
    expect(() =>
      navigationEntry({ id: "x", href: "/x", namespace: "adminMarkets", labelKey: "navigation.label", permission: "Billing.Refund", icon: "globe" }),
    ).toThrow(/not a permission code/);
  });
});

const entry = (id: string, permission: string | null = null, href = `/${id}`) => ({ id, href, permission });

describe("append-only rule", () => {
  it("accepts the same list and entries appended at the end", () => {
    expect(appendOnlyViolations([entry("markets")], [entry("markets")])).toEqual([]);
    expect(appendOnlyViolations([entry("markets")], [entry("markets"), entry("audit-log", "administration.view-audit")])).toEqual([]);
    expect(appendOnlyViolations([], [entry("markets")])).toEqual([]);
  });

  it("rejects a removed or renamed entry", () => {
    expect(appendOnlyViolations([entry("markets"), entry("audit-log")], [entry("markets")])).toEqual(['"audit-log" was removed or renamed (position 2)']);
    expect(appendOnlyViolations([entry("markets")], [entry("market-pack", null, "/markets")])).toEqual(['"markets" was removed or renamed (position 1)']);
  });

  it("rejects a reordered list", () => {
    expect(appendOnlyViolations([entry("markets"), entry("audit-log")], [entry("audit-log"), entry("markets")])).toEqual([
      '"markets" moved from position 1 to 2',
      '"audit-log" moved from position 2 to 1',
    ]);
  });

  it("rejects an entry inserted before existing ones", () => {
    expect(appendOnlyViolations([entry("markets")], [entry("cases"), entry("markets")])).toEqual(['"markets" moved from position 1 to 2']);
  });

  it("rejects a duplicate id or route", () => {
    expect(appendOnlyViolations([entry("markets")], [entry("markets"), entry("markets", null, "/other")])).toEqual(['id "markets" appears more than once']);
    expect(appendOnlyViolations([entry("markets")], [entry("markets"), entry("cities", null, "/markets")])).toEqual(['route "/markets" appears more than once']);
  });

  it("compares entry contents, not only ids: a changed route or a dropped or changed permission fails", () => {
    expect(appendOnlyViolations([entry("markets")], [entry("markets", null, "/market-pack")])).toEqual([
      '"markets" changed its route from /markets to /market-pack',
    ]);
    expect(appendOnlyViolations([entry("refunds", "billing.refund")], [entry("refunds")])).toEqual(['"refunds" no longer needs billing.refund']);
    expect(appendOnlyViolations([entry("refunds", "billing.refund")], [entry("refunds", "billing.view")])).toEqual([
      '"refunds" changed its permission from billing.refund to billing.view',
    ]);
  });

  it("allows requiring a permission where none was needed", () => {
    expect(appendOnlyViolations([entry("markets")], [entry("markets", "markets.view")])).toEqual([]);
  });

  it("rejects a lock line that is not an entry", () => {
    expect(() => parseLock('{"id":"markets","href":"/markets"}\n')).toThrow(/line 1/);
    expect(() => parseLock('{"id":"markets","href":"/markets","permission":null}\nnot json\n')).toThrow(/line 2 is not JSON/);
    expect(parseLock('{"id":"markets","href":"/markets","permission":null}\r\n\r\n')).toEqual([entry("markets")]);
  });
});

type GitResult = { status: number | null; stdout: string; stderr: string };

/** A fake git that knows one commit, "abc123", whose tree holds the given files. */
function fakeGit(files: Record<string, string>, calls: string[][] = []) {
  return (args: string[]): GitResult => {
    calls.push(args);
    const [command, ...rest] = args;
    if (command === "rev-parse") {
      return rest.at(-1) === "main^{commit}" ? { status: 0, stdout: "abc123\n", stderr: "" } : { status: 1, stdout: "", stderr: "" };
    }
    if (command === "cat-file" || command === "show") {
      const path = rest.at(-1)!.replace(/^abc123:/, "");
      if (path in files) return { status: 0, stdout: command === "show" ? files[path]! : "", stderr: "" };
      return { status: 128, stdout: "", stderr: `fatal: path '${path}' does not exist in 'abc123'` };
    }
    if (command === "ls-tree") {
      const path = rest.at(-1)!;
      return { status: 0, stdout: path in files ? `${path}\n` : "", stderr: "" };
    }
    throw new Error(`unexpected git ${args.join(" ")}`);
  };
}

describe("reading the lock file at the base commit", () => {
  const LOCK = "home-admin/lib/navigation/registry.lock.jsonl";

  it("refuses a base that is not a commit instead of passing", () => {
    const calls: string[][] = [];
    expect(readLockAtBase("origin/no-such-branch", LOCK, fakeGit({}, calls))).toMatchObject({ kind: "invalid-base" });
    expect(calls).toEqual([["rev-parse", "--verify", "--quiet", "origin/no-such-branch^{commit}"]]);
  });

  it("reports a lock file that does not exist at the base yet (its first introduction)", () => {
    expect(readLockAtBase("main", LOCK, fakeGit({}))).toEqual({ kind: "absent" });
  });

  it("reads the lock file of the resolved commit when it exists", () => {
    const calls: string[][] = [];
    expect(readLockAtBase("main", LOCK, fakeGit({ [LOCK]: "lock text" }, calls))).toEqual({ kind: "present", text: "lock text" });
    expect(calls.at(-1)).toEqual(["show", `abc123:${LOCK}`]);
  });

  it("treats any other git failure as an error, not as a missing file", () => {
    const broken = (args: string[]): GitResult =>
      args[0] === "rev-parse" ? { status: 0, stdout: "abc123\n", stderr: "" } : { status: 128, stdout: "", stderr: "fatal: bad object" };
    expect(readLockAtBase("main", LOCK, broken)).toEqual({ kind: "error", message: "fatal: bad object" });
  });
});
