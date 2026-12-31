"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { actionAccess } from "@/features/account/access";
import { startMyPaymentAttempt } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { toE164 } from "@/lib/market/market";
import { sameOriginAction } from "@/lib/security/server-action";

import { attemptPath, checkoutPath } from "./paths";
import { failedPayState, IDLE_PAY_FORM, payInputs, readPayForm, reloadNoticeOf, startInput, type PayFormState } from "./model";

/*
 * Paying an invoice from the account (billing.yaml startMyPaymentAttempt, P1.D1). The phone number
 * is personal data and the gateway's checkout URL a credential for one payment: neither is ever
 * logged (lib/api/http.ts logs the operation, status and correlation ID only) or put in a URL of
 * this website. The amount is the `amountToPay` the page showed, sent back as `expectedAmount`; the
 * API refuses the start when what is owed changed since.
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

/**
 * Starts a payment of the invoice with the chosen method. On success: to the attempt's waiting
 * screen, which for a REDIRECT method links to the gateway's hosted page. A refusal that changes what the checkout
 * shows (the amount changed, a payment in progress, nothing to pay, no attempts left) reads the
 * checkout again with a notice; every other answer stays on the form (PayFormState), keeping the
 * Idempotency-Key only while the attempt may exist (model.ts keepsKey).
 */
export const startInvoicePayment = sameOriginAction(async function startInvoicePayment(previous: PayFormState, formData: FormData): Promise<PayFormState> {
  const locale = localeOf(formData);
  const invoiceId = formData.get("invoiceId");
  const newKey = () => crypto.randomUUID();
  const values = readPayForm(formData);
  const failed = (inputs = IDLE_PAY_FORM.inputs): PayFormState => ({ ...IDLE_PAY_FORM, error: "generic", inputs, idempotencyKey: newKey(), attempt: previous.attempt + 1 });
  if (!isUuid(invoiceId) || values === null) return failed();
  const path = checkoutPath(locale, invoiceId);
  const access = await actionAccess(locale, path);
  if (access.kind === "not-configured" || values.idempotencyKey === null) return failed(payInputs(values));
  const key = values.idempotencyKey;
  const market = access.session.market;
  const parsed = startInput(values, (input) => toE164(input, market));
  if (!parsed.ok) {
    // Nothing was sent: the same key stays for the corrected request.
    return { ...IDLE_PAY_FORM, error: "invalid", fieldErrors: parsed.fieldErrors, inputs: payInputs(values), idempotencyKey: key, attempt: previous.attempt + 1 };
  }
  const result = await startMyPaymentAttempt(access.caller, invoiceId, parsed.input, key);
  if (!result.ok) {
    const state = failedPayState(previous, result.problem, values, key, newKey);
    const notice = reloadNoticeOf(state.error);
    if (notice !== null) redirect(`${path}?notice=${notice}`);
    return state;
  }
  // Always this website's waiting screen, never the gateway directly: the CSP's `form-action
  // 'self'` also applies to the redirects that follow a form post, so a 303 to the gateway after a
  // post without JavaScript would be blocked. For a REDIRECT method that screen links to the
  // gateway's page ("Continue to the payment page", a plain link, which form-action does not cover).
  redirect(attemptPath(locale, invoiceId, result.data.attempt.id));
});
