import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { marketSetupAbilities, PERMISSIONS, showsGoLiveDecision, type Viewer } from "@/features/market-setup/access";
import type { ServerAction } from "@/features/market-setup/ActionForm";
import { problemFrom, type InputError } from "@/features/market-setup/api";
import { GoLiveView, type GoLiveActions } from "@/features/market-setup/GoLiveView";
import type { GoLiveState } from "@/features/market-setup/load";
import { MarketPackView } from "@/features/market-setup/MarketPackView";
import { NewMarketDialog } from "@/features/market-setup/NewMarketDialog";
import { failedOutcome, IDLE } from "@/features/market-setup/outcome";
import { Credential, PaymentsView } from "@/features/market-setup/PaymentsView";
import { withoutSecretValues } from "@/features/market-setup/secrets";
import { VersionView } from "@/features/market-setup/SettingsView";
import { ProblemBanner } from "@/features/market-setup/ui";
import { BoundaryErrors } from "@/features/market-setup/ZoneForms";

import {
  CODE,
  FINGERPRINT_NOW,
  FINGERPRINT_REQUESTED,
  incompletePack,
  market,
  OWNER_ID,
  pack,
  paymentsSection,
  paymentsVersion,
  request,
} from "./market-setup-fixtures";

vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh: () => undefined }) }));

const action: ServerAction = async () => IDLE;
const goLiveActions: GoLiveActions = { request: action, withdraw: action, decide: action };
const now = new Date("2027-01-22T00:00:00Z");

/** The button with this label: its opening tag. */
function button(html: string, label: string): string {
  const index = html.indexOf(`>${label}</button>`);
  expect(index, `button "${label}"`).toBeGreaterThan(-1);
  return html.slice(html.lastIndexOf("<button", index), index);
}

const superAdmin = marketSetupAbilities([PERMISSIONS.viewSetup, PERMISSIONS.requestGoLive, PERMISSIONS.recordEvidence]);
const noAbilities = marketSetupAbilities([]);

function goLive(state: GoLiveState, viewer: Pick<Viewer, "staffId">, abilities = superAdmin) {
  return renderToStaticMarkup(<GoLiveView locale="en" state={state} abilities={abilities} viewer={viewer} actions={goLiveActions} code={CODE} />);
}

describe("Go-live: only the owner decides (D16)", () => {
  const pending = (overrides: Parameters<typeof request>[0] = {}) => ({ kind: "loaded", market: market({ pendingGoLiveRequestId: overrides.id ?? request().id }), pack: pack(), request: request(overrides) }) as const;

  it("shows approve and reject to the owner account, as the API reports it (callerCanDecide)", () => {
    const html = goLive(pending({ callerCanDecide: true }), { staffId: OWNER_ID });
    expect(html).toContain("Owner (only the owner can approve)");
    expect(button(html, "Approve go-live")).not.toContain("disabled");
    expect(html).toContain(">Reject request</button>");
  });

  it("hides them from a super admin the API does not let decide, whatever their permissions", () => {
    const everything = marketSetupAbilities(Object.values(PERMISSIONS));
    const html = goLive(pending({ callerCanDecide: false }), { staffId: "01a2d5a0-0000-7000-8000-00000000f0c3" }, everything);
    expect(html).not.toContain("Approve go-live");
    expect(html).not.toContain("Reject request");
    expect(html).toContain("Only the owner account can approve or reject a go-live request.");
  });

  it("never offers the decision to the requester, even if the API said they may decide", () => {
    const html = goLive(pending({ callerCanDecide: true, requestedBy: OWNER_ID }), { staffId: OWNER_ID });
    expect(html).not.toContain("Approve go-live");
    expect(html).not.toContain("Reject request");
    expect(html).toContain("You made this request, so you cannot decide it.");
    expect(showsGoLiveDecision(request({ callerCanDecide: true, requestedBy: OWNER_ID }), { staffId: OWNER_ID })).toBe(false);
  });

  it("offers no decision on a request that is no longer pending", () => {
    expect(showsGoLiveDecision(request({ status: "WITHDRAWN", callerCanDecide: true }), { staffId: OWNER_ID })).toBe(false);
  });

  it("sends back the fingerprint of the Market Pack the owner is looking at", () => {
    const html = goLive(pending({ callerCanDecide: true }), { staffId: OWNER_ID });
    expect(html).toContain(`name="reviewedFingerprint" value="${FINGERPRINT_NOW}"`);
    expect(html).toContain(FINGERPRINT_NOW);
  });

  it("disables approval and says so when the set-up changed since the request (stale)", () => {
    const html = goLive(pending({ callerCanDecide: true, packFingerprint: FINGERPRINT_REQUESTED }), { staffId: OWNER_ID });
    expect(html).toContain("The set-up changed since the request");
    expect(html).toContain("The Market Pack changed since the request, so it cannot be approved.");
    expect(button(html, "Approve go-live")).toContain("disabled");
    expect(button(html, "Reject request")).not.toContain("disabled");
  });
});

