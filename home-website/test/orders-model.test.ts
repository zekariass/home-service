import { toQR } from "toqr";
import { describe, expect, it } from "vitest";

import { canConfirmCompletion, checkInCodeState, codeDigits, hasCheckInCode, visitSteps } from "@/features/orders/model";
import { QR_LEVEL_M, qrDrawing } from "@/features/orders/qr";
import { parseRating, ratingFailure, IDLE_RATING_FORM, showsRatingNotice } from "@/features/orders/rating";
import { PROBLEM_TYPES, type ApiProblem } from "@/lib/api/http";

import { checkInCode, completedVisit, visit } from "./booking-fixtures";

function form(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
}

const problem = (status: number | null, type: string | null = null, extra: Partial<ApiProblem> = {}): ApiProblem => ({ status, type, correlationId: "c-1", retryAfterSeconds: null, errors: [], ...extra });

describe("what a visit shows", () => {
  it("has a check-in code only while the provider is confirmed or on the way", () => {
    expect(hasCheckInCode("PROVIDER_CONFIRMED")).toBe(true);
    expect(hasCheckInCode("EN_ROUTE")).toBe(true);
    expect(["SCHEDULED", "ARRIVED", "IN_PROGRESS", "COMPLETED", "CANCELLED"].some((status) => hasCheckInCode(status as never))).toBe(false);
  });

  it("offers to confirm a completed visit once", () => {
    expect(canConfirmCompletion(completedVisit)).toBe(true);
    expect(canConfirmCompletion({ ...completedVisit, completionConfirmedAt: completedVisit.completedAt! })).toBe(false);
    expect(canConfirmCompletion(visit)).toBe(false);
  });

  it("places the visit on the timeline, or not at all when it ended otherwise", () => {
    expect(visitSteps("EN_ROUTE")?.map((step) => step.state)).toEqual(["done", "done", "current", "upcoming", "upcoming"]);
    expect(visitSteps("SCHEDULED")?.map((step) => step.state)).toEqual(["current", "upcoming", "upcoming", "upcoming", "upcoming"]);
    expect(visitSteps("COMPLETED")?.every((step) => step.state === "done")).toBe(true);
    expect(visitSteps("MISSED")).toBeNull();
  });

  it("splits the code into its four digits", () => {
    expect(codeDigits(checkInCode.code)).toEqual(["4", "8", "2", "9"]);
    expect(codeDigits("12345")).toEqual(["12345"]);
  });
});

describe("the check-in QR code", () => {
  it("draws one square per dark module of the encoded value, inside a quiet zone", () => {
    const bitmap = toQR(checkInCode.qrValue, QR_LEVEL_M);
    const modules = Math.sqrt(bitmap.length);
    const drawing = qrDrawing(checkInCode.qrValue)!;
    expect(drawing.size).toBe(modules + 8);
    expect(drawing.path.match(/M/g)?.length).toBe(bitmap.filter((bit) => bit === 1).length);
    // The top-left finder pattern starts at the quiet zone's edge.
    expect(drawing.path.startsWith("M4 4h1v1h-1z")).toBe(true);
    expect(qrDrawing("")).toBeNull();
  });

  it("uses error correction level M", () => {
    const pathOf = (bitmap: Uint8Array) => {
      const modules = Math.sqrt(bitmap.length);
      return [...bitmap].flatMap((bit, index) => (bit === 1 ? [`M${(index % modules) + 4} ${Math.floor(index / modules) + 4}h1v1h-1z`] : [])).join("");
    };
    // toqr's levels: M 0, L 1, H 2, Q 3. Each gives another bitmap; the one drawn is M's.
    const paths = [0, 1, 2, 3].map((level) => pathOf(toQR(checkInCode.qrValue, level as typeof QR_LEVEL_M)));
    expect(new Set(paths).size).toBe(4);
    expect(qrDrawing(checkInCode.qrValue)!.path).toBe(paths[0]);
  });
});

