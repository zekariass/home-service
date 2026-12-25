import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { PERMISSIONS, requestAbilities } from "@/features/requests/access";
import type { ServerAction } from "@/features/requests/ActionForm";
import { queueParams, type QueueState, type RequestState } from "@/features/requests/load";
import { IDLE } from "@/features/requests/outcome";
import { QueueLoading, QueueView } from "@/features/requests/QueueView";
import { RequestLoading, RequestView } from "@/features/requests/RequestView";

import { NOW, offer, offerVersion, price, request, REQUEST_ID, revised, summary } from "./requests-fixtures";

vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh: () => undefined }) }));

const action: ServerAction = async () => IDLE;
const actions = { startReview: action, requestClarification: action, decline: action, createOffer: action, updateDraft: action, send: action, withdraw: action, revise: action };
const market = { code: "ET", timeZone: "Africa/Addis_Ababa" };

const VIEW = [PERMISSIONS.viewRequests];
const operator = requestAbilities([...VIEW, PERMISSIONS.manageRequests, PERMISSIONS.manageOffers]);
const viewer = requestAbilities(VIEW);

function queue(state: QueueState, search: Record<string, string> = {}, locale: "en" | "am" = "en") {
  return renderToStaticMarkup(<QueueView locale={locale} marketName="Ethiopia" timeZone={market.timeZone} params={queueParams(search)} state={state} renderedAt={NOW} />);
}

function review(state: RequestState, abilities = operator, locale: "en" | "am" = "en") {
  return renderToStaticMarkup(<RequestView locale={locale} state={state} abilities={abilities} market={market} renderedAt={NOW} actions={actions} requestId={REQUEST_ID} />);
}

const loaded = (overrides: Partial<Extract<RequestState, { kind: "loaded" }>> = {}): RequestState => ({ kind: "loaded", request: request(), offer: null, offerFailure: null, ...overrides });

/** The button with this label: its opening tag. */
function button(html: string, label: string): string {
  const index = html.indexOf(`>${label}</button>`);
  expect(index, `button "${label}"`).toBeGreaterThan(-1);
  return html.slice(html.lastIndexOf("<button", index), index);
}

describe("Request queue", () => {
  it("lists the requests with their SLA timer, and says a breached one in words", () => {
    const html = queue({
      kind: "loaded",
      items: [summary({ status: "UNDER_REVIEW", slaKind: "QUOTE", slaDueAt: "2027-01-08T08:48:00Z" }), summary({ id: "01a2c100-0000-7000-8000-000000000002", reference: "RQ-8P2D-6B1Q" })],
      nextCursor: null,
    });
    expect(html).toContain("Requests and offers · Ethiopia");
    expect(html).toContain(`href="/requests/${REQUEST_ID}"`);
    expect(html).toContain("Breached 12 min");
    expect(html).toContain("30 min left");
    expect(html).toContain('dateTime="2027-01-08T08:48:00Z"');
    expect(html.match(/rowBreached/g)).toHaveLength(1);
    expect(html).toContain("Phone");
  });

  it("marks the current tab and links the next page", () => {
    const html = queue({ kind: "loaded", items: [summary()], nextCursor: "next-1" }, { tab: "OFFERED" });
    const links = html.match(/<a [^>]*>/g) ?? [];
    expect(links.filter((link) => link.includes('aria-current="page"'))).toEqual([expect.stringContaining('href="/requests?tab=OFFERED"')]);
    expect(html).toContain("cursor=next-1");
  });

  it("shows the empty state, and the not-found state of a search", () => {
    expect(queue({ kind: "loaded", items: [], nextCursor: null })).toContain("No requests waiting");
    const search = queue({ kind: "loaded", items: [], nextCursor: null }, { reference: "nope" });
    expect(search).toContain("No request with this reference");
    expect(search).toContain('aria-invalid="true"');
    expect(search).toContain("This is not a request reference");
  });

  it("shows the error state with the correlation ID", () => {
    const html = queue({ kind: "failed", status: 500, correlationId: "corr-500" });
    expect(html).toContain('role="alert"');
    expect(html).toContain("corr-500");
    expect(html).not.toContain("<table");
  });

  it("shows loading skeletons", () => {
    expect(renderToStaticMarkup(<QueueLoading locale="en" />)).toContain('aria-label="Loading the request queue"');
    expect(renderToStaticMarkup(<RequestLoading locale="en" />)).toContain('role="status"');
  });

  it("is translated into Amharic", () => {
    const html = queue({ kind: "loaded", items: [summary()], nextCursor: null }, {}, "am");
    expect(html).toContain("ጥያቄዎች እና ቅናሾች · Ethiopia");
    expect(html).toContain("30 ደቂቃ ቀርቷል");
  });
});

