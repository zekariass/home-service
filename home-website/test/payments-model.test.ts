import { describe, expect, it } from "vitest";

import {
  attemptScreen,
  countdown,
  failedPayState,
  fieldErrorsOf,
  groupMethods,
  IDLE_PAY_FORM,
  isZeroAmount,
  keepsKey,
  maskedPhoneEnding,
  methodInitials,
  methodName,
  paymentErrorOf,
  readPayForm,
  reloadNoticeOf,
  safeCheckoutUrl,
  startInput,
  type PayFormValues,
} from "@/features/payments/model";
import type { ApiProblem } from "@/lib/api/http";
import { toE164 } from "@/lib/market/market";

import { NOW } from "./fixtures";
import { card, progress, wallet } from "./payment-fixtures";

/* The pay flow's rules (features/payments/model.ts), against billing.yaml's CHECKOUT STATE, PAYMENT STATUS and RETRY. */

const problem = (status: number | null, type: string | null = null, extra: Partial<ApiProblem> = {}): ApiProblem => ({ status, type, correlationId: "0b7c2d3e-example-correlation", retryAfterSeconds: null, errors: [], ...extra });
const URN = (name: string) => `urn:home-service:problem:${name}`;
const KEY = "0195c0de-0000-7000-8000-00000000abcf";
const NEW_KEY = "0195c0de-0000-7000-8000-00000000abd0";

const values: PayFormValues = { method: "fake-wallet", phoneInput: "0900 000 001", expectedAmount: { amount: "8370.00", currency: "ETB" }, phoneMethods: ["fake-wallet"], acknowledged: false, uncertain: false, idempotencyKey: KEY };

