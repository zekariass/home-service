import { describe, expect, it } from "vitest";

import { mainPages } from "./pages";

const main = (html: string) => html.slice(html.indexOf("<main"), html.indexOf("</main>"));

describe("shell", () => {
  it("sets the page language, a skip link to the main content and the language links", () => {
    const html = mainPages.landing!("am");
    expect(html).toContain('<html lang="am">');
    expect(html).toMatch(/<a href="#main-content"[^>]*>ወደ ዋናው ይዘት ይዝለሉ<\/a>|<a href="#main-content"/);
    expect(html).toContain('<main id="main-content"');
    expect(html).toContain('href="/en" hrefLang="en" lang="en"');
    expect(html).toContain('lang="am" aria-current="true"');
  });

  it("marks the current page in the account navigation", () => {
    const html = mainPages.addresses!("en");
    expect(html).toContain('aria-current="page" href="/en/account/addresses"');
    expect(html).not.toContain('aria-current="page" href="/en/account"');
  });

  it("shows the market and its currency, and a signed-in customer's market is fixed", () => {
    expect(mainPages.landing!("en")).toContain("Ethiopia · ETB");
    expect(mainPages.landing!("en")).toContain('name="market"');
    expect(mainPages["account overview"]!("en")).not.toContain('name="market"');
  });
});

describe("landing", () => {
  it("is in Amharic on an Amharic page", () => {
    const html = mainPages.landing!("am");
    expect(main(html)).toMatch(/[\u1200-\u137f]/u);
    expect(main(html)).not.toContain("Trusted help at home");
  });

  it("shows no price and no payment method (they come from the price book and billing)", () => {
    const html = main(mainPages.landing!("en"));
    expect(html).not.toMatch(/ETB|USD|UGX|telebirr|CBE/i);
    expect(html).toContain('id="how-it-works"');
  });
});

describe("sign-in", () => {
  it("asks for the phone number with the market's calling code", () => {
    const html = mainPages["sign-in phone"]!("en");
    expect(html).toContain('type="tel"');
    expect(html).toContain('autoComplete="tel"');
    expect(html).toContain("+251");
    expect(html).toContain('name="next" value="/en/account"');
  });

  it("asks for the code with one-time-code autofill and counts down to the resend", () => {
    const html = mainPages["sign-in code"]!("en");
    expect(html).toContain('autoComplete="one-time-code"');
    expect(html).toContain('inputMode="numeric"');
    expect(html).toContain("You can ask for a new code in 42 seconds.");
    // Enabled in the server's HTML, so a visitor without JavaScript can still ask for a new code;
    // test/code-form.test.tsx checks that a hydrated page waits for the countdown.
    expect(html).toMatch(/<button type="submit"[^>]*>Send a new code/);
    expect(html).not.toMatch(/<button type="submit"[^>]*disabled=""[^>]*>Send a new code/);
  });

  it("says how long sign-in is paused", () => {
    expect(mainPages["sign-in locked"]!("en")).toContain("You can try again in 15 minutes.");
  });
});

describe("addresses", () => {
  it("lists the default address first, with its coverage, and offers make default only for the others", () => {
    const html = main(mainPages.addresses!("en"));
    expect(html.indexOf("Home")).toBeLessThan(html.indexOf("Example office"));
    expect(html).toContain("We serve this area");
    expect(html).toContain("Not served yet");
    expect(html.match(/Make default/g)).toHaveLength(1);
    expect(html).toContain("Addis Ababa, Bole, 03, Example: behind the example building, blue gate");
    expect(html).toContain("Address saved.");
  });

  it("builds the form from the market's schema, in its order and language, with the pin first", () => {
    const html = main(mainPages["new address"]!("am"));
    const order = ["pin-latitude", "field-city", "field-sub_city", "field-woreda", "field-house_number", "field-landmark", "field-label"].map((id) => html.indexOf(`id="${id}"`));
    expect(order.every((position) => position > 0)).toBe(true);
    expect([...order].sort((a, b) => a - b)).toEqual(order);
    expect(html).toContain("ክፍለ ከተማ");
    expect(html).toContain('<optgroup label="አዲስ አበባ">');
    expect(html).toContain('name="idempotencyKey" value="0195c0de-0000-7000-8000-00000000abcd"');
  });

  it("edits with the stored values and the lockVersion, without an Idempotency-Key", () => {
    const html = main(mainPages["edit address"]!("en"));
    expect(html).toContain('value="9.0000"');
    expect(html).toContain('name="lockVersion" value="0"');
    expect(html).not.toContain("idempotencyKey");
    expect(html).not.toContain("Make this my default address");
  });
});

describe("settings", () => {
  it("shows the profile, the preferences with examples, the data requests and sign-out", () => {
    const html = main(mainPages.settings!("en"));
    expect(html).toContain('value="Example"');
    expect(html).toContain("+251 900 000 001");
    expect(html).toContain("Reference DR-EXAMPLE1");
    expect(html).toContain("Cancel this request");
    expect(html).toContain("Sign out");
    expect(html).not.toContain("stepUpChallengeId");
  });
});
