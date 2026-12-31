import { isLocale } from "@home-service/i18n/website";

import { callerOf } from "@/features/account/access";
import { attemptPath } from "@/features/payments/paths";
import { recordMyPaymentAttemptReturn } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { getSession, signInPath } from "@/lib/session/server";

/*
 * The gateway's return page for an attempt started from the account (billing.yaml
 * recordMyPaymentAttemptReturn): the customer comes back from the gateway's hosted page. It asks
 * the API for a verify call (which changes no status and is idempotent) and sends the customer to
 * the attempt's waiting screen with 303, dropping whatever the gateway added to the address: a
 * gateway's query values are never read, shown or kept. The answer is never cached.
 * The gateway's return URL is set with the real adapters (P1.D2): `<website>/<locale>/account/
 * invoices/<invoiceId>/payments/<attemptId>/return` (Follow-ups).
 */

function seeOther(location: string): Response {
  return new Response(null, { status: 303, headers: { Location: location, "Cache-Control": "private, no-store", "Referrer-Policy": "no-referrer" } });
}

export async function GET(_request: Request, { params }: RouteContext<"/[locale]/account/invoices/[invoiceId]/payments/[attemptId]/return">): Promise<Response> {
  const { locale, invoiceId, attemptId } = await params;
  if (!isLocale(locale) || !isUuid(invoiceId) || !isUuid(attemptId)) return new Response(null, { status: 404, headers: { "Cache-Control": "private, no-store" } });
  const target = attemptPath(locale, invoiceId, attemptId);
  const session = await getSession();
  if (session === null) return seeOther(signInPath(locale, target));
  const caller = callerOf(session);
  // Whatever the answer, the waiting screen reads the attempt as it is now.
  if (caller !== null) await recordMyPaymentAttemptReturn(caller, attemptId);
  return seeOther(target);
}
