"use server";

import { isLocale, type Locale } from "@home-service/i18n";
import { redirect } from "next/navigation";

import { failedPayState, IDLE_PAY_FORM, payInputs, readPayForm, reloadNoticeOf, safeCheckoutUrl, startInput, type PayFormState } from "@/features/payments/model";
import { apiBaseUrl } from "@/lib/api/config";
import { startPaymentLinkAttempt } from "@/lib/api/payment-links";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { isMarketCode, toE164 } from "@/lib/market/market";
import { sameOriginAction } from "@/lib/security/server-action";

import { linkAttemptPath, linkCheckoutPath } from "./paths";
import { paymentLinkToken } from "./token";

/*
 * Paying through a payment link (billing.yaml startPaymentLinkAttempt). The token comes from the
 * link's cookie, never from the form, and goes to the API in the body only. The phone number and
 * the gateway's checkout URL are never logged or put in a URL of this website. Same Idempotency-Key
 * policy as the signed-in checkout (features/payments/model.ts).
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

export const startLinkPayment = sameOriginAction(async function startLinkPayment(previous: PayFormState, formData: FormData): Promise<PayFormState> {
  const locale = localeOf(formData);
  const checkout = linkCheckoutPath(locale);
  const token = await paymentLinkToken();
  // No link in this browser (the cookie ended): the checkout page says to open the link again.
  if (token === null) redirect(checkout);
  const newKey = () => crypto.randomUUID();
  const values = readPayForm(formData);
  const baseUrl = apiBaseUrl();
  if (values === null || values.idempotencyKey === null || baseUrl === null) {
    return { ...IDLE_PAY_FORM, error: "generic", inputs: values === null ? IDLE_PAY_FORM.inputs : payInputs(values), idempotencyKey: newKey(), attempt: previous.attempt + 1 };
  }
  const key = values.idempotencyKey;
  // The market only chooses the numbering plan for a national number; the API checks it again.
  const market = formData.get("market");
  const parsed = startInput(values, (input) => (isMarketCode(market) ? toE164(input, market) : null));
  if (!parsed.ok) return { ...IDLE_PAY_FORM, error: "invalid", fieldErrors: parsed.fieldErrors, inputs: payInputs(values), idempotencyKey: key, attempt: previous.attempt + 1 };
  const result = await startPaymentLinkAttempt({ baseUrl }, { token, ...parsed.input }, key);
  if (!result.ok) {
    const state = failedPayState(previous, result.problem, values, key, newKey, "link");
    // The link ended or is not valid: the checkout page shows which.
    if (state.error === "linkExpired" || state.error === "linkInvalid") redirect(checkout);
    const notice = reloadNoticeOf(state.error);
    if (notice !== null) redirect(linkCheckoutPath(locale, { notice }));
    return state;
  }
  const { attempt } = result.data;
  const gateway = attempt.customerAction === "REDIRECT" && attempt.status === "AWAITING_CUSTOMER_ACTION" ? safeCheckoutUrl(attempt.checkoutUrl) : null;
  redirect(gateway ?? linkAttemptPath(locale, attempt.id));
});
