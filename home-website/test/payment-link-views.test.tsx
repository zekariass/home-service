import { describe, expect, it } from "vitest";

import { LINK_FINGERPRINT, mainPages, UNCERTAIN_KEY } from "./pages";
import { PAY_IDS } from "./payment-fixtures";

/*
 * The payment-link checkout's pages (P1.D3) as rendered HTML: every state has a screen, the pages
 * work as plain forms and links, and they load nothing from another site.
 */

const text = (html: string) => html.replace(/<[^>]+>/g, " ").replace(/&#x27;/g, "'").replace(/\s+/g, " ");
const page = (name: string, locale: "en" | "am" = "en") => mainPages[name]!(locale);
const linkPages = Object.keys(mainPages).filter((name) => name.startsWith("link "));

describe("the link's checkout", () => {
  const html = page("link checkout");

  it("shows what is owed as the API sent it, until when the link works, and the methods", () => {
    const shown = text(html);
    expect(shown).toContain("Pay invoice INV-EXAMPLE-0001");
    expect(shown).toContain("ETB 8,370.00");
    expect(shown).toContain("This link works until Tue, Jan 12 · 9:00 AM.");
    expect(shown).toContain("You don't need an account or an app.");
    expect(shown.indexOf("Mobile money")).toBeLessThan(shown.indexOf("Cards"));
    expect(html).toContain('name="expectedAmount" value="8370.00"');
    expect(html).toContain('name="idempotencyKey" value="0195c0de-0000-7000-8000-00000000abce"');
  });

  it("sends the market for the numbering plan and the link's fingerprint, never a token, and prefills no phone number", () => {
    expect(html).toContain('name="market" value="ET"');
    expect(html).toContain(`name="link" value="${LINK_FINGERPRINT}"`);
    expect(html).not.toMatch(/name="token"/);
    expect(html).not.toMatch(/name="phone"[^>]*value="[^"]/);
  });

  it("has no account, sign-in or market chip: only the brand, Secure and the language links", () => {
    const shown = text(html);
    expect(shown).toContain("Secure");
    expect(html).not.toContain("/account");
    expect(html).not.toContain("sign-in");
    expect(html).toContain('href="/pay/am/checkout"');
  });

  it("keeps the earlier-attempt warning and the unknown-outcome lock of the signed-in checkout", () => {
    const locked = page("link checkout unknown outcome");
    const shown = text(locked);
    expect(locked).toContain(`name="idempotencyKey" value="${UNCERTAIN_KEY}"`);
    expect(locked).toContain('name="uncertain" value="1"');
    expect(locked).toContain(`name="link" value="${LINK_FINGERPRINT}"`);
    expect(shown).toContain("Try again");
    expect(shown).not.toMatch(/nothing (was|has been) (charged|changed)/i);
  });

  it("says when the invoice is paid, in progress or cannot be paid here", () => {
    expect(text(page("link checkout paid"))).toMatch(/paid/i);
    expect(page("link checkout in progress")).toContain(`href="/pay/en/attempts/${PAY_IDS.attempt}?link=${LINK_FINGERPRINT}"`);
    expect(page("link checkout not payable")).not.toContain('name="idempotencyKey"');
  });
});

describe("two links in one browser", () => {
  it("says the page posted was for another link, and shows the current one's checkout", () => {
    const html = page("link checkout changed");
    expect(html).toMatch(/role="alert"/);
    expect(text(html)).toContain("This page was for a different payment link");
    expect(text(html)).toContain("This request was not sent.");
  });

  it("does not follow another link's payment on its attempt page", () => {
    const shown = text(page("link other link"));
    expect(shown).toContain("This page is for a different payment link");
    expect(page("link other link")).toContain('href="/pay/en/checkout"');
  });
});

describe("the waiting and result screens", () => {
  it("keeps waiting, and reading again, when a read fails for a moment", () => {
    const html = page("link payment unchecked");
    expect(text(html)).toContain("We couldn't check your payment just now");
    expect(html).toContain('<noscript><meta http-equiv="refresh" content="30"></noscript>');
    expect(html).toMatch(/role="status" aria-live="polite"/);
  });

  it("announces the waiting state to screen readers and refreshes without JavaScript too", () => {
    const html = page("link payment approve on phone");
    expect(html).toMatch(/role="status" aria-live="polite" aria-atomic="true"/);
    expect(html).toContain('role="timer"');
    expect(html).toMatch(/<noscript><meta http-equiv="refresh" content="\d+"/);
    expect(html).toContain(`href="/pay/en/attempts/${PAY_IDS.attempt}?link=${LINK_FINGERPRINT}&amp;auto=off"`);
  });

  it("goes back to the link's checkout, never to the account, to try again or change method", () => {
    const failed = page("link payment failed");
    expect(failed).toMatch(/href="\/pay\/en\/checkout"[^>]*>Try again</);
    expect(failed).not.toContain("/account");
    const waiting = page("link payment approve on phone");
    expect(waiting).toContain('href="/pay/en/checkout?method=fake-wallet"');
    expect(waiting).not.toContain("/account");
  });

  it.each([
    ["link payment taking longer", /taking longer/i],
    ["link payment confirming", /confirm/i],
    ["link payment paid", /paid/i],
    ["link payment failed", /didn't go through|failed/i],
    ["link payment expired", /expired|ran out|timed out/i],
  ])("%s has its screen", (name, words) => {
    expect(text(page(name))).toMatch(words);
  });
});

describe("why a link cannot be shown", () => {
  it.each([
    ["link expired", "This link has expired"],
    ["link invalid", "This link isn't valid"],
    ["link missing", "Open your payment link again"],
    ["link too many requests", "Please try again in 2 minutes."],
    ["link error", "Something went wrong"],
    ["link expired pending", "Your last payment request may still be waiting"],
  ])("%s says so", (name, words) => {
    expect(text(page(name))).toContain(words);
  });

  it("gives the reference to quote, never the problem's detail", () => {
    expect(text(page("link error"))).toContain("0b7c2d3e-example-correlation");
  });
});

describe("every link page", () => {
  it.each(linkPages)("%s loads nothing from another site and has its Amharic text", (name) => {
    for (const locale of ["en", "am"] as const) {
      const html = page(name, locale);
      expect(html).not.toMatch(/(src|href|action)="(https?:)?\/\/(?!checkout\.example\.test)/);
      expect(html).toContain(`lang="${locale}"`);
    }
    expect(text(page(name, "am"))).toMatch(/[\u1200-\u137f]/);
  });
});
