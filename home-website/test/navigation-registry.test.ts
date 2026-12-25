import { readFileSync } from "node:fs";

import { describe, expect, it } from "vitest";

import { entriesOf } from "@/lib/navigation/entry";
import { navigationRegistry } from "@/lib/navigation/registry";
import { appendOnlyViolations, formatLock, parseLock, readLockAtBase } from "@/scripts/navigation-append-only.mjs";

const lockText = readFileSync(new URL("../lib/navigation/registry.lock.jsonl", import.meta.url), "utf8");

describe("navigation registry", () => {
  it("equals registry.lock.jsonl: the same ids, areas and routes, in its order (append new entries to both)", () => {
    expect(navigationRegistry.map(({ id, area, href }) => ({ id, area, href }))).toEqual(parseLock(lockText));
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

  it("shows the account entries in the design's order, whatever the line order", () => {
    expect(entriesOf(navigationRegistry, "account").map((entry) => entry.id)).toEqual(["account-overview", "account-orders", "account-invoices", "account-requests", "account-addresses", "account-settings"]);
  });
});

const entry = (id: string, href = `/${id}`, area: "header" | "account" = "account") => ({ id, area, href });

describe("append-only rule", () => {
  it("accepts the same list and entries appended at the end", () => {
    expect(appendOnlyViolations([entry("a")], [entry("a")])).toEqual([]);
    expect(appendOnlyViolations([entry("a")], [entry("a"), entry("b")])).toEqual([]);
    expect(appendOnlyViolations([], [entry("a")])).toEqual([]);
  });

  it("rejects a removed, renamed, reordered or inserted entry", () => {
    expect(appendOnlyViolations([entry("a"), entry("b")], [entry("a")])).toEqual(['"b" was removed or renamed (position 2)']);
    expect(appendOnlyViolations([entry("a"), entry("b")], [entry("b"), entry("a")])).toEqual(['"a" moved from position 1 to 2', '"b" moved from position 2 to 1']);
    expect(appendOnlyViolations([entry("a")], [entry("z"), entry("a")])).toEqual(['"a" moved from position 1 to 2']);
  });

  it("rejects a changed route or area, and duplicates", () => {
    expect(appendOnlyViolations([entry("a")], [entry("a", "/other")])).toEqual(['"a" changed its route from /a to /other']);
    expect(appendOnlyViolations([entry("a")], [entry("a", "/a", "header")])).toEqual(['"a" moved from the account to the header navigation']);
    expect(appendOnlyViolations([entry("a")], [entry("a"), entry("a", "/x")])).toEqual(['id "a" appears more than once']);
    expect(appendOnlyViolations([entry("a")], [entry("a"), entry("b", "/a")])).toEqual(['route "/a" appears more than once']);
  });

  it("refuses a malformed lock file", () => {
    expect(() => parseLock('{"id":"a","area":"footer","href":"/a"}\n')).toThrow();
    expect(() => parseLock('{"id":"a","href":"/a"}\n')).toThrow();
  });

  it("reads the lock file at the base, or says it is absent", () => {
    const git = (answers: Record<string, { status: number; stdout?: string; stderr?: string }>) => (args: string[]) => {
      const answer = answers[args[0]!] ?? { status: 1 };
      return { status: answer.status, stdout: answer.stdout ?? "", stderr: answer.stderr ?? "" };
    };
    expect(readLockAtBase("main", "x", git({ "rev-parse": { status: 1 } })).kind).toBe("invalid-base");
    expect(readLockAtBase("main", "x", git({ "rev-parse": { status: 0, stdout: "abc\n" }, "cat-file": { status: 1 }, "ls-tree": { status: 0, stdout: "" } })).kind).toBe("absent");
    expect(
      readLockAtBase("main", "x", git({ "rev-parse": { status: 0, stdout: "abc\n" }, "cat-file": { status: 0 }, show: { status: 0, stdout: "text" } })),
    ).toEqual({ kind: "present", text: "text" });
  });
});
