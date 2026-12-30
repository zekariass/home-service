// One visit, from booking to rating (Figma "14 Visit day": "Provider assigned" 29:2402, "Arrived
// / Check-in code" 29:2614, "Completed" 29:2863; fulfilment.yaml getMyVisit). While the visit can
// still change (scheduled to in progress) the screen reads it again every 30 seconds while it is
// in view and when the app comes back to the foreground, and announces a new status to screen
// readers. Nothing of it is kept on the phone.
//
// Not built from the frames (no operation in the contracts yet, Follow-ups): the masked call and
// message buttons, the provider's verification badges, "Report a problem", tips and "ask for the
// same provider again".
import { color, space } from '@home-service/design-tokens';
import { useFocusEffect, useIsFocused, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, View } from 'react-native';

import { ApiError } from '@/api/client';
import { useLocale, useT } from '@/i18n/locale';
import { serviceName, useServicesCatalogue } from '@/markets/reference-data';
import { CheckInCaptureProtection, ProviderRow, Status } from '@/orders/components';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import { hasCheckInCode, isLive, OCCURRENCE_CHIP } from '@/orders/model';
import { getMyAgreement, getMyVisit, idParam, type CustomerAgreement, type CustomerVisit } from '@/orders/orders-api';
import { visitDateText, visitTimeText, visitTitle } from '@/orders/texts';
import { announce, CheckInSection, CompletionSection, VisitSteps } from '@/orders/visit-sections';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Button, Card, EmptyState, Skeleton } from '@/ui/components';
import { Screen } from '@/ui/screen';

/** How often a visit that can still change is read again while the screen is in view. */
const REFRESH_EVERY_MS = 30_000;

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.kind === 'http' && error.status === 404;
}

/**
 * True while the app is in the foreground ('active'; 'inactive' and 'background' are not). The
 * check-in code is not shown, nor kept, and the visit is not polled, when it is not.
 */
function useAppActive(): boolean {
  const [active, setActive] = useState(AppState.currentState === 'active');
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => setActive(state === 'active'));
    return () => subscription.remove();
  }, []);
  return active;
}

export default function VisitScreen() {
  const t = useT('mobileOrders');
  const shell = useT('mobileShell');
  const { locale } = useLocale();
  const router = useRouter();
  const params = useLocalSearchParams<{ occurrenceId?: string }>();
  const occurrenceId = idParam(params.occurrenceId);
  const load = useCallback<Loader<CustomerVisit>>((api, signal) => getMyVisit(api, occurrenceId!, signal), [occurrenceId]);
  const { state, reload, replace } = useLiveResource(occurrenceId === undefined ? null : load);
  const services = useServicesCatalogue().state;
  const active = useAppActive();
  const focused = useIsFocused();

  const visit = state.status === 'ready' ? state.data : null;
  const status = visit?.occurrenceStatus;
  // The visit names its order, not its service: the order gives the service and its reference.
  const agreementId = visit?.agreementId;
  const loadAgreement = useCallback<Loader<CustomerAgreement>>((api, signal) => getMyAgreement(api, agreementId!, signal), [agreementId]);
  const agreementState = useLiveResource(agreementId === undefined ? null : loadAgreement).state;
  const agreement = agreementState.status === 'ready' ? agreementState.data : undefined;
  const live = status !== undefined && isLive(status);

  // A new status, after the first answer, is announced.
  const announced = useRef<string | undefined>(undefined);
  useEffect(() => {
    if (status === undefined) {
      return;
    }
    if (announced.current !== undefined && announced.current !== status) {
      announce(t('visit.statusChanged', { status: t(`occurrence.${status}`) }));
    }
    announced.current = status;
  }, [status, t]);

  // Read again when the screen comes back into view (after rating), not when it first opens.
  const appeared = useRef(false);
  useFocusEffect(
    useCallback(() => {
      if (appeared.current) {
        reload();
      }
      appeared.current = true;
    }, [reload]),
  );
  // Every 30 s while the visit can still change, the screen is in view and the app in the
  // foreground: going to the background does not blur the screen, so `active` stops it.
  useFocusEffect(
    useCallback(() => {
      if (!live || !active) {
        return;
      }
      const timer = setInterval(reload, REFRESH_EVERY_MS);
      return () => clearInterval(timer);
    }, [live, active, reload]),
  );
  // Back in the foreground: read the live visit again at once, if the screen is in view (a
  // screen under another reads again when it comes back into view).
  const wasActive = useRef(active);
  useEffect(() => {
    if (active && !wasActive.current && live && focused) {
      reload();
    }
    wasActive.current = active;
  }, [active, live, focused, reload]);

  const appBar = <BackAppBar title={t('visit.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />;
  if (occurrenceId === undefined || (state.status === 'error' && isNotFound(state.error))) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="calendarLarge" title={t('errors.notFound')} body={t('visit.notFoundBody')} />
      </Screen>
    );
  }

  return (
    <Screen appBar={appBar}>
      <OfflineNotice />
      {state.status === 'loading' && (
        <View style={{ gap: space[12] }} testID="visit-loading">
          <Skeleton height={96} />
          <Skeleton height={160} />
        </View>
      )}
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {visit !== null && state.status === 'ready' && (
        <>
          <VisitHeader
            visit={visit}
            service={serviceName(services.status === 'ready' ? services.data.items : [], agreement?.serviceCode, locale)}
            reference={agreement?.reference}
          />
          {state.refreshError !== undefined && (
            <AppText variant="bodyS" color={color.text.secondary} accessibilityLiveRegion="polite" testID="visit-stale">
              {t('visit.stale')}
            </AppText>
          )}
          {visitSteps(visit) ?? <EndedNotice visit={visit} />}
          {status === 'SCHEDULED' && (
            <AppText variant="bodyM" color={color.text.secondary}>
              {t('checkIn.later')}
            </AppText>
          )}
          {/* Capture stays blocked in the background, for the switcher's snapshot; the code itself is held only in the foreground, on the screen in view. */}
          {hasCheckInCode(visit.occurrenceStatus) && focused && <CheckInCaptureProtection />}
          {hasCheckInCode(visit.occurrenceStatus) && active && focused && (
            <CheckInSection key={visit.occurrenceId} visit={visit} refreshing={state.refreshing} onVisitChanged={reload} />
          )}
          <Providers visit={visit} />
          <CompletionSection visit={visit} onUpdated={replace} onReload={reload} />
          {live && (
            <Button
              kind="tertiary"
              icon="refresh"
              label={state.refreshing ? t('visit.refreshing') : t('visit.refresh')}
              onPress={reload}
              disabled={state.refreshing}
              fullWidth
              testID="visit-refresh"
            />
          )}
        </>
      )}
    </Screen>
  );
}

