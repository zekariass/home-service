// @vitest-environment jsdom
// WCAG 2.2 AA on the request queue and request review pages (P1.A2): axe-core's WCAG 2.0, 2.1 and
// 2.2 A and AA rules on each page state, in English and Amharic, as rendered HTML inside the
// console's landmark (as home-website/test/accessibility.test.tsx). Colour contrast needs a real
// layout engine, which jsdom does not have; the design tokens' contrast test checks the pairs.
import axe from "axe-core";
import type { ReactElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { PERMISSIONS, requestAbilities } from "@/features/requests/access";
import type { ServerAction } from "@/features/requests/ActionForm";
import { queueParams, type RequestState } from "@/features/requests/load";
import { IDLE } from "@/features/requests/outcome";
import { QueueLoading, QueueView } from "@/features/requests/QueueView";
import { RequestLoading, RequestView } from "@/features/requests/RequestView";

import { NOW, offer, offerVersion, price, request, REQUEST_ID, revised, summary } from "./requests-fixtures";

vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh: () => undefined }) }));

// jsdom has no canvas; axe then skips its icon-font check (used by label-content-name-mismatch).
HTMLCanvasElement.prototype.getContext = (() => null) as typeof HTMLCanvasElement.prototype.getContext;

const TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22a", "wcag22aa"];

type Locale = "en" | "am";

const action: ServerAction = async () => IDLE;
const actions = { startReview: action, requestClarification: action, decline: action, createOffer: action, updateDraft: action, send: action, withdraw: action, revise: action };
const market = { code: "ET", timeZone: "Africa/Addis_Ababa" };
const operator = requestAbilities([PERMISSIONS.viewRequests, PERMISSIONS.manageRequests, PERMISSIONS.manageOffers]);
const viewer = requestAbilities([PERMISSIONS.viewRequests]);

const loaded = (overrides: Partial<Extract<RequestState, { kind: "loaded" }>> = {}): RequestState => ({ kind: "loaded", request: request(), offer: null, offerFailure: null, ...overrides });

const withheld = loaded({
  request: request({ status: "OFFERED", form: { formVersion: 1, formVersionId: REQUEST_ID, answers: { bedrooms: 2 }, withheldQuestions: ["child_ages"] } }),
  offer: offer([offerVersion({ status: "SENT", sentAt: "2027-01-08T08:30:00Z", expiresAt: "2027-01-09T08:30:00Z", price: price({ lines: [{ type: "PER_UNIT", amount: { amount: "200.00", currency: "ETB" }, informational: false, withheld: true }] }) })]),
});

function review(locale: Locale, state: RequestState, abilities = operator): ReactElement {
  return <RequestView locale={locale} state={state} abilities={abilities} market={market} renderedAt={NOW} actions={actions} requestId={REQUEST_ID} />;
}

const PAGES: Record<string, (locale: Locale) => ReactElement> = {
  "queue": (locale) => <QueueView locale={locale} marketName="Ethiopia" timeZone={market.timeZone} params={queueParams({})} state={{ kind: "loaded", items: [summary(), summary({ id: "01a2c100-0000-7000-8000-000000000002", reference: "RQ-8P2D-6B1Q", slaDueAt: "2027-01-08T08:00:00Z" })], nextCursor: "next-1" }} renderedAt={NOW} />,
  "queue, invalid search": (locale) => <QueueView locale={locale} marketName="Ethiopia" timeZone={market.timeZone} params={queueParams({ reference: "nope" })} state={{ kind: "loaded", items: [], nextCursor: null }} renderedAt={NOW} />,
  "queue, error": (locale) => <QueueView locale={locale} marketName="Ethiopia" timeZone={market.timeZone} params={queueParams({})} state={{ kind: "failed", status: 500, correlationId: "corr-500" }} renderedAt={NOW} />,
  "queue, loading": (locale) => <QueueLoading locale={locale} />,
  "review, new offer": (locale) => review(locale, loaded()),
  "review, draft": (locale) => review(locale, loaded({ offer: offer() })),
  "review, revision": (locale) => review(locale, loaded({ request: request({ status: "OFFERED" }), offer: revised() })),
  "review, awaiting clarification": (locale) =>
    review(locale, loaded({ request: request({ status: "CLARIFICATION_REQUIRED", clarification: { message: "Which floor? (test)", requestedAt: "2027-01-08T08:40:00Z" } }), offer: offer() })),
  "review, read-only with withheld answers": (locale) => review(locale, withheld, viewer),
  "review, not found": (locale) => review(locale, { kind: "failed", status: 404, correlationId: "corr-404" }),
  "review, loading": (locale) => <RequestLoading locale={locale} />,
};

function page(locale: Locale, element: ReactElement): string {
  return `<!DOCTYPE html><html lang="${locale}"><head><title>Admin</title></head><body><main>${renderToStaticMarkup(element)}</main></body></html>`;
}

async function violationsOf(html: string) {
  document.open();
  document.write(html);
  document.close();
  const results = await axe.run(document, { runOnly: { type: "tag", values: TAGS }, rules: { "color-contrast": { enabled: false } } });
  return results.violations.map((violation) => `${violation.id}: ${violation.nodes.map((node) => node.target.join(" ")).join(", ")}`);
}

describe.each(["en", "am"] as const)("WCAG 2.2 AA (%s)", (locale) => {
  it.each(Object.keys(PAGES))("%s has no violations", async (name) => {
    expect(await violationsOf(page(locale, PAGES[name]!(locale)))).toEqual([]);
    // The page really was checked: its content is in the document axe ran on.
    expect(document.querySelectorAll("main *").length).toBeGreaterThan(5);
  });
});

describe("the checks can fail", () => {
  it("reports an input without a label and a button without a name", async () => {
    const violations = await violationsOf('<!DOCTYPE html><html lang="en"><head><title>x</title></head><body><main><input type="text"><button></button></main></body></html>');
    expect(violations.map((violation) => violation.split(":")[0])).toEqual(expect.arrayContaining(["label", "button-name"]));
  });
});