describe("Request review", () => {
  it("shows what the customer asked for and the SLA", () => {
    const html = review(loaded());
    expect(html).toContain("RQ-4F7K-2M9X · house-cleaning");
    expect(html).toContain("Offer due");
    expect(html).toContain("30 min left");
    expect(html).toContain("Gate code is on the fake note (test)");
    expect(html).toContain("2027-01-12 · 08:00 · 240 min");
  });

  it("names the withheld safeguarding questions and never shows their answers", () => {
    const form = { formVersion: 1, formVersionId: REQUEST_ID, answers: { bedrooms: 2, child_ages: "4 and 6 (fake)" }, withheldQuestions: ["child_ages", "elder_needs"] };
    const html = review(loaded({ request: request({ form }) }));
    expect(html).toContain("Safeguarding answers withheld");
    expect(html).toContain("2 safeguarding questions");
    expect(html).toContain("elder_needs");
    expect(html).not.toContain("4 and 6 (fake)");
  });

  it("offers review actions and the offer builder to an operator", () => {
    const html = review(loaded());
    expect(html).toContain("Ask the customer a question");
    expect(html).toContain("Decline the request");
    expect(html).toContain(">Save draft and calculate price</button>");
    expect(html).not.toContain("Start review</button>");
  });

  it("is read-only without the manage permissions", () => {
    const html = review(loaded({ offer: offer() }), viewer);
    expect(html).toContain("View only");
    expect(html).not.toContain("<form");
    expect(html).not.toContain("Save draft");
  });

  it("offers no offer action when the offer could not be loaded", () => {
    const html = review(loaded({ offerFailure: { kind: "failed", status: 503, correlationId: "corr-503" } }));
    expect(html).toContain("We could not load the offer");
    expect(html).toContain("corr-503");
    expect(html).not.toContain("Save draft and calculate price");
  });

  it("shows the price exactly as the backend's MoneyAmount strings, with its price book", () => {
    const html = review(loaded({ offer: offer() }));
    expect(html).toContain("ETB 1,250.00");
    expect(html).toContain("ETB 950.00");
    expect(html).toContain("2 ×");
    expect(html).toContain("Pricing v3");
    expect(html).toContain("the total cannot be typed in");
    expect(html).not.toMatch(/name="(total|amount|price)"/);
  });

  it("shows a withheld price line only by its amount", () => {
    const withheld = price({ lines: [...price().lines, { type: "PER_UNIT", amount: { amount: "200.00", currency: "ETB" }, informational: false, withheld: true }] });
    const html = review(loaded({ offer: offer([offerVersion({ price: withheld })]) }));
    expect(html).toContain("Withheld (safeguarding)");
    expect(html).toContain("ETB 200.00");
  });

  it("lets a draft be sent, naming the version, unless the request awaits clarification", () => {
    const html = review(loaded({ offer: offer() }));
    expect(button(html, "Send offer v1")).not.toContain("disabled");
    const waiting = review(loaded({ request: request({ status: "CLARIFICATION_REQUIRED" }), offer: offer() }));
    expect(waiting).toContain("awaits the customer&#x27;s clarification");
    expect(waiting).not.toContain(">Send offer v1</button>");
  });

  it("compares the sent version with the revision side by side, without a computed difference", () => {
    const html = review(loaded({ request: request({ status: "OFFERED" }), offer: revised() }));
    expect(html).toContain("v1, as sent");
    expect(html).toContain("v2, draft");
    expect(html).toContain("ETB 1,375.00");
    expect(html).toContain("ETB 1,250.00");
    expect(html).not.toContain("125.00"); // no computed change between the versions
    expect(html).toContain("Sending v2 replaces v1");
    expect(html).toContain("Withdraw v1");
  });

  it("shows the not-found state with the correlation ID", () => {
    const html = review({ kind: "failed", status: 404, correlationId: "corr-404" });
    expect(html).toContain("Not found");
    expect(html).toContain("corr-404");
  });

  it("is translated into Amharic", () => {
    const html = review(loaded({ offer: offer() }), operator, "am");
    expect(html).toContain("ደንበኛው የጠየቀው");
    expect(html).toContain("ቅናሽ v1ን ላክ");
  });
});
