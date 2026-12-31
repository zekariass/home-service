"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { actionAccess } from "@/features/account/access";
import { acceptOffer as acceptOfferCall, rejectOffer as rejectOfferCall, respondToClarification, withdrawMyRequest } from "@/lib/api/booking";
import { isUuid } from "@/lib/api/ids";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { sameOriginAction } from "@/lib/security/server-action";

import {
  failedState,
  fieldState,
  IDLE_ACCEPT_FORM,
  IDLE_BOOKING_FORM,
  readText,
  REASON_MAX_LENGTH,
  REPLY_MAX_LENGTH,
  wholeNumberOf,
  type AcceptFormState,
  type BookingFormState,
} from "./outcome";

/*
 * The customer's actions on their requests and offers (booking.yaml, implemented by P1.A1). Each
 * sends the version it was shown (`lockVersion`, `offerVersion`), so a change made meanwhile is
 * answered with 409 instead of being overwritten. Replies and reasons are personal data: never
 * logged (lib/api/http.ts logs only the operation, status and correlation ID).
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

function failed(previous: BookingFormState, error: BookingFormState["error"]): BookingFormState {
  return { ...IDLE_BOOKING_FORM, error, attempt: previous.attempt + 1 };
}

/** Withdraws a request, with the customer's optional reason; back to the request with `?status=withdrawn`. */
export const withdrawRequest = sameOriginAction(async function withdrawRequest(previous: BookingFormState, formData: FormData): Promise<BookingFormState> {
  const locale = localeOf(formData);
  const requestId = formData.get("requestId");
  if (!isUuid(requestId)) return failed(previous, "generic");
  const path = `/${locale}/account/requests/${requestId}`;
  const access = await actionAccess(locale, path);
  if (access.kind === "not-configured") return failed(previous, "generic");
  const lockVersion = wholeNumberOf(formData.get("lockVersion"), 0);
  if (lockVersion === null) return failed(previous, "generic");
  const reason = readText(formData.get("reason"), REASON_MAX_LENGTH, false);
  const typed = String(formData.get("reason") ?? "");
  if (!reason.ok) return fieldState(previous, reason.problem, typed);
  const result = await withdrawMyRequest(access.caller, requestId, lockVersion, reason.value);
  if (!result.ok) return failedState(previous, result.problem, typed);
  redirect(`${path}?status=withdrawn`);
});

/** Answers the operator's clarification question; back to the request with `?status=replied`. */
export const replyToClarification = sameOriginAction(async function replyToClarification(previous: BookingFormState, formData: FormData): Promise<BookingFormState> {
  const locale = localeOf(formData);
  const requestId = formData.get("requestId");
  if (!isUuid(requestId)) return failed(previous, "generic");
  const path = `/${locale}/account/requests/${requestId}`;
  const access = await actionAccess(locale, path);
  if (access.kind === "not-configured") return failed(previous, "generic");
  const lockVersion = wholeNumberOf(formData.get("lockVersion"), 0);
  if (lockVersion === null) return failed(previous, "generic");
  const typed = String(formData.get("message") ?? "");
  const message = readText(formData.get("message"), REPLY_MAX_LENGTH, true);
  if (!message.ok) return fieldState(previous, message.problem, typed);
  const result = await respondToClarification(access.caller, requestId, lockVersion, message.value!);
  if (!result.ok) return failedState(previous, result.problem, typed);
  redirect(`${path}?status=replied`);
});

/**
 * Accepts the version the customer was shown. Naturally idempotent (booking.yaml acceptOffer): a
 * second press, or a retry after a lost answer, returns the same agreement and invoice, so the
 * form can simply be sent again. The result is shown in place of the buttons; paying is the
 * payments flow (P1.W1c).
 */
export const acceptOffer = sameOriginAction(async function acceptOffer(previous: AcceptFormState, formData: FormData): Promise<AcceptFormState> {
  const locale = localeOf(formData);
  const offerId = formData.get("offerId");
  if (!isUuid(offerId)) return { ...IDLE_ACCEPT_FORM, error: "generic", attempt: previous.attempt + 1 };
  const access = await actionAccess(locale, `/${locale}/account/offers/${offerId}`);
  const offerVersion = wholeNumberOf(formData.get("offerVersion"), 1);
  if (access.kind === "not-configured" || offerVersion === null) return { ...IDLE_ACCEPT_FORM, error: "generic", attempt: previous.attempt + 1 };
  const result = await acceptOfferCall(access.caller, offerId, offerVersion);
  if (!result.ok) return { ...failedState(previous, result.problem), acceptance: null };
  return { ...IDLE_ACCEPT_FORM, acceptance: result.data, attempt: previous.attempt + 1 };
});

/** Rejects the version the customer was shown, with their optional reason; `?status=rejected`. */
export const rejectOffer = sameOriginAction(async function rejectOffer(previous: BookingFormState, formData: FormData): Promise<BookingFormState> {
  const locale = localeOf(formData);
  const offerId = formData.get("offerId");
  if (!isUuid(offerId)) return failed(previous, "generic");
  const path = `/${locale}/account/offers/${offerId}`;
  const access = await actionAccess(locale, path);
  const offerVersion = wholeNumberOf(formData.get("offerVersion"), 1);
  if (access.kind === "not-configured" || offerVersion === null) return failed(previous, "generic");
  const typed = String(formData.get("reason") ?? "");
  const reason = readText(formData.get("reason"), REASON_MAX_LENGTH, false);
  if (!reason.ok) return fieldState(previous, reason.problem, typed);
  const result = await rejectOfferCall(access.caller, offerId, offerVersion, reason.value);
  if (!result.ok) return failedState(previous, result.problem, typed);
  redirect(`${path}?status=rejected`);
});
