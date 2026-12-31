import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { SlaKind } from "./api";

/*
 * The SLA timer chip (Components, "SLA timer chip", node 12:208): a display of the deadline the
 * API gives (`slaDueAt` with `slaKind`, or an offer version's `expiresAt`). The backend works the
 * deadline out from the market's configured targets and business calendar (booking.yaml
 * OfferExpectedBy, Q7); the console only counts down to that instant. It never adds a target to a
 * submission time, and it has no business-hours logic of its own.
 *
 * OPEN-QUESTION (P1.A2, https://github.com/zekariass/home-service/pull/77; Design §8.3, the
 * component's note "Thresholds are configuration"): when a
 * deadline counts as "due soon" (the warning tone of the frames) is configuration that does not
 * exist yet, and the contract exposes none. Placeholder: no "due soon" state; a deadline is either
 * still ahead (on track) or passed (breached, which the chip says in words, not only in red).
 */

export type SlaState =
  | { readonly state: "none" }
  | { readonly state: "onTrack" | "breached"; readonly minutes: number };

const MINUTE = 60 * 1000;

/** How far the deadline is from now, in whole minutes (rounded down), and on which side. */
export function slaState(dueAt: string | undefined, now: number): SlaState {
  if (dueAt === undefined) return { state: "none" };
  const due = Date.parse(dueAt);
  if (Number.isNaN(due)) return { state: "none" };
  const difference = due - now;
  if (difference > 0) return { state: "onTrack", minutes: Math.floor(difference / MINUTE) };
  return { state: "breached", minutes: Math.floor((now - due) / MINUTE) };
}

/** "28 min", "2 h 5 min", "3 d 4 h": a duration in the staff member's language. */
export function durationText(locale: Locale, minutes: number): string {
  const t = createTranslator(locale, "adminRequests");
  const days = Math.floor(minutes / (24 * 60));
  const hours = Math.floor((minutes % (24 * 60)) / 60);
  const rest = minutes % 60;
  if (days > 0) return t("duration.daysHours", { days, hours });
  if (hours > 0) return t("duration.hoursMinutes", { hours, minutes: rest });
  return t("duration.minutes", { minutes: rest });
}

/** What a deadline is for: the first response, the offer (quote) or the customer's acceptance. */
export type DeadlineKind = SlaKind | "OFFER_EXPIRY";

/** The chip's text: "Offer due: 28 min left", "First response: breached 12 min". */
export function slaLabel(locale: Locale, kind: DeadlineKind, state: SlaState): string {
  const t = createTranslator(locale, "adminRequests");
  if (state.state === "none") return t("sla.none");
  return t("sla.chip", { kind, state: state.state, duration: durationText(locale, state.minutes) });
}