describe("what a refused or unanswered start means", () => {
  it.each([
    [problem(409, URN("payment-amount-changed")), "amountChanged"],
    [problem(409, URN("payment-in-progress")), "inProgress"],
    [problem(409, URN("payment-state-conflict")), "stateChanged"],
    [problem(409, URN("earlier-payment-awaiting")), "earlierAwaiting"],
    [problem(409, URN("payment-attempts-exhausted")), "attemptsExhausted"],
    [problem(409, URN("idempotency-request-in-progress")), "requestInProgress"],
    [problem(409, URN("concurrent-change")), "concurrentChange"],
    [problem(422, URN("idempotency-key-reused")), "keyReused"],
    [problem(422, URN("invalid-input")), "invalid"],
    [problem(429), "tooManyRequests"],
    [problem(401), "sessionEnded"],
    [problem(404), "notFound"],
    [problem(503, URN("payment-gateway-unavailable")), "gatewayUnavailable"],
    [problem(503), "unknownOutcome"],
    [problem(500), "unknownOutcome"],
    [problem(502), "unknownOutcome"],
    [problem(null, null, { mayHaveTakenEffect: true }), "unknownOutcome"],
    [problem(null), "generic"],
  ] as const)("%o is %s", (given, error) => {
    expect(paymentErrorOf(given)).toBe(error);
  });

  it("reads a link's 410 as expired, its 404 as not valid, and its 400 (a malformed body) as the generic error", () => {
    expect(paymentErrorOf(problem(410, URN("payment-link-expired")), "link")).toBe("linkExpired");
    expect(paymentErrorOf(problem(404), "link")).toBe("linkInvalid");
    expect(paymentErrorOf(problem(400), "link")).toBe("generic");
  });

  it("keeps the key only while the attempt may exist: a lost answer, any 5xx, a request still being handled", () => {
    expect(["unknownOutcome", "gatewayUnavailable", "requestInProgress"].every((error) => keepsKey(error as never))).toBe(true);
    for (const error of ["amountChanged", "inProgress", "stateChanged", "earlierAwaiting", "keyReused", "invalid", "tooManyRequests", "generic", "concurrentChange"] as const) expect(keepsKey(error)).toBe(false);
  });

  it("locks the same request with the same key after a 503, and says how long to wait", () => {
    const state = failedPayState(IDLE_PAY_FORM, problem(503, URN("payment-gateway-unavailable"), { retryAfterSeconds: 30 }), values, KEY, () => NEW_KEY);
    expect(state).toMatchObject({ error: "gatewayUnavailable", locked: true, idempotencyKey: KEY, retryAfterSeconds: 30, acknowledged: false, attempt: 1 });
    expect(state.inputs).toEqual({ method: "fake-wallet", phone: "0900 000 001" });
  });

  it("after earlier-payment-awaiting, resends the same request acknowledged with the same key (billing.yaml RETRY)", () => {
    const state = failedPayState(IDLE_PAY_FORM, problem(409, URN("earlier-payment-awaiting"), { earlierAttempts: [{ method: "fake-wallet", channel: "PAYMENT_LINK" }] }), values, KEY, () => NEW_KEY);
    expect(state).toMatchObject({ error: "earlierAwaiting", locked: true, acknowledged: true, idempotencyKey: KEY, earlierAttempts: [{ method: "fake-wallet", channel: "PAYMENT_LINK" }] });
  });

  describe("once a request with the key may have started a payment", () => {
    const uncertain = failedPayState(IDLE_PAY_FORM, problem(null, null, { mayHaveTakenEffect: true }), values, KEY, () => NEW_KEY);

    it("is uncertain, locked, with the same key", () => {
      expect(uncertain).toMatchObject({ error: "unknownOutcome", locked: true, uncertain: true, idempotencyKey: KEY });
    });

    it.each([
      ["429", problem(429, null, { retryAfterSeconds: 60 }), "tooManyRequests"],
      ["a refused connection", problem(null), "unknownOutcome"],
      ["403", problem(403), "unknownOutcome"],
      ["409 concurrent-change", problem(409, URN("concurrent-change")), "unknownOutcome"],
      ["401", problem(401), "sessionEnded"],
      ["another 500", problem(500), "unknownOutcome"],
      ["503 payment-gateway-unavailable", problem(503, URN("payment-gateway-unavailable")), "gatewayUnavailable"],
      ["409 idempotency-request-in-progress", problem(409, URN("idempotency-request-in-progress")), "requestInProgress"],
    ] as const)("stays locked with the same key after %s, and never says the payment was not started", (_name, answer, error) => {
      const state = failedPayState(uncertain, answer, values, KEY, () => NEW_KEY);
      expect(state).toMatchObject({ error, locked: true, uncertain: true, idempotencyKey: KEY });
      expect(state.error).not.toBe("generic");
    });

    it("stays uncertain from the hidden field alone, as a post without JavaScript starts from the initial state", () => {
      expect(failedPayState(IDLE_PAY_FORM, problem(429), { ...values, uncertain: true }, KEY, () => NEW_KEY)).toMatchObject({ error: "tooManyRequests", locked: true, uncertain: true, idempotencyKey: KEY });
      // Without it, a 429 is a definite refusal: a new key.
      expect(failedPayState(IDLE_PAY_FORM, problem(429), values, KEY, () => NEW_KEY)).toMatchObject({ locked: false, uncertain: false, idempotencyKey: NEW_KEY });
    });

    it("keeps the doubt through the earlier-payment warning", () => {
      expect(failedPayState(uncertain, problem(409, URN("earlier-payment-awaiting")), values, KEY, () => NEW_KEY)).toMatchObject({ error: "earlierAwaiting", locked: true, uncertain: true, idempotencyKey: KEY });
    });

    it("is settled by an answer the API keeps for the key: a 422 gives a new key", () => {
      const state = failedPayState(uncertain, problem(422, URN("invalid-input"), { errors: [{ pointer: "/phoneNumber", code: "phone_number_invalid" }] }), values, KEY, () => NEW_KEY);
      expect(state).toMatchObject({ error: "invalid", locked: false, uncertain: false, idempotencyKey: NEW_KEY });
    });
  });

  it("gives a new key after a definite refusal, with the field errors of a 422", () => {
    const state = failedPayState(IDLE_PAY_FORM, problem(422, URN("invalid-input"), { errors: [{ pointer: "/phoneNumber", code: "phone_number_invalid" }] }), values, KEY, () => NEW_KEY);
    expect(state).toMatchObject({ error: "invalid", locked: false, idempotencyKey: NEW_KEY, fieldErrors: { phone: "phoneInvalid" } });
  });

  it("maps every input error code of the contract to a field", () => {
    expect(fieldErrorsOf([{ pointer: "/method", code: "method_not_available" }, { pointer: "/phoneNumber", code: "phone_number_limit_reached" }])).toEqual({ method: "methodNotAvailable", phone: "phoneLimitReached" });
    expect(fieldErrorsOf([{ pointer: "/phoneNumber", code: "phone_number_required" }])).toEqual({ phone: "phoneRequired" });
  });

  it("reads a reload notice only from its own words", () => {
    expect(reloadNoticeOf("amountChanged")).toBe("amountChanged");
    expect(reloadNoticeOf("<script>")).toBeNull();
    expect(reloadNoticeOf(["amountChanged"])).toBeNull();
  });
});

