// The Jobs tab (Figma "Provider / Jobs / New offer" 45:936, "Provider / Jobs / Offline"
// 49:2230): the open job offers, then the upcoming jobs.
// - Offers: listMyJobOffers, online only (offers are never kept on the phone). Each card opens
//   the offer screen, where it is accepted or declined. (The frame draws Accept and Decline on
//   the card itself; they sit on the offer screen so that the countdown, the result and a retry
//   after a lost answer have one place.)
// - Upcoming jobs: the saved copy at once, then listMyJobs when online, which replaces it
//   (saved-jobs.ts). Offline, the saved jobs stay readable, marked "Saved", with when they were
//   saved.
// Not in this task: the availability switch (P1.B1b's schedule) and the notifications bell.
import { color, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useEffect } from 'react';
import { ActivityIndicator, View } from 'react-native';

import { ApiError } from '@/api/client';
import { useT } from '@/i18n/locale';
import { OfferCard, JobCard } from '@/jobs/job-cards';
import { useNow } from '@/jobs/job-format';
import { useJobs, useOffers, useUpcomingJobs } from '@/jobs/jobs-context';
import { useServiceList } from '@/jobs/reference-data';
import { currentJobs } from '@/jobs/saved-jobs';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { EMPTY_ICON_SCALE, OfflineBanner } from '@/shell/tab-placeholder';
import { AppText } from '@/ui/app-text';
import { Banner, Button, EmptyState, RootAppBar, SectionHeader } from '@/ui/components';
import { Centered, Screen } from '@/ui/screen';

export default function JobsTab() {
  const shell = useT('providerShell');
  const t = useT('providerJobs');
  const common = useT('common');
  const router = useRouter();
  const { now: clock } = useServices();
  const now = useNow(clock, 1000);
  const offline = useNetworkStatus() === 'offline';
  const services = useServiceList();
  const offers = useOffers();
  const upcoming = useUpcomingJobs();

  const openOffers = offers.state.status === 'ready' ? offers.state.offers : [];
  const saved = upcoming.state.status === 'ready' ? upcoming.state.saved : null;
  const jobs = saved === null ? [] : currentJobs(saved.jobs, now);
  const fromCache = upcoming.state.status === 'ready' && upcoming.state.fromCache;
  // A job whose retention ended while the tab is open is deleted from the phone, not only hidden.
  const { saved: store } = useJobs();
  const hasExpired = saved !== null && jobs.length < saved.jobs.length;
  useEffect(() => {
    if (hasExpired) {
      void store.read(); // deletes every expired job from storage
    }
  }, [hasExpired, store]);
  const loading = offers.state.status === 'loading' && upcoming.state.status === 'loading';
  const nothing =
    offers.state.status === 'ready' && openOffers.length === 0 && upcoming.state.status === 'ready' && !fromCache && jobs.length === 0;

  let content;
  if (loading) {
    content = (
      <Centered>
        <View style={{ alignItems: 'center', gap: space[12] }}>
          <ActivityIndicator color={color.icon.brand} />
          <AppText variant="bodyM" color={color.text.secondary}>
            {common('status.loading')}
          </AppText>
        </View>
      </Centered>
    );
  } else if (nothing) {
    content = (
      <Centered>
        <EmptyState icon="briefcase" iconScale={EMPTY_ICON_SCALE} title={shell('jobs.empty.title')} body={shell('jobs.empty.body')} />
      </Centered>
    );
  } else {
    content = (
      <>
        {offers.state.status === 'offline' && (
          <AppText variant="bodyS" color={color.text.secondary} testID="offers-offline">
            {t('offers.offline')}
          </AppText>
        )}
        {offers.state.status === 'error' && (
          <View style={{ gap: space[8] }}>
            <Banner
              tone="danger"
              icon="alertCircle"
              title={t('offers.error')}
              body={reference(offers.state.error, t)}
              testID="offers-error"
            />
            <Button kind="tertiary" label={common('actions.retry')} onPress={offers.reload} />
          </View>
        )}
        {openOffers.length > 0 && (
          <View style={{ gap: space[12] }}>
            <SectionHeader title={t('offers.title')} />
            {openOffers.map((offer) => (
              <OfferCard
                key={offer.assignmentId}
                offer={offer}
                now={now}
                services={services}
                onPress={() => router.push({ pathname: '/offers/[assignmentId]', params: { assignmentId: offer.assignmentId } })}
              />
            ))}
          </View>
        )}
        <View style={{ gap: space[12] }}>
          <SectionHeader title={t('upcoming.title')} />
          {saved !== null && fromCache && (
            <AppText variant="caption" color={color.text.secondary} testID="jobs-saved-at">
              {t('savedAgo', { minutes: Math.max(0, Math.floor((now.getTime() - Date.parse(saved.fetchedAt)) / 60_000)) })}
            </AppText>
          )}
          {upcoming.state.status === 'ready' && upcoming.state.refreshError !== undefined && (
            <Banner tone="info" icon="info" title={t('upcoming.refreshFailed')} testID="jobs-refresh-failed" />
          )}
          {upcoming.state.status === 'error' && (
            <View style={{ gap: space[8] }}>
              <Banner tone="danger" icon="alertCircle" title={t('upcoming.error')} body={reference(upcoming.state.error, t)} testID="jobs-error" />
              <Button kind="tertiary" label={common('actions.retry')} onPress={upcoming.reload} />
            </View>
          )}
          {upcoming.state.status === 'ready' && jobs.length === 0 && (
            <AppText variant="bodyM" color={color.text.secondary} testID="jobs-empty">
              {saved === null && fromCache ? t('upcoming.offlineEmpty') : t('upcoming.empty')}
            </AppText>
          )}
          {jobs.map((job) => (
            <JobCard
              key={job.assignmentId}
              job={job}
              saved={fromCache}
              services={services}
              onPress={() => router.push({ pathname: '/jobs/[assignmentId]', params: { assignmentId: job.assignmentId } })}
            />
          ))}
        </View>
      </>
    );
  }

  return (
    <Screen appBar={<RootAppBar title={shell('tabs.jobs')} />}>
      {offline && <OfflineBanner />}
      {content}
    </Screen>
  );
}

function reference(error: unknown, t: ReturnType<typeof useT<'providerJobs'>>): string | undefined {
  return error instanceof ApiError && error.correlationId !== undefined ? t('errorReference', { reference: error.correlationId }) : undefined;
}