function visitSteps(visit: CustomerVisit) {
  return visit.occurrenceStatus === 'MISSED' ||
    visit.occurrenceStatus === 'NO_ACCESS' ||
    visit.occurrenceStatus === 'SKIPPED' ||
    visit.occurrenceStatus === 'RESCHEDULED' ||
    visit.occurrenceStatus === 'CANCELLED' ? null : (
    <VisitSteps visit={visit} />
  );
}

function VisitHeader({ visit, service, reference }: { readonly visit: CustomerVisit; readonly service: string | undefined; readonly reference: string | undefined }) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const date = visitDateText(locale, visit.startsAt, visit.timeZone);
  const time = visitTimeText(t, locale, visit.startsAt, visit.endsAt, visit.timeZone);
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
        <AppText variant="titleM" accessibilityRole="header" style={{ flex: 1 }}>
          {visitTitle(t, service, visit.startsAt, visit.endsAt)}
        </AppText>
        <Status style={OCCURRENCE_CHIP[visit.occurrenceStatus]} label={t(`occurrence.${visit.occurrenceStatus}`)} testID="visit-status" />
      </View>
      {date !== null && <AppText variant="bodyM">{date}</AppText>}
      <AppText variant="bodyM" color={color.text.secondary}>
        {time ?? t('time.unavailable')}
      </AppText>
      {visit.agreementId !== undefined && (
        <Button
          kind="tertiary"
          size="small"
          label={reference === undefined ? t('visit.openOrder') : t('visit.order', { reference })}
          onPress={() => router.push({ pathname: '/orders/[agreementId]', params: { agreementId: visit.agreementId! } })}
          testID="visit-open-order"
        />
      )}
    </Card>
  );
}

function EndedNotice({ visit }: { readonly visit: CustomerVisit }) {
  const t = useT('mobileOrders');
  const status = visit.occurrenceStatus;
  if (status !== 'MISSED' && status !== 'NO_ACCESS' && status !== 'SKIPPED' && status !== 'RESCHEDULED' && status !== 'CANCELLED') {
    return null;
  }
  return (
    <Card>
      <AppText variant="bodyM" testID="visit-ended">
        {t(`visit.ended.${status}`)}
      </AppText>
    </Card>
  );
}

function Providers({ visit }: { readonly visit: CustomerVisit }) {
  const t = useT('mobileOrders');
  if (visit.occurrenceStatus === 'CANCELLED' || visit.occurrenceStatus === 'SKIPPED' || visit.occurrenceStatus === 'RESCHEDULED') {
    return null;
  }
  return (
    <Card>
      <AppText variant="titleS" accessibilityRole="header">
        {t('visit.providers')}
      </AppText>
      {visit.providers.length === 0 ? (
        <AppText variant="bodyM" color={color.text.secondary}>
          {t('visit.providersNone')}
        </AppText>
      ) : (
        visit.providers.map((provider, index) => (
          <ProviderRow key={`${provider.role}-${index}`} firstName={provider.firstName} photoUrl={provider.photoUrl} role={t(`visit.role.${provider.role}`)} />
        ))
      )}
    </Card>
  );
}
