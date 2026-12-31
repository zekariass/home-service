// How an offer or a job reads on screen: its time in the service location's time zone, its
// length, its area and the time left to answer. Display only: pay is shown as the API sent it
// (src/format/money.ts), never computed.
import type { Locale } from '@home-service/i18n/provider';
import { useEffect, useState } from 'react';

import { formatInstant } from '@/markets/markets';

import type { MyJobOffer } from './jobs-api';
import { inLocale } from './reference-data';

/**
 * "Tahsas 17, 2019 (December 26, 2026) · 8:00 AM (2:00 local time) – 12:00 PM (6:00 local
 * time)", or null when this phone cannot convert time zones reliably (formatInstant; issue #45).
 */
export function jobTime(locale: Locale, startsAt: string, endsAt: string, timeZone: string): string | null {
  const start = formatInstant(locale, new Date(startsAt), timeZone);
  const end = formatInstant(locale, new Date(endsAt), timeZone);
  if (start === null || end === null) {
    return null;
  }
  return start.date === end.date ? `${start.date} · ${start.time} – ${end.time}` : `${start.date} · ${start.time} – ${end.date} · ${end.time}`;
}

/** The scheduled length in whole minutes (what the pay basis SCHEDULED_TIME is for). */
export function scheduledMinutes(startsAt: string, endsAt: string): number {
  const minutes = Math.round((Date.parse(endsAt) - Date.parse(startsAt)) / 60_000);
  return Number.isFinite(minutes) && minutes > 0 ? minutes : 0;
}

export function areaName(area: { readonly name: string; readonly names: readonly { readonly language: string; readonly text: string }[] }, locale: Locale): string {
  return inLocale(area.names, locale)?.text ?? area.name;
}

/**
 * Milliseconds left to answer, by this phone's clock.
 *
 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/80 ("Server time for the countdown"; assignment.yaml
 * has no server time, Q6). A phone whose clock is wrong counts down wrongly. The server decides
 * (`respondBy`, its own clock) and the app only follows its answer: when the count reaches zero
 * the offer is read again, and Accept stays available while the server still says ACCEPT.
 */
export function timeLeftMs(offer: Pick<MyJobOffer, 'respondBy'>, now: Date): number | undefined {
  if (offer.respondBy === undefined) {
    return undefined;
  }
  const deadline = Date.parse(offer.respondBy);
  return Number.isNaN(deadline) ? undefined : Math.max(0, deadline - now.getTime());
}

/** The current time from the injected clock, again every `intervalMs` while mounted. */
export function useNow(now: () => Date, intervalMs: number): Date {
  const [current, setCurrent] = useState(now);
  useEffect(() => {
    const timer = setInterval(() => setCurrent(now()), intervalMs);
    return () => clearInterval(timer);
  }, [now, intervalMs]);
  return current;
}
