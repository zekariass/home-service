import { describe, expect, it } from "vitest";

import { cursorOf, idPath, isUuid, queryOf } from "@/lib/api/ids";

/* Values from a form or a link never change an API path or add a parameter (lib/api/ids.ts). */

const ID = "01942a10-0000-7a00-8000-000000000101";

describe("record IDs in paths", () => {
  it("puts a UUID into the path", () => {
    expect(idPath("/api/v1/offers", ID, "/acceptance")).toBe(`/api/v1/offers/${ID}/acceptance`);
    expect(isUuid(ID.toUpperCase())).toBe(true);
  });

  it.each(["../admin", `${ID}/../x`, `${ID}?x=1`, "", "01942a10-0000-7a00-8000-00000000010", " " + ID])("refuses %j", (value) => {
    expect(() => idPath("/api/v1/offers", value)).toThrow("Not an ID");
    expect(isUuid(value)).toBe(false);
  });
});

describe("cursors", () => {
  it("keeps an opaque cursor and drops anything else", () => {
    expect(cursorOf("eyJhIjoxfQ==.v2_~-")).toBe("eyJhIjoxfQ==.v2_~-");
    for (const value of ["", "a&limit=100", "a/b", "a b", "x".repeat(201), ["a"], undefined, 3]) expect(cursorOf(value)).toBeNull();
  });
});

describe("query strings", () => {
  it("encodes every value and leaves out the unset ones", () => {
    expect(queryOf({ period: "UPCOMING", cursor: "a&b=c", agreementId: null, limit: undefined })).toBe("?period=UPCOMING&cursor=a%26b%3Dc");
    expect(queryOf({ status: ["OFFERED", "ACCEPTED"] })).toBe("?status=OFFERED&status=ACCEPTED");
    expect(queryOf({ cursor: null })).toBe("");
  });
});
