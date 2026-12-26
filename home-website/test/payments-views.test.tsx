import { describe, expect, it } from "vitest";

import { mainPages, UNCERTAIN_KEY } from "./pages";
import { PAY_IDS } from "./payment-fixtures";

/* The invoices, receipts, checkout and payment pages as rendered HTML: what they show, and what they do not. */

const text = (html: string) => html.replace(/<[^>]+>/g, " ").replace(/&#x27;/g, "'").replace(/\s+/g, " ");
const page = (name: string, locale: "en" | "am" = "en") => mainPages[name]!(locale);

describe("the invoices list", () => {
  it("shows the API's amounts, the period, and Pay only for an invoice that still owes", () => {
    const html = page("invoices");
    const shown = text(html);
    expect(shown).toContain("ETB 8,370.00");
    expect(shown).toContain("ETB 450.00");
    expect(shown).toContain("Additional charges");
    expect(html.match(/\/pay"/g)?.length).toBe(1);
    expect(html).toContain(`href="/en/account/invoices/${PAY_IDS.invoice}/pay"`);
  });

  it("marks the current filter, and says when nothing is to pay", () => {
    expect(page("invoices")).toMatch(/aria-current="page"[^>]*>All</);
    expect(text(page("invoices empty"))).toContain("Nothing to pay right now.");
  });
});

describe("the invoice page", () => {
  it("lists the lines and totals as sent, and the methods to pay with", () => {
    const shown = text(page("invoice"));
    for (const amount of ["ETB 2,000.00", "ETB 8,000.00", "ETB 370.00", "ETB 8,370.00", "ETB 0.00"]) expect(shown).toContain(amount);
    expect(shown).toContain("You can pay with");
    expect(shown).toContain("Example wallet (fake)");
    expect(shown).toContain("Pay now");
  });
});

describe("a receipt", () => {
  it("is a payment confirmation until the market's receipt rules are configured (Q7)", () => {
    const shown = text(page("receipt confirmation"));
    expect(shown).toContain("Payment confirmation RC-4F7K-2M9X");
    expect(shown).toContain("The full receipt details will be added here");
    expect(shown).toContain("Invoice INV-EXAMPLE-0000");
    expect(shown).not.toContain("Tax registration number");
  });
});

describe("the checkout", () => {
  const html = page("checkout payable");

  it("groups the methods, mobile money first, and sends back the amount shown with one key per page", () => {
    const shown = text(html);
    expect(shown.indexOf("Mobile money")).toBeLessThan(shown.indexOf("Cards"));
    expect(html).toContain('name="expectedAmount" value="8370.00"');
    expect(html).toContain('name="expectedCurrency" value="ETB"');
    expect(html).toContain('name="idempotencyKey" value="0195c0de-0000-7000-8000-00000000abce"');
    expect(html).toContain('name="phoneMethods" value="fake-wallet"');
    expect(shown).toContain("Pay ETB 8,370.00");
  });

  it("prefills the customer's own number and says why the last try did not work", () => {
    expect(html).toContain('value="+251 900 000 001"');
    expect(text(html)).toContain("Your last payment with Example card (fake) didn't go through. The payment was declined.");
  });

  it("loads no image from the gateway or anywhere else", () => {
    expect(html).not.toContain("static.example.test");
    expect(html).not.toMatch(/<img\b/);
  });

  it("while a prompt awaits the customer, links to it and still lets them send a new request", () => {
    const progress = page("checkout in progress");
    expect(text(progress)).toContain("A payment is in progress");
    expect(progress).toContain(`href="/en/account/invoices/${PAY_IDS.invoice}/payments/${PAY_IDS.attempt}"`);
    expect(progress).toContain('name="method"');
  });

  it("has no form once the invoice is paid, or cannot be paid", () => {
    expect(page("checkout paid")).not.toContain('name="method"');
    expect(text(page("checkout paid"))).toContain("This invoice is paid");
    expect(text(page("checkout not payable"))).toContain("too many payment attempts");
  });

  it("after a lost answer, shows the same request read-only with the same key, and never says nothing happened", () => {
    const locked = page("checkout unknown outcome");
    const shown = text(locked);
    expect(shown).toContain("We couldn't confirm whether your payment request went through.");
    expect(shown).not.toMatch(/nothing (was|has been) (charged|changed|taken)/i);
    expect(locked).toContain('type="hidden" name="method" value="fake-wallet"');
    expect(locked).toContain('type="hidden" name="phone" value="0900000001"');
    // The key of the request that may have started a payment, not the page's own one.
    expect(locked).toContain(`name="idempotencyKey" value="${UNCERTAIN_KEY}"`);
    expect(locked).not.toContain('value="0195c0de-0000-7000-8000-00000000abce"');
    expect(locked).toContain('type="hidden" name="uncertain" value="1"');
    expect(locked).not.toContain('type="radio"');
    expect(shown).toContain("Reference: 0b7c2d3e-example-correlation");
  });

  it("warns of paying twice, naming the earlier request, before sending a second one acknowledged", () => {
    const warned = page("checkout earlier payment awaiting");
    const shown = text(warned);
    expect(shown).toContain("Example wallet (fake) from your account");
    expect(shown).toContain("If you approve both, you pay twice.");
    expect(shown).toContain("Send a new request anyway");
    expect(warned).toContain('name="acknowledge" value="true"');
  });

  it("links a field error to its field", () => {
    const invalid = page("checkout field errors");
    expect(invalid).toContain('aria-invalid="true"');
    expect(invalid).toContain('aria-describedby="pay-phone-hint pay-phone-error"');
    expect(text(invalid)).toContain("Enter a valid phone number.");
  });
});

describe("the payment screens (Design §10.5)", () => {
  it("approve on phone: the countdown, the masked number's last digits, resend and change of method, in a live region", () => {
    const html = page("payment approve on phone");
    const shown = text(html);
    expect(shown).toContain("Check your phone and approve the payment");
    expect(shown).toContain("4:32");
    expect(shown).toContain("ending in 12");
    expect(html).toContain('role="timer"');
    expect(html).toMatch(/role="status" aria-live="polite" aria-atomic="true"><h1 id="attempt-title"/);
    expect(html).toContain(`href="/en/account/invoices/${PAY_IDS.invoice}/pay?method=fake-wallet"`);
    expect(shown).toContain("Change payment method");
    expect(shown).toContain("Do not pay twice.");
  });

  it("polls without JavaScript too, and can be stopped (WCAG 2.2.2)", () => {
    const html = page("payment approve on phone");
    expect(html).toContain('<noscript><meta http-equiv="refresh" content="5"></noscript>');
    expect(html).toContain("?auto=off");
    const stopped = page("payment confirming");
    expect(stopped).not.toContain("http-equiv");
    expect(text(stopped)).toContain("Turn automatic updates on");
  });

  it("taking longer than usual is never shown as failed", () => {
    const shown = text(page("payment taking longer"));
    expect(shown).toContain("This is taking longer than usual");
    expect(shown).toContain("don't pay again");
    expect(shown).not.toContain("Failed");
    expect(shown).not.toContain("didn't go through");
  });

  it("redirect: continues to the gateway's https page without a referrer", () => {
    expect(page("payment redirect")).toContain('href="https://checkout.example.test/pay/example-session" rel="noreferrer"');
  });

  it("paid, failed, expired and paid twice each have their screen, and final screens do not poll", () => {
    const paid = page("payment paid");
    expect(text(paid)).toContain("Payment received");
    expect(text(paid)).toContain("ETB 8,370.00 paid with Example wallet (fake) on Tue, Jan 5 · 9:58 AM.");
    expect(paid).not.toContain("http-equiv");
    expect(text(page("payment failed"))).toContain("There wasn't enough money in the account. You can try again or choose another payment method.");
    expect(text(page("payment expired"))).toContain("The time to pay has run out");
    expect(text(page("payment duplicate"))).toContain("Our team will contact you about the second payment.");
  });

  it("renders in Amharic", () => {
    expect(text(page("payment approve on phone", "am"))).toContain("ስልክዎን ይመልከቱና ክፍያውን ያጽድቁ");
    expect(text(page("checkout payable", "am"))).toContain("የሞባይል ገንዘብ");
  });
});

describe("a read of the attempt that failed for a moment", () => {
  it("keeps the waiting screen, announced, and goes on reading it again, with and without JavaScript", () => {
    const html = page("payment status unchecked");
    const shown = text(html);
    expect(shown).toContain("We couldn't check your payment just now");
    expect(shown).toContain("This doesn't change your payment.");
    expect(shown).toContain("Reference: 0b7c2d3e-example-correlation");
    expect(html).toMatch(/role="status" aria-live="polite" aria-atomic="true"/);
    expect(html).toContain('<noscript><meta http-equiv="refresh" content="10"></noscript>');
    expect(html).toContain("Check status again");
    expect(html).toContain("?auto=off");
  });
});

describe("the partner line", () => {
  it("is Figma's wording (41:16) on every payment screen, never a claim that a payment is paid", () => {
    for (const name of ["payment approve on phone", "payment failed"]) {
      expect(text(page(name))).toContain("Payments are processed by our licensed payment partner.");
      expect(text(page(name))).not.toContain("Paid securely");
    }
  });
});