describe("Go-live request", () => {
  it("is blocked by a failed checklist item, which it lists", () => {
    const html = goLive({ kind: "loaded", market: market(), pack: incompletePack(), request: null }, { staffId: null });
    expect(button(html, "Request go-live")).toContain("disabled");
    expect(html).toContain("Every checklist item must be done first.");
    expect(html).toContain("Coverage zones");
    expect(html).toContain("Legal entity");
    expect(html).not.toContain(">Currency and rounding<");
  });

  it("may be requested once every item is done", () => {
    const html = goLive({ kind: "loaded", market: market(), pack: pack(), request: null }, { staffId: null });
    expect(button(html, "Request go-live")).not.toContain("disabled");
  });

  it("is not offered without markets.request-go-live", () => {
    const html = goLive({ kind: "loaded", market: market(), pack: pack(), request: null }, { staffId: null }, noAbilities);
    expect(html).not.toContain(">Request go-live</button>");
    expect(html).toContain("Requesting go-live is not among your permissions.");
  });
});

describe("Refusals of the API", () => {
  const banner = (status: number, body: unknown) =>
    renderToStaticMarkup(<ProblemBanner locale="en" outcome={failedOutcome({ ok: false, problem: problemFrom(status, body), correlationId: "corr-409" }, "k")} />);

  it("shows the stale go-live request (409 go-live-request-stale) clearly, with the reference", () => {
    const html = banner(409, { type: "urn:home-service:problem:go-live-request-stale" });
    expect(html).toContain("The Market Pack changed since the request");
    expect(html).toContain("Withdraw the request and request again, or reject it.");
    expect(html).toContain("corr-409");
  });

  it("lists the items of a 409 market-pack-incomplete", () => {
    const html = banner(409, { type: "urn:home-service:problem:market-pack-incomplete", items: ["COVERAGE_ZONES", "LEGAL_ENTITY"] });
    expect(html).toContain("The Market Pack is not complete");
    expect(html).toContain("<li>Coverage zones</li>");
    expect(html).toContain("<li>Legal entity</li>");
  });

  it("shows the owner-only and own-request refusals", () => {
    expect(banner(403, { type: "urn:home-service:problem:go-live-owner-only" })).toContain("Only the owner can decide go-live");
    expect(banner(403, { type: "urn:home-service:problem:go-live-own-request" })).toContain("You cannot decide your own request");
  });

  it("asks for a fresh sign-in on 401 step-up-required (placeholder until Q2)", () => {
    const html = banner(401, { type: "urn:home-service:problem:step-up-required" });
    expect(html).toContain("Confirm it is you");
    expect(html).toContain('href="/sign-in"');
  });
});

describe("Secrets are names, never values", () => {
  it("keeps only secretName and keyId of a SecretReference", () => {
    expect(withoutSecretValues({ a: [{ credentials: { secretName: "markets/xa/x", keyId: "k1", value: "v" } }] })).toEqual({ a: [{ credentials: { secretName: "markets/xa/x", keyId: "k1" } }] });
  });

  it("never renders a secret value on the payments screen, and shows each secret present or missing", () => {
    const version = paymentsVersion();
    const state = {
      kind: "loaded",
      market: market(),
      sections: {
        payments: { section: paymentsSection, inEffect: null, open: version },
        payouts: { section: null, inEffect: null, open: null },
        messaging: { section: null, inEffect: null, open: null },
      },
      adapters: [],
    } as const;
    const html = renderToStaticMarkup(<PaymentsView locale="en" state={state} code={CODE} now={now} />);
    expect(html).not.toContain("ROGUE-SECRET-VALUE-0000");
    expect(html).not.toContain("ROGUE-TOKEN-1111");
    expect(html).toContain("markets/xa/payments/fake/api-key");
    expect(html).toContain("Present");
    expect(html).toContain("Missing");
    expect(html).toContain("markets/xa/");
  });

  it("checks a keyed credential against the API's reference at its pointer (name `secretName#keyId`)", () => {
    const secret = { secretName: "markets/xa/payments/fake/api-key", keyId: "key-2027-01" };
    const references = [
      { pointer: "/gateways/0/credentials", kind: "SECRET", name: "markets/xa/payments/fake/api-key#key-2027-01", available: true },
      { pointer: "/gateways/1/credentials", kind: "SECRET", name: "markets/xa/payments/fake/api-key#key-2026-12", available: false },
    ] as const;
    const first = renderToStaticMarkup(<Credential locale="en" secret={secret} pointer="/gateways/0/credentials" references={references} />);
    expect(first).toContain("Present");
    expect(first).not.toContain("Not checked");
    expect(first).toContain("key-2027-01");
    const second = renderToStaticMarkup(<Credential locale="en" secret={{ ...secret, keyId: "key-2026-12" }} pointer="/gateways/1/credentials" references={references} />);
    expect(second).toContain("Missing");
    const unreported = renderToStaticMarkup(<Credential locale="en" secret={secret} pointer="/gateways/2/credentials" references={references} />);
    expect(unreported).toContain("Not checked");
  });

  it("never renders a secret value in a settings version's content or its draft editor", () => {
    const version = paymentsVersion();
    const viewer: Viewer = { permissions: [PERMISSIONS.viewSetup, PERMISSIONS.manageSetup], staffId: null, madeVersionIds: [] };
    for (const status of ["DRAFT", "PUBLISHED"] as const) {
      const html = renderToStaticMarkup(
        <VersionView
          locale="en"
          state={{ kind: "loaded", market: market(), section: paymentsSection, version: { ...version, status } }}
          abilities={marketSetupAbilities(viewer.permissions)}
          viewer={viewer}
          actions={{ save: action, publish: action, submit: action, decide: action, discard: action, cancel: action }}
          code={CODE}
          sectionCode="payments"
          now={now}
        />,
      );
      expect(html).not.toContain("ROGUE-SECRET-VALUE-0000");
      expect(html).not.toContain("ROGUE-TOKEN-1111");
      expect(html).toContain("markets/xa/payments/fake/api-key");
    }
  });
});

