import { describe, expect, it } from "vitest";

import { addressWriteFailure, apiInputErrors, parseAddressForm, pinValue } from "@/features/addresses/form";
import { addressFormModel, addressSummary } from "@/features/addresses/model";
import type { ApiProblem } from "@/lib/api/http";

import { addressSchema, cities, subCities } from "./market-fixtures";

const read = (values: Record<string, string>) => (name: string) => values[name] ?? "";
const subCitiesOf = (cityId: string) => subCities.get(cityId) ?? null;

const complete = {
  label: "Home",
  "pin.latitude": "9.0000",
  "pin.longitude": "38.7500",
  "value.city": cities[0]!.id,
  "value.sub_city": subCities.get(cities[0]!.id)![0]!.id,
  "value.woreda": "03",
  "value.landmark": "Example: blue gate",
};

describe("address form", () => {
  it("reads the schema's fields into the contract's values, pin as latitude,longitude", () => {
    const parsed = parseAddressForm(read({ ...complete, isDefault: "on" }), addressSchema.fields, cities, subCitiesOf);
    expect(parsed.fieldErrors).toEqual({});
    expect(parsed).toMatchObject({
      label: "Home",
      isDefault: true,
      values: { location: "9.0000,38.7500", city: complete["value.city"], sub_city: complete["value.sub_city"], woreda: "03", landmark: "Example: blue gate" },
    });
    expect(parsed.values).not.toHaveProperty("house_number");
  });

  it("asks for the required fields and the address's name", () => {
    const parsed = parseAddressForm(read({}), addressSchema.fields, cities, subCitiesOf);
    expect(parsed.fieldErrors).toEqual({ label: "required", location: "required", "value.city": "required", "value.sub_city": "required", "value.landmark": "required" });
  });

  it("refuses a pin out of range, a sub-city of another city and a value too long", () => {
    const parsed = parseAddressForm(
      read({ ...complete, "pin.latitude": "91", "value.sub_city": "01a2a7ec-2203-7072-8f15-000000000000", "value.landmark": "x".repeat(201) }),
      addressSchema.fields,
      cities,
      subCitiesOf,
    );
    expect(parsed.fieldErrors).toEqual({ location: "invalidLocation", "value.sub_city": "unknownSubCity", "value.landmark": "tooLong" });
  });

  it("validates pins", () => {
    expect(pinValue("9.03", "38.74")).toBe("9.03,38.74");
    expect(pinValue("-90", "180")).toBe("-90,180");
    expect(pinValue("9.03", "")).toBeNull();
    expect(pinValue("nine", "38")).toBeNull();
    expect(pinValue("9", "181")).toBeNull();
  });

  it("maps the API's 422 pointers to the form's fields", () => {
    expect(
      apiInputErrors(
        [
          { pointer: "/values/landmark", code: "required" },
          { pointer: "/values/sub_city", code: "unknown_sub_city" },
          { pointer: "/values/location", code: "out_of_range" },
          { pointer: "/label", code: "too_long" },
        ],
        addressSchema.fields,
      ),
    ).toEqual({ error: "invalid", fieldErrors: { "value.landmark": "required", "value.sub_city": "unknownSubCity", location: "invalidLocation", label: "tooLong" } });
    expect(apiInputErrors([{ pointer: "", code: "too_many_addresses" }], addressSchema.fields).error).toBe("tooManyAddresses");
  });

  const problem = (status: number, extra: Partial<ApiProblem> = {}): ApiProblem => ({ status, type: null, correlationId: "c-1", retryAfterSeconds: null, errors: [], ...extra });

  it("keeps the Idempotency-Key for a retry, and changes it when the body may change", () => {
    const newKey = () => "new-key-0000000000000";
    expect(addressWriteFailure(problem(503), addressSchema.fields, {}, newKey)).toMatchObject({ error: "unavailable", idempotencyKey: null });
    expect(addressWriteFailure(problem(409, { type: "urn:home-service:problem:idempotency-request-in-progress" }), addressSchema.fields, {}, newKey)).toMatchObject({
      error: "inProgress",
      idempotencyKey: null,
    });
    expect(addressWriteFailure(problem(422, { errors: [{ pointer: "/values/landmark", code: "required" }] }), addressSchema.fields, {}, newKey)).toMatchObject({
      error: "invalid",
      idempotencyKey: "new-key-0000000000000",
    });
    expect(addressWriteFailure(problem(409, { type: "urn:home-service:problem:concurrent-change" }), addressSchema.fields, {}, newKey).error).toBe("conflict");
    expect(addressWriteFailure(problem(429, { retryAfterSeconds: 120 }), addressSchema.fields, {}, newKey)).toMatchObject({ error: "tooManyChanges", minutes: 2 });
    expect(addressWriteFailure(problem(401), addressSchema.fields, {}, newKey).error).toBe("sessionEnded");
  });

  it("summarises an address with the names of its city and sub-city, in the page's language", () => {
    const model = addressFormModel("am", addressSchema, cities, subCities);
    const summary = addressSummary({ values: { location: "9,38", city: complete["value.city"], sub_city: complete["value.sub_city"], woreda: "03", landmark: "Example: blue gate" } }, model);
    expect(summary).toBe("አዲስ አበባ, ቦሌ, 03, Example: blue gate");
  });
});
