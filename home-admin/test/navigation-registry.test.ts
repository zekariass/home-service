import { describe, expect, it } from "vitest";

import { navigationEntry } from "@/lib/navigation/entry";
import lock from "@/lib/navigation/registry.lock.json";
import { navigationRegistry } from "@/lib/navigation/registry";
import { appendOnlyViolations } from "@/scripts/navigation-append-only.mjs";

describe("navigation registry", () => {
  it("lists exactly the ids of registry.lock.json, in its order (append new entries to both)", () => {
    expect(navigationRegistry.map((entry) => entry.id)).toEqual(lock);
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

describe("append-only rule", () => {
  it("accepts the same list and entries appended at the end", () => {
    expect(appendOnlyViolations(["markets"], ["markets"])).toEqual([]);
    expect(appendOnlyViolations(["markets"], ["markets", "audit-log"])).toEqual([]);
    expect(appendOnlyViolations([], ["markets"])).toEqual([]);
  });

  it("rejects a removed or renamed entry", () => {
    expect(appendOnlyViolations(["markets", "audit-log"], ["markets"])).toEqual(['"audit-log" was removed or renamed (position 2)']);
    expect(appendOnlyViolations(["markets"], ["market-pack"])).toEqual(['"markets" was removed or renamed (position 1)']);
  });

  it("rejects a reordered list", () => {
    expect(appendOnlyViolations(["markets", "audit-log"], ["audit-log", "markets"])).toEqual([
      '"markets" moved from position 1 to 2',
      '"audit-log" moved from position 2 to 1',
    ]);
  });

  it("rejects an entry inserted before existing ones", () => {
    expect(appendOnlyViolations(["markets"], ["cases", "markets"])).toEqual(['"markets" moved from position 1 to 2']);
  });

  it("rejects a duplicate id", () => {
    expect(appendOnlyViolations(["markets"], ["markets", "markets"])).toEqual(['"markets" appears more than once']);
  });
});