describe("Coverage zones", () => {
  it("shows the API's geometry problems (422 invalid_geometry, crosses_antimeridian)", () => {
    const errors: InputError[] = [
      { pointer: "/boundary/coordinates/0", code: "invalid_geometry" },
      { pointer: "/boundary", code: "crosses_antimeridian" },
      { pointer: "/name", code: "required" },
    ];
    const html = renderToStaticMarkup(<BoundaryErrors locale="en" id="boundary-errors" errors={errors} />);
    expect(html).toContain("Not a valid boundary: it must be a closed polygon whose edges do not cross.");
    expect(html).toContain("The boundary crosses the 180° meridian.");
    expect(html).not.toContain("Required.");
  });

  it("shows them in the problem message of the form as well", () => {
    const outcome = failedOutcome({ ok: false, problem: problemFrom(422, { errors: [{ pointer: "/boundary", code: "invalid_geometry" }] }), correlationId: null }, "k");
    const html = renderToStaticMarkup(<ProblemBanner locale="en" outcome={outcome} />);
    expect(html).toContain("Some details were not accepted");
    expect(html).toContain("Not a valid boundary");
  });
});

describe("Market Pack checklist", () => {
  const state = { kind: "loaded", market: market(), pack: incompletePack() } as const;
  const actions = { record: action, withdraw: action };

  it("shows each item's status, with a failed check's reasons in words, and lists the items not done", () => {
    const html = renderToStaticMarkup(<MarketPackView locale="en" state={state} abilities={superAdmin} actions={actions} code={CODE} />);
    expect(html).toContain("2 items are not done");
    expect(html).toContain("No active coverage zone.");
    expect(html).toContain("Failed");
    expect(html).toContain("Missing");
    expect(html).toContain("Passed");
    expect(html).toContain('href="#item-COVERAGE_ZONES"');
  });

  it("offers evidence forms only for evidence items, and only with markets.record-pack-evidence", () => {
    const withPermission = renderToStaticMarkup(<MarketPackView locale="en" state={state} abilities={superAdmin} actions={actions} code={CODE} />);
    expect(withPermission.match(/Record evidence/g)).toHaveLength(1);
    expect(withPermission).not.toContain('value="NOT_APPLICABLE"');
    const without = renderToStaticMarkup(<MarketPackView locale="en" state={state} abilities={noAbilities} actions={actions} code={CODE} />);
    expect(without).not.toContain("Record evidence");
  });
});

describe("New market dialog", () => {
  it("preselects no rounding mode, currency display or clock (no default, Q5)", () => {
    const html = renderToStaticMarkup(
      <NewMarketDialog locale="en" reference={{ currencies: [{ code: "XTS", name: "Test currency", exponent: 2 }], languages: [{ code: "en", name: "English", script: "Latn" }] }} action={action} />,
    );
    for (const name of ["roundingMode", "currencyDisplay", "clock", "defaultCurrency"]) {
      const start = html.indexOf(`name="${name}"`);
      expect(start, name).toBeGreaterThan(-1);
      const select = html.slice(start, html.indexOf("</select>", start));
      expect(select, name).toContain('<option value="" disabled="" selected="">');
    }
    expect(html).toContain("XTS – Test currency (2 decimals)");
  });

  it("explains instead of offering the form when the reference data could not be loaded", () => {
    const html = renderToStaticMarkup(<NewMarketDialog locale="en" reference={null} action={action} />);
    expect(html).toContain("The currencies and languages could not be loaded");
    expect(html).not.toContain("Create draft market");
  });
});
