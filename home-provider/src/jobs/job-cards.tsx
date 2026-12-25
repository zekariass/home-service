// The job offer card and the job card (Figma "Job offer card" 16:943, "Provider / Job offer"
// 45:1093, "Provider / Jobs" 45:936 and 49:2230), shared by the Jobs tab and the offer and job
// screens. Display only: the pay is the API's MoneyAmount, formatted, never computed.
import { color, radius, space } from '@home-service/design-tokens';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';

import { formatMoney } from '@/format/money';
import { useLocale, useT } from '@/i18n/locale';
import { AppText } from '@/ui/app-text';
import { DetailRow, EarningsBox, OfferFrame, StatusChip } from '@/ui/components';

import { areaName, jobTime, scheduledMinutes, timeLeftMs } from './job-format';
import type { JobPay, MyJobOffer } from './jobs-api';
import { serviceName, type ServiceSummaryList } from './reference-data';
import type { SavedJob } from './saved-jobs';

/** The texts every job card needs, in the UI language. */
export function useJobText(services: ServiceSummaryList | undefined) {
  const t = useT('providerJobs');
  const { locale } = useLocale();
  const duration = (minutes: number) => {
    const hours = Math.floor(minutes / 60);
    const rest = minutes % 60;
    if (hours === 0) return t('duration.minutes', { minutes: rest });
    return rest === 0 ? t('duration.hours', { hours }) : t('duration.hoursMinutes', { hours, minutes: rest });
  };
  return {
    title: (job: Pick<SavedJob, 'serviceCode' | 'startsAt' | 'endsAt'>) =>
      t('job.title', {
        service: serviceName(services, job.serviceCode, locale) ?? job.serviceCode,
        duration: duration(scheduledMinutes(job.startsAt, job.endsAt)),
      }),
    time: (job: Pick<SavedJob, 'startsAt' | 'endsAt' | 'timeZone'>) =>
      jobTime(locale, job.startsAt, job.endsAt, job.timeZone) ?? t('time.unavailable'),
    area: (job: { readonly area: SavedJob['area']; readonly approximateDistanceKm?: number }) => {
      const area = areaName(job.area, locale);
      return job.approximateDistanceKm === undefined ? area : t('area.distance', { area, km: job.approximateDistanceKm });
    },
    duration,
  };
}

/** The response countdown chip: "Reply in 24 min", from `respondBy` (see `timeLeftMs`). */
export function CountdownChip({ offer, now }: { readonly offer: MyJobOffer; readonly now: Date }) {
  const t = useT('providerJobs');
  const left = timeLeftMs(offer, now);
  if (left === undefined) {
    return null;
  }
  if (left === 0) {
    return <StatusChip tone="danger" icon="clockSmall" label={t('offer.timeUp')} testID="offer-countdown" />;
  }
  if (left < 60_000) {
    return (
      <StatusChip
        tone="warning"
        icon="clockSmall"
        label={t('offer.replyInSeconds', { seconds: Math.ceil(left / 1000) })}
        accessibilityLabel={t('offer.replyInSecondsLabel')}
        testID="offer-countdown"
      />
    );
  }
  const minutes = Math.ceil(left / 60_000);
  return (
    <StatusChip
      tone="warning"
      icon="clockSmall"
      label={t('offer.replyIn', { minutes })}
      accessibilityLabel={t('offer.replyInLabel', { minutes })}
      testID="offer-countdown"
    />
  );
}

/** The pay lines under the total, as the API sent them. */
export function PayLines({ pay, duration }: { readonly pay: JobPay; readonly duration: (minutes: number) => string }) {
  const t = useT('providerJobs');
  return (
    <View style={{ gap: space[4] }}>
      {pay.lines.map((line, index) => (
        <View key={`${line.type}-${index}`} style={{ flexDirection: 'row', justifyContent: 'space-between', gap: space[8] }}>
          <AppText variant="bodyS" color={color.text.secondary} style={{ flexShrink: 1 }}>
            {line.type === 'HOURLY_RATE' && line.paidMinutes !== undefined
              ? t('pay.line.HOURLY_RATE.paid', { duration: duration(line.paidMinutes) })
              : t(`pay.line.${line.type}`)}
          </AppText>
          <AppText variant="bodyS" color={color.text.secondary}>
            {formatMoney(line.amount)}
          </AppText>
        </View>
      ))}
    </View>
  );
}

