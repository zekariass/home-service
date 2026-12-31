"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { actionAccess } from "@/features/account/access";
import { failedState, IDLE_BOOKING_FORM, type BookingFormState } from "@/features/requests/outcome";
import { confirmMyVisitCompletion, createMyVisitRating, getMyVisit } from "@/lib/api/fulfilment";
import { IDEMPOTENCY_KEY } from "@/lib/api/http";
import { isUuid } from "@/lib/api/ids";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { sameOriginAction } from "@/lib/security/server-action";

import { IDLE_RATING_FORM, parseRating, ratingFailure, ratingInputs, type RatingFormState } from "./rating";

/*
 * The customer's actions on their visits (fulfilment.yaml, `x-implementation: planned`: built
 * against the contract and its mock until the fulfilment module implements them). Feedback is
 * personal data, and the check-in code is a secret: neither is ever logged or put in a URL.
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

/** Confirms that the completed visit was done; back to the visit with `?status=confirmed`. */
export const confirmVisitCompletion = sameOriginAction(async function confirmVisitCompletion(previous: BookingFormState, formData: FormData): Promise<BookingFormState> {
  const locale = localeOf(formData);
  const occurrenceId = formData.get("occurrenceId");
  if (!isUuid(occurrenceId)) return { ...IDLE_BOOKING_FORM, error: "generic", attempt: previous.attempt + 1 };
  const path = `/${locale}/account/visits/${occurrenceId}`;
  const access = await actionAccess(locale, path);
  if (access.kind === "not-configured") return { ...IDLE_BOOKING_FORM, error: "generic", attempt: previous.attempt + 1 };
  const result = await confirmMyVisitCompletion(access.caller, occurrenceId);
  if (!result.ok) return failedState(previous, result.problem);
  redirect(`${path}?status=confirmed`);
});

/**
 * Rates the visit once, with the key of the page it was shown on (fulfilment.yaml: a repeated
 * submission with the same key and body answers with the same rating). The aspects asked about
 * are read from the visit again, never taken from the form.
 */
export const rateVisit = sameOriginAction(async function rateVisit(previous: RatingFormState, formData: FormData): Promise<RatingFormState> {
  const locale = localeOf(formData);
  const occurrenceId = formData.get("occurrenceId");
  const newKey = () => crypto.randomUUID();
  if (!isUuid(occurrenceId)) return { ...IDLE_RATING_FORM, error: "generic", idempotencyKey: newKey(), attempt: previous.attempt + 1 };
  const path = `/${locale}/account/visits/${occurrenceId}`;
  const access = await actionAccess(locale, `${path}/rate`);
  const key = formData.get("idempotencyKey");
  if (access.kind === "not-configured" || typeof key !== "string" || !IDEMPOTENCY_KEY.test(key)) {
    return { ...IDLE_RATING_FORM, error: "generic", idempotencyKey: newKey(), attempt: previous.attempt + 1 };
  }
  const visit = await getMyVisit(access.caller, occurrenceId);
  if (!visit.ok) return ratingFailure(previous, visit.problem, {}, key, () => key);
  const aspects = visit.data.rating.aspects ?? [];
  const inputs = ratingInputs(formData, aspects);
  const parsed = parseRating(formData, aspects);
  if (!parsed.ok) return { ...IDLE_RATING_FORM, error: "invalid", fieldErrors: parsed.fieldErrors, inputs, idempotencyKey: key, attempt: previous.attempt + 1 };
  const result = await createMyVisitRating(access.caller, occurrenceId, parsed.input, key);
  if (!result.ok) return ratingFailure(previous, result.problem, inputs, key, newKey);
  redirect(`${path}?status=rated`);
});
