import "server-only";

import type { Locale } from "@home-service/i18n/admin";

import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { requireNavigationAccess, requireStaffSession } from "@/lib/session/session";

import { contactsContext, type ContactsContext } from "@/features/contacts/context";

/**
 * The start of the task page: a signed-in staff member who may open the "follow-up-tasks" entry
 * in the selected market (else the home page), the locale and the screens' context.
 */
export async function tasksRequest(): Promise<{ locale: Locale; context: ContactsContext }> {
  const session = await requireStaffSession();
  const markets = await getMarketContext();
  requireNavigationAccess(session, markets.kind === "loaded" ? markets.selected : null, "follow-up-tasks");
  const [locale, context] = await Promise.all([getLocale(), contactsContext(session)]);
  return { locale, context };
}