const OFFER_STATUS_TONE = { ACCEPTED: 'success', DECLINED: 'neutral', EXPIRED: 'danger', NO_LONGER_AVAILABLE: 'neutral' } as const;

/**
 * The job offer card: what, when, roughly where, the role and the pay; never the address (the
 * contract sends none before acceptance). On the Jobs tab it opens the offer screen.
 */
export function OfferCard({
  offer,
  now,
  services,
  showPayLines = false,
  onPress,
  children,
}: {
  readonly offer: MyJobOffer;
  readonly now: Date;
  readonly services: ServiceSummaryList | undefined;
  readonly showPayLines?: boolean;
  readonly onPress?: () => void;
  readonly children?: ReactNode;
}) {
  const t = useT('providerJobs');
  const text = useJobText(services);
  const title = text.title(offer);
  const time = text.time(offer);
  return (
    <OfferFrame
      onPress={onPress}
      accessibilityLabel={onPress === undefined ? undefined : t('offer.open', { title, time })}
      testID={`offer-${offer.assignmentId}`}>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[8] }}>
        <AppText variant="labelM" color={color.text.brand}>
          {t('offer.new')}
        </AppText>
        {offer.status === 'OPEN' ? (
          <CountdownChip offer={offer} now={now} />
        ) : (
          <StatusChip tone={OFFER_STATUS_TONE[offer.status]} label={t(`status.${offer.status}`)} testID="offer-status" />
        )}
      </View>
      <AppText variant="titleM">{title}</AppText>
      <DetailRow icon="clock" text={time} />
      <DetailRow icon="pin" text={text.area(offer)} />
      <DetailRow icon="sparkles" text={t('team', { teamSize: offer.teamSize, role: t(`role.${offer.role}`) })} />
      <EarningsBox
        label={t('pay.youEarn')}
        amount={formatMoney(offer.pay.total)}
        note={offer.pay.publicHoliday ? t('pay.publicHoliday') : undefined}
        testID="offer-pay">
        {showPayLines && <PayLines pay={offer.pay} duration={text.duration} />}
      </EarningsBox>
      {children}
      <AppText variant="caption" color={color.text.tertiary}>
        {t('offer.addressAfterAccept')}
      </AppText>
    </OfferFrame>
  );
}

/** A job in the upcoming list: its time, its status (Saved while offline), the title and the area. */
export function JobCard({
  job,
  saved,
  services,
  onPress,
}: {
  readonly job: SavedJob;
  /** True while the list shown is the copy on the phone, not a fresh answer. */
  readonly saved: boolean;
  readonly services: ServiceSummaryList | undefined;
  readonly onPress: () => void;
}) {
  const t = useT('providerJobs');
  const { locale } = useLocale();
  const text = useJobText(services);
  const title = text.title(job);
  const time = text.time(job);
  const status = saved ? t('status.saved') : t('status.ACCEPTED');
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${time}. ${areaName(job.area, locale)}. ${status}`}
      testID={`job-${job.assignmentId}`}
      style={({ pressed }) => ({
        backgroundColor: pressed ? color.bg.brandSubtle : color.bg.surface,
        borderWidth: 1,
        borderColor: color.border.default,
        borderRadius: radius.lg,
        padding: space[16],
        gap: space[8],
        alignSelf: 'stretch',
      })}>
      <View style={{ flexDirection: 'row', alignItems: 'flex-start', justifyContent: 'space-between', gap: space[8] }}>
        <AppText variant="labelL" color={color.text.brand} style={{ flex: 1 }}>
          {time}
        </AppText>
        <StatusChip tone={saved ? 'neutral' : 'success'} label={status} />
      </View>
      <AppText variant="titleS">{title}</AppText>
      <AppText variant="bodyS" color={color.text.secondary}>
        {areaName(job.area, locale)}
      </AppText>
    </Pressable>
  );
}
