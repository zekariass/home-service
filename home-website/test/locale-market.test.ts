import { describe, expect, it } from "vitest";

import { apiBaseUrl } from "@/lib/api/config";
import { localeFromAcceptLanguage, preferredLocale, switchLocalePath } from "@/lib/i18n/locale";
import { defaultMarket, formatPhoneNumber, toE164 } from "@/lib/market/market";

describe("languages", () => {
  it("picks the best supported language of Accept-Language", () => {
    expect(localeFromAcceptLanguage("fr-FR,am;q=0.8,en;q=0.9")).toBe("en");
    expect(localeFromAcceptLanguage("am-ET")).toBe("am");
    expect(localeFromAcceptLanguage("fr, de;q=0.5")).toBeNull();
    expect(localeFromAcceptLanguage(null)).toBeNull();
  });

  it("prefers the remembered choice", () => {
    expect(preferredLocale("am", "en")).toBe("am");
    expect(preferredLocale("xx", "am")).toBe("am");
    expect(preferredLocale(undefined, null)).toBe("en");
  });

  it("switches the language segment of a path", () => {
    expect(switchLocalePath("/en/account/addresses", "am")).toBe("/am/account/addresses");
    expect(switchLocalePath("/en", "am")).toBe("/am");
    expect(switchLocalePath("/account", "am")).toBe("/am/account");
  });
});

describe("phone numbers", () => {
  it("reads a national number of the market, without its trunk prefix", () => {
    expect(toE164("0900 000 001", "ET")).toBe("+251900000001");
    expect(toE164("900-000-001", "ET")).toBe("+251900000001");
    expect(toE164("0700 000 001", "UG")).toBe("+256700000001");
  });

  it("reads an international number, for customers abroad", () => {
    expect(toE164("+44 7700 900001", "ET")).toBe("+447700900001");
    expect(toE164("00251900000001", "ET")).toBe("+251900000001");
  });

  it("refuses what is not a phone number", () => {
    expect(toE164("", "ET")).toBeNull();
    expect(toE164("12", "ET")).toBeNull();
    expect(toE164("abc", "ET")).toBeNull();
    expect(toE164("0900000001", "XX")).toBeNull();
  });

  it("groups a number for display", () => {
    expect(formatPhoneNumber("+251900000001", "ET")).toBe("+251 900 000 001");
  });
});

describe("development-only defaults", () => {
  it("are used only by a development build", () => {
    expect(apiBaseUrl({}, true)).toBe("http://localhost:8080");
    expect(apiBaseUrl({}, false)).toBeNull();
    expect(apiBaseUrl({ HOME_SERVICE_API_BASE_URL: "https://api.example.com/" }, false)).toBe("https://api.example.com");
    expect(defaultMarket({}, true)).toBe("ET");
    expect(defaultMarket({}, false)).toBeNull();
    expect(defaultMarket({ HOME_WEBSITE_DEFAULT_MARKET: "UG" }, false)).toBe("UG");
  });
});
