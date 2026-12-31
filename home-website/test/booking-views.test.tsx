import { createTranslator } from "@home-service/i18n/website";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { ErrorNotice } from "@/features/orders/VisitForms";

import { mainPages } from "./pages";

/* The request, offer, order and visit pages as rendered HTML: what they show, and what they do not. */

const text = (html: string) => html.replace(/<[^>]+>/g, " ").replace(/\s+/g, " ");

describe("the offer page", () => {
  const html = mainPages["offer ready"]!("en");

  it("shows every amount as the API sent it, the total labelled per visit for a recurring plan (Q9), and the illustrative label", () => {
    const shown = text(html);
    for (const amount of ["ETB 7,200.00", "ETB 600.00", "ETB 120.00", "ETB 450.00", "ETB 8,370.00"]) expect(shown).toContain(amount);
    expect(shown).toContain("(2 × ETB 300.00)");
    expect(shown).toContain("Total per visit");
    expect(shown).toContain("Illustrative");
  });

  it("offers acceptance of the acceptable version, with its countdown, and names the policies without terms", () => {
    expect(html).toContain('name="offerVersion" value="2"');
    expect(text(html)).toContain("Expires in 23 h");
    expect(text(html)).toContain("These policies apply to this offer: cancellation and rescheduling.");
    expect(text(html)).toContain("Revised offer (version 2)");
  });

  it("has no accept button once the version expired", () => {
    const expired = mainPages["offer expired"]!("en");
    expect(expired).not.toContain('name="offerVersion"');
    expect(text(expired)).toContain("This offer has expired and can no longer be accepted.");
  });

  it("renders in Amharic", () => {
    const shown = text(mainPages["offer ready"]!("am"));
    expect(shown).toContain("የዋጋ ዝርዝር");
    expect(shown).toContain("የቤት ጽዳት");
  });
});

describe("the request page", () => {
  it("shows the quote SLA as a deadline and the time left", () => {
    const shown = text(mainPages["request under review"]!("en"));
    expect(shown).toContain("We will send your offer by");
    expect(shown).toContain("About 5 hours 30 minutes left.");
  });

  it("asks the operator's question with a reply form, and offers to withdraw", () => {
    const html = mainPages["request clarification"]!("en");
    expect(text(html)).toContain("Example question: how many bathrooms are there?");
    expect(html).toContain('name="message"');
    expect(html).toContain('name="lockVersion" value="3"');
    expect(text(html)).toContain("Withdraw request");
  });
});

describe("the visit page", () => {
  it("shows the check-in code digit by digit, with a QR code drawn in the page", () => {
    const html = mainPages["visit with check-in code"]!("en");
    expect(text(html)).toContain("Your check-in code is 4 8 2 9");
    expect(html).toMatch(/<svg[^>]*role="img"[^>]*aria-label="QR code for check-in"/);
    expect(html).toMatch(/<path d="M4 4h1v1h-1z/);
    // The QR value is drawn, never sent as text or in a URL.
    expect(html).not.toContain("Zm9yLWV4YW1wbGVzLW9ubHktZmFrZQ");
  });

  it("shows a completed visit's note and photo, and links to the rating", () => {
    const html = mainPages["visit completed"]!("en");
    expect(text(html)).toContain("Example note: the fridge is cleaned too.");
    expect(html).toContain('src="https://files.example.test/photo-1.jpg"');
    expect(html).toContain('href="/en/account/visits/01942a10-0000-7a00-8000-000000000702/rate"');
  });

  it("asks for stars per aspect with the page's Idempotency-Key", () => {
    const html = mainPages["rate visit"]!("en");
    expect(html).toContain('name="idempotencyKey" value="0195c0de-0000-7000-8000-00000000abcf"');
    for (const name of ["overall", "aspect.punctuality", "aspect.quality", "aspect.conduct"]) expect(html.match(new RegExp(`name="${name.replace(".", "\\.")}"`, "g"))?.length).toBe(5);
  });
});

describe("orders and visits", () => {
  it("lists the next visit, the orders and the upcoming visits, with the account navigation entries", () => {
    const html = mainPages.orders!("en");
    const shown = text(html);
    expect(shown).toContain("Next visit");
    expect(shown).toContain("OR-EXAMPLE1");
    expect(shown).toContain("Recurring plan");
    expect(html).toContain('aria-current="page" href="/en/account/orders"');
    expect(html).toContain('href="/en/account/requests"');
  });

  it("shows the agreed price as the API sent it", () => {
    expect(text(mainPages.order!("en"))).toContain("Agreed price per visit ETB 8,370.00");
  });
});

describe("the rating form's refusals", () => {
  it("names a refused key and a refused rating, as an alert that takes the focus", () => {
    const notice = (error: "keyReused" | "invalid" | "unknownOutcome") => renderToStaticMarkup(<ErrorNotice locale="en" error={error} reference="ref-1" attempt={1} returnTo="/en/account" />);
    expect(text(notice("keyReused"))).toContain("This rating was already sent with other answers. Reload the page to see it.");
    expect(text(notice("invalid"))).toContain("Please check your answers and try again.");
    expect(text(notice("unknownOutcome"))).toContain("may or may not have gone through");
    expect(notice("invalid")).toContain('role="alert"');
    expect(notice("invalid")).toContain('tabindex="-1"');
  });
});

describe("error texts", () => {
  it.each(["en", "am"] as const)("never claim that nothing changed when that is not known (%s)", (locale) => {
    const requests = createTranslator(locale, "websiteRequests");
    const orders = createTranslator(locale, "websiteOrders");
    const texts = [requests("errors.generic"), requests("errors.unknownOutcome"), orders("errors.generic"), orders("errors.unknownOutcome")];
    // "nothing was changed" in English, "ምንም አልተቀየረም" in Amharic.
    for (const message of texts) expect(message).not.toMatch(/nothing (was|has been) (changed|done)|ምንም አልተቀየረም|ሁለት ጊዜ አይደረግም/i);
  });
});

describe("the orders page", () => {
  it("follows the orders' cursor instead of stopping at one page", () => {
    expect(mainPages.orders!("en")).toContain('href="/en/account/orders?orders=orders-2"');
    expect(mainPages["orders past"]!("en")).not.toContain("orders=");
  });
});
