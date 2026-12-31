// How a visit, a schedule or an amount reads on screen, in the customer's language. Display only:
// amounts are shown as the API sent them (src/format/money.ts), never computed.
import type { DayOfWeek, Locale, Translator } from '@home-service/i18n/mobile';

import { useProfile } from '@/account/customer-account';
import { durationParts, formatInstant, formatLocalDate, formatWallTime, minutesBetween, type CalendarDisplay } from '@/format/when';

import type { Schedule } from './orders-api';

type T = Translator<'mobileOrders'>;

const WEEK: readonly DayOfWeek[] = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];

/** The days in week order (weeks start on Monday, booking.yaml WeeklySchedule), each once. */
function inWeekOrder(days: readonly string[]): readonly DayOfWeek[] {
  return WEEK.filter((day) => days.includes(day));
}

/** "4 hours", "30 minutes", "2 hours 30 minutes". */
export function durationText(t: T, minutes: number): string {
  const { hours, minutes: rest } = durationParts(minutes);
  if (hours === 0) {
    return t('duration.minutes', { minutes: rest });
  }
  return rest === 0 ? t('duration.hours', { hours }) : t('duration.hoursMinutes', { hours, minutes: rest });
}

/** "8:00 AM (2:00 local time) – 12:00 PM (6:00 local time)" at the service location, or null. */
export function visitTimeText(t: T, locale: Locale, startsAt: string, endsAt: string, timeZone: string): string | null {
  const start = formatInstant(locale, startsAt, timeZone);
  const end = formatInstant(locale, endsAt, timeZone);
  return start === null || end === null ? null : t('time.range', { start: start.time, end: end.time });
}

/** The visit's date at the service location, in both calendars, or null. */
export function visitDateText(locale: Locale, startsAt: string, timeZone: string): string | null {
  return formatInstant(locale, startsAt, timeZone)?.date ?? null;
}

/** An instant's date and time at a place ("{date} · {time}"), or null. */
export function instantText(t: T, locale: Locale, instant: string | undefined, timeZone: string | undefined): string | null {
  if (instant === undefined || timeZone === undefined) {
    return null;
  }
  const parts = formatInstant(locale, instant, timeZone);
  return parts === null ? null : t('time.dateAndTime', parts);
}

/** "Title · 4 hours" for a visit, from its service's name and its scheduled length. */
export function visitTitle(t: T, service: string | undefined, startsAt: string, endsAt: string): string {
  const name = service ?? t('service.unknown');
  const minutes = minutesBetween(startsAt, endsAt);
  return minutes === 0 ? name : t('service.withDuration', { service: name, duration: durationText(t, minutes) });
}

/** An agreement's schedule: "Mon, Wed, Fri · 8:00 AM (2:00 local time) · 4 hours", or the one date. */
export function scheduleText(t: T, locale: Locale, schedule: Schedule): string | null {
  const time = formatWallTime(locale, schedule.startTime);
  if (time === null) {
    return null;
  }
  const duration = durationText(t, schedule.durationMinutes);
  if (schedule.type === 'ONE_TIME') {
    const date = formatLocalDate(locale, schedule.date);
    return date === null ? null : t('order.schedule.oneTime', { date, time, duration });
  }
  const days = inWeekOrder(schedule.days)
    .map((day) => t(`weekday.${day}`))
    .join(t('weekday.separator'));
  return schedule.intervalWeeks > 1
    ? t('order.schedule.everyWeeks', { days, weeks: schedule.intervalWeeks, time, duration })
    : t('order.schedule.weekly', { days, time, duration });
}

/**
 * A rating aspect's name.
 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/76 ("Rating aspect names";
 * fulfilment.yaml RatingAspectCode, Q11): clients are to show the aspect's name in the customer's
 * language, but no operation gives the names. Placeholder: the contract's illustrative codes
 * (punctuality, quality, conduct) are named in the messages; any other code is shown as it is.
 */
export function aspectName(t: T, code: string): string {
  switch (code) {
    case 'punctuality':
      return t('rate.aspect.punctuality');
    case 'quality':
      return t('rate.aspect.quality');
    case 'conduct':
      return t('rate.aspect.conduct');
    default:
      return code;
  }
}

/** The calendar the customer sees first, from their profile; Gregorian until it is known. */
export function useCalendarDisplay(): CalendarDisplay {
  const { state } = useProfile();
  return state.status === 'ready' && state.data.calendarDisplay === 'ETHIOPIAN' ? 'ETHIOPIAN' : 'GREGORIAN';
}
