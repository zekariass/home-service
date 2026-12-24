import { describe, expect, it } from "vitest";

import { canOpen, permissionsUsedBy, visibleNavigation } from "@/lib/navigation/access";

// Fixture entries with illustrative permission codes: the real codes come from each feature's
// backend module when it is built.
const entries = [
  { id: "markets", permission: null },
  { id: "payments", permission: "billing.view-payments" },
  { id: "payouts", permission: "ledger.approve-payout-batch" },
  { id: "refunds", permission: "billing.view-payments" },
] as const;

describe("role-aware navigation", () => {
  it("hides an item whose permission the staff member lacks in the market", () => {
    expect(visibleNavigation(entries, ["billing.view-payments"]).map((entry) => entry.id)).toEqual(["markets", "payments", "refunds"]);
  });

  it("shows items that need no permission to every signed-in staff member", () => {
    expect(visibleNavigation(entries, []).map((entry) => entry.id)).toEqual(["markets"]);
  });

  it("keeps the registry's order", () => {
    expect(visibleNavigation(entries, ["ledger.approve-payout-batch", "billing.view-payments"]).map((entry) => entry.id)).toEqual([
      "markets",
      "payments",
      "payouts",
      "refunds",
    ]);
  });

  it("matches permission codes exactly, not by prefix", () => {
    expect(canOpen({ permission: "billing.view-payments" }, ["billing.view"])).toBe(false);
    expect(canOpen({ permission: "billing.view-payments" }, ["billing"])).toBe(false);
  });

  it("lists the permissions the registry uses, once each, sorted", () => {
    expect(permissionsUsedBy(entries)).toEqual(["billing.view-payments", "ledger.approve-payout-batch"]);
  });
});
