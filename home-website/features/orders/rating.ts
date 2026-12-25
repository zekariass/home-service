import type { CustomerRatingInput } from "@/lib/api/fulfilment";
import type { ApiProblem } from "@/lib/api/http";
import { PROBLEM_TYPES } from "@/lib/api/http";
import { bookingErrorOf, readText, type BookingError } from "@/features/requests/outcome";

/*
 * The rating form (fulfilment.yaml createMyVisitRating): an overall score, a score per aspect the
 * market asks about, and optional feedback. Pure functions, tested without a server. Feedback is
 * personal data: never logged.
 */

/** fulfilment.yaml CustomerRatingInput.feedback. */
export const FEEDBACK_MAX_LENGTH = 1000;
/** fulfilment.yaml CustomerRatingInput.aspects: at most 10. */
const MAX_ASPECTS = 10;
const ASPECT_CODE = /^[a-z][a-z0-9_-]{0,39}$/;

export const SCORES = [1, 2, 3, 4, 5] as const;

export type RatingFieldError = "overallRequired" | "feedbackTooLong" | "feedbackInvalid";

/** Why a rating did not go through: as a booking action, or its key was used before with other answers. */
export type RatingError = BookingError | "keyReused";

export interface RatingFormState {
  readonly error: RatingError | null;
  readonly fieldErrors: Readonly<Record<string, RatingFieldError>>;
  /** What the customer chose and typed, given back after an error. */
  readonly inputs: Readonly<Record<string, string>>;
  /** The key for the next submission: the same one after a lost answer, a new one after a refusal. */
  readonly idempotencyKey: string | null;
  readonly reference: string | null;
  readonly attempt: number;
}

export const IDLE_RATING_FORM: RatingFormState = { error: null, fieldErrors: {}, inputs: {}, idempotencyKey: null, reference: null, attempt: 0 };

function score(value: FormDataEntryValue | null): number | null {
  return typeof value === "string" && /^[1-5]$/.test(value) ? Number(value) : null;
}

/** The form's values as the API takes them, or what is wrong with them. Only the market's aspects are read. */
export function parseRating(
  formData: FormData,
  aspects: readonly string[],
): { readonly ok: true; readonly input: CustomerRatingInput } | { readonly ok: false; readonly fieldErrors: Readonly<Record<string, RatingFieldError>> } {
  const fieldErrors: Record<string, RatingFieldError> = {};
  const overall = score(formData.get("overall"));
  if (overall === null) fieldErrors.overall = "overallRequired";
  const feedback = readText(formData.get("feedback"), FEEDBACK_MAX_LENGTH, false);
  if (!feedback.ok) fieldErrors.feedback = feedback.problem === "tooLong" ? "feedbackTooLong" : "feedbackInvalid";
  if (overall === null || !feedback.ok) return { ok: false, fieldErrors };
  const scores = [...new Set(aspects)]
    .filter((code) => ASPECT_CODE.test(code))
    .slice(0, MAX_ASPECTS)
    .flatMap((code) => {
      const value = score(formData.get(`aspect.${code}`));
      return value === null ? [] : [{ code, score: value }];
    });
  return {
    ok: true,
    input: { overall, ...(scores.length > 0 ? { aspects: scores } : {}), ...(feedback.value !== null ? { feedback: feedback.value } : {}) },
  };
}

/** The values to give back to the form after an error. */
export function ratingInputs(formData: FormData, aspects: readonly string[]): Record<string, string> {
  const inputs: Record<string, string> = {};
  for (const name of ["overall", "feedback", ...aspects.map((code) => `aspect.${code}`)]) {
    const value = formData.get(name);
    if (typeof value === "string") inputs[name] = value.slice(0, FEEDBACK_MAX_LENGTH + 100);
  }
  return inputs;
}

/**
 * A refused rating. After a lost answer the same key is kept, so sending again cannot rate twice;
 * after any answer from the API a new key is used, because the API refuses a key used before with
 * a different body (422 idempotency-key-reused).
 */
export function ratingFailure(previous: RatingFormState, problem: ApiProblem, inputs: Record<string, string>, sentKey: string, newKey: () => string): RatingFormState {
  const error: RatingError =
    problem.type === PROBLEM_TYPES.idempotencyInProgress ? "concurrentChange" : problem.type === PROBLEM_TYPES.idempotencyKeyReused ? "keyReused" : bookingErrorOf(problem);
  return {
    error,
    fieldErrors: {},
    inputs,
    idempotencyKey: error === "unknownOutcome" || problem.type === PROBLEM_TYPES.idempotencyInProgress ? sentKey : newKey(),
    reference: problem.correlationId,
    attempt: previous.attempt + 1,
  };
}

/**
 * Whether the form shows its error notice: for every error that is not about a field, a 422 from
 * the API included (it has no field the form could mark), so a refusal is never silent.
 */
export function showsRatingNotice(state: Pick<RatingFormState, "error" | "fieldErrors">): boolean {
  return state.error !== null && Object.keys(state.fieldErrors).length === 0;
}