describe("the rating form", () => {
  const aspects = ["punctuality", "quality"];

  it("sends the overall score, the market's aspects that were scored and the feedback", () => {
    const parsed = parseRating(form({ overall: "4", "aspect.punctuality": "5", "aspect.unknown": "1", feedback: "  Example feedback  " }), aspects);
    expect(parsed).toEqual({ ok: true, input: { overall: 4, aspects: [{ code: "punctuality", score: 5 }], feedback: "Example feedback" } });
  });

  it("needs an overall score from 1 to 5 and refuses a NUL in the feedback", () => {
    expect(parseRating(form({}), aspects)).toEqual({ ok: false, fieldErrors: { overall: "overallRequired" } });
    expect(parseRating(form({ overall: "6" }), aspects)).toEqual({ ok: false, fieldErrors: { overall: "overallRequired" } });
    expect(parseRating(form({ overall: "3", feedback: "x\u0000" }), aspects)).toEqual({ ok: false, fieldErrors: { feedback: "feedbackInvalid" } });
    expect(parseRating(form({ overall: "3", feedback: "x".repeat(1001) }), aspects)).toEqual({ ok: false, fieldErrors: { feedback: "feedbackTooLong" } });
  });

  it("keeps the key after a lost answer and uses a new one after a refusal", () => {
    const sent = "0195c0de-0000-7000-8000-00000000abcf";
    expect(ratingFailure(IDLE_RATING_FORM, problem(null, null, { mayHaveTakenEffect: true }), {}, sent, () => "new-key").idempotencyKey).toBe(sent);
    expect(ratingFailure(IDLE_RATING_FORM, problem(409, PROBLEM_TYPES.idempotencyInProgress), {}, sent, () => "new-key").idempotencyKey).toBe(sent);
    expect(ratingFailure(IDLE_RATING_FORM, problem(422, PROBLEM_TYPES.idempotencyKeyReused), {}, sent, () => "new-key")).toMatchObject({ idempotencyKey: "new-key", error: "keyReused" });
    expect(ratingFailure(IDLE_RATING_FORM, problem(500), {}, sent, () => "new-key")).toMatchObject({ idempotencyKey: sent, error: "unknownOutcome" });
    expect(ratingFailure(IDLE_RATING_FORM, problem(409, "urn:home-service:problem:fulfilment-state-conflict"), {}, sent, () => "new-key")).toMatchObject({ idempotencyKey: "new-key", error: "stateChanged" });
  });
});

describe("the rating form's notice", () => {
  const sent = "0195c0de-0000-7000-8000-00000000abcf";

  it("is shown for every refusal the form has no field for, a 422 from the API included", () => {
    for (const refusal of [problem(422, PROBLEM_TYPES.idempotencyKeyReused), problem(422, null, { errors: [{ pointer: "/aspects/0/score", code: "out_of_range" }] }), problem(409)]) {
      expect(showsRatingNotice(ratingFailure(IDLE_RATING_FORM, refusal, {}, sent, () => "new-key"))).toBe(true);
    }
  });

  it("is not shown while a field shows its own error, or before anything was sent", () => {
    expect(showsRatingNotice({ error: "invalid", fieldErrors: { overall: "overallRequired" } })).toBe(false);
    expect(showsRatingNotice(IDLE_RATING_FORM)).toBe(false);
  });
});

describe("the check-in code on the visit page", () => {
  it("is the code, the recipient's only for a gift payer (403), unavailable otherwise, or not asked for", () => {
    expect(checkInCodeState({ ok: true, status: 200, data: checkInCode, correlationId: null })).toEqual({ kind: "code", code: checkInCode });
    expect(checkInCodeState({ ok: false, problem: problem(403) })).toEqual({ kind: "recipient-only" });
    expect(checkInCodeState({ ok: false, problem: problem(409) })).toEqual({ kind: "unavailable" });
    expect(checkInCodeState({ ok: false, problem: problem(null) })).toEqual({ kind: "unavailable" });
    expect(checkInCodeState(null)).toEqual({ kind: "none" });
  });
});