describe("the start's body", () => {
  const e164 = (input: string) => toE164(input, "ET");

  it("sends the shown amount back as expectedAmount and the number in E.164 for a method that prompts one", () => {
    expect(startInput(values, e164)).toEqual({ ok: true, input: { method: "fake-wallet", expectedAmount: { amount: "8370.00", currency: "ETB" }, phoneNumber: "+251900000001", acknowledgeEarlierAttemptAwaiting: false } });
  });

  it("never sends a number for a method that does not prompt one", () => {
    const result = startInput({ ...values, method: "fake-card" }, e164);
    expect(result).toEqual({ ok: true, input: { method: "fake-card", expectedAmount: { amount: "8370.00", currency: "ETB" }, acknowledgeEarlierAttemptAwaiting: false } });
  });

  it("carries the acknowledgement when the customer went on after the warning", () => {
    const result = startInput({ ...values, acknowledged: true }, e164);
    expect(result.ok && result.input.acknowledgeEarlierAttemptAwaiting).toBe(true);
  });

  it("asks for a method, and for a usable number", () => {
    expect(startInput({ ...values, method: "" }, e164)).toEqual({ ok: false, fieldErrors: { method: "methodRequired" } });
    expect(startInput({ ...values, phoneInput: "" }, e164)).toEqual({ ok: false, fieldErrors: { phone: "phoneRequired" } });
    expect(startInput({ ...values, phoneInput: "12" }, e164)).toEqual({ ok: false, fieldErrors: { phone: "phoneInvalid" } });
  });

  it("refuses a form whose amount fields were changed, and drops a malformed key", () => {
    const form = (entries: Record<string, string>) => {
      const data = new FormData();
      for (const [name, value] of Object.entries(entries)) data.set(name, value);
      return data;
    };
    expect(readPayForm(form({ method: "fake-wallet", expectedAmount: "8,370", expectedCurrency: "ETB" }))).toBeNull();
    expect(readPayForm(form({ method: "fake-wallet", expectedAmount: "8370.00", expectedCurrency: "etb" }))).toBeNull();
    const read = readPayForm(form({ method: "fake-wallet", expectedAmount: "8370.00", expectedCurrency: "ETB", idempotencyKey: "short", phoneMethods: "fake-wallet,BAD CODE", acknowledge: "true" }));
    expect(read).toMatchObject({ idempotencyKey: null, phoneMethods: ["fake-wallet"], acknowledged: true });
  });
});

describe("the screen of an attempt (Design §10.5)", () => {
  it.each([
    [{}, "approve"],
    [{ customerActionExpiresAt: new Date(NOW - 1).toISOString() }, "takingLonger"],
    [{ customerActionExpiresAt: undefined }, "approve"],
    [{ customerAction: "REDIRECT" as const }, "redirect"],
    [{ status: "CREATED" as const }, "starting"],
    [{ status: "PROCESSING" as const }, "confirming"],
    [{ status: "VERIFICATION_PENDING" as const }, "confirming"],
    [{ status: "SUCCEEDED" as const }, "paid"],
    [{ status: "FAILED" as const }, "failed"],
    [{ status: "EXPIRED" as const }, "expired"],
    [{ status: "CANCELLED" as const }, "cancelled"],
    [{ status: "DUPLICATE" as const }, "duplicate"],
    [{ status: "REFUNDED" as const }, "refunded"],
    [{ status: "PARTIALLY_REFUNDED" as const }, "refunded"],
    [{ status: "DISPUTED" as const }, "disputed"],
    [{ status: "CHARGED_BACK" as const }, "reversed"],
  ])("%o shows %s", (change, screen) => {
    expect(attemptScreen(progress(change), NOW)).toBe(screen);
  });

  it("never shows a pending payment as failed when its countdown has run out", () => {
    const late = progress({ customerActionExpiresAt: new Date(NOW - 60_000).toISOString() });
    expect(attemptScreen(late, NOW)).toBe("takingLonger");
    expect(attemptScreen(late, NOW)).not.toBe("failed");
  });

  it("says the invoice is paid when another attempt paid it", () => {
    expect(attemptScreen(progress({ status: "FAILED" }, { checkoutState: "PAID" }), NOW)).toBe("paid");
  });

  it("counts down from the expiry, and stops at it", () => {
    expect(countdown(new Date(NOW + 272_000).toISOString(), NOW)).toEqual({ minutes: 4, seconds: 32 });
    expect(countdown(new Date(NOW).toISOString(), NOW)).toBeNull();
    expect(countdown(undefined, NOW)).toBeNull();
  });
});

describe("what the checkout shows of methods and amounts", () => {
  it("groups methods as the design orders them: mobile money before cards", () => {
    expect(groupMethods([card, wallet]).map((group) => group.group)).toEqual(["MOBILE_MONEY", "CARD"]);
  });

  it("names a method in the page's language, else in English, and draws its initials instead of a remote logo", () => {
    expect(methodName("am", wallet)).toBe("የሙከራ ዋሌት");
    expect(methodName("en", { code: "x", names: [{ language: "om", name: "Fakkeenya" }] })).toBe("Fakkeenya");
    expect(methodInitials("Example wallet (fake)")).toBe("EW");
    expect(methodInitials("telebirr")).toBe("TE");
  });

  it("shows only the last digits of a masked number", () => {
    expect(maskedPhoneEnding("+**********12")).toBe("12");
    expect(maskedPhoneEnding(undefined)).toBeNull();
  });

  it("goes only to an https gateway page without credentials", () => {
    expect(safeCheckoutUrl("https://checkout.example.test/pay/1")).toBe("https://checkout.example.test/pay/1");
    expect(safeCheckoutUrl("http://checkout.example.test/pay/1")).toBeNull();
    expect(safeCheckoutUrl("javascript:alert(1)")).toBeNull();
    expect(safeCheckoutUrl("https://user:secret@checkout.example.test/")).toBeNull();
  });

  it("reads zero amounts from the string, without arithmetic", () => {
    expect(isZeroAmount("0.00")).toBe(true);
    expect(isZeroAmount("0")).toBe(true);
    expect(isZeroAmount("0.01")).toBe(false);
  });
});
