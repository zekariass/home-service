import "server-only";

import { getMyCustomerProfile, type CustomerCaller } from "@/lib/api/customer";
import { DEFAULT_DISPLAY } from "@/lib/format/when";
import { formatPhoneNumber } from "@/lib/market/market";
import { activeMarkets } from "@/lib/market/server";

import type { DateDisplay } from "./InvoicesView";

/**
 * The customer's date display and their own phone number, read once for the checkout: the number
 * prefills the mobile-money field (billing.yaml "PHONE NUMBER FOR A PROMPT": clients may prefill
 * it, and always send it explicitly). Personal data: shown in the form, never logged. Either falls
 * back quietly: the checkout never fails because the profile could not be read.
 */
export async function checkoutContext(caller: CustomerCaller): Promise<{ readonly dates: DateDisplay; readonly phone: string }> {
  const [profile, markets] = await Promise.all([getMyCustomerProfile(caller), activeMarkets()]);
  const timeZone = markets?.find((market) => market.code === caller.market)?.timeZone ?? "UTC";
  return {
    dates: { display: profile.ok ? { calendar: profile.data.calendarDisplay, showLocalTime: profile.data.showLocalTime } : DEFAULT_DISPLAY, timeZone },
    phone: profile.ok ? formatPhoneNumber(profile.data.phoneNumber, caller.market) : "",
  };
}
