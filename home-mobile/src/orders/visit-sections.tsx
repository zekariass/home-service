// The sections of the visit screen (Figma "14 Visit day": "Provider assigned" 29:2402, "Arrived /
// Check-in code" 29:2614, "Completed" 29:2863): the visit-day steps, the provider, the check-in
// code while the provider is confirmed or on the way, and after the visit its report, the
// customer's confirmation and the rating.
import { color, radius, size, space } from '@home-service/design-tokens';
import { Image } from 'expo-image';
import { useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AccessibilityInfo, View } from 'react-native';

import { ApiError } from '@/api/client';
import { formatInstant } from '@/format/when';
import { useLocale, useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { AppText } from '@/ui/app-text';
import { Banner, Button, Card } from '@/ui/components';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';

import { CheckInCodeCard } from './components';
import { useLiveResource, type Loader } from './live-resource';
import { actionProblemOf, canConfirmCompletion, visitSteps, type ActionProblem, type StepState } from './model';
import {
  confirmMyVisitCompletion,
  getMyCheckInCode,
  getMyVisitCompletion,
  type CustomerCheckInCode,
  type CustomerVisit,
  type CustomerVisitCompletion,
} from './orders-api';

export function announce(message: string): void {
  AccessibilityInfo.announceForAccessibility(message);
}

/** The visit's lead provider, or its first. */
export function leadOf(visit: Pick<CustomerVisit, 'providers'>): CustomerVisit['providers'][number] | undefined {
  return visit.providers.find((provider) => provider.role === 'LEAD') ?? visit.providers[0];
}

/** What went wrong with an action, with the request's reference for support. */
export function ActionProblemBanner({ problem, reference }: { readonly problem: ActionProblem; readonly reference?: string }) {
  const t = useT('mobileOrders');
  return (
    <Banner
      tone="danger"
      icon="alertCircleSmall"
      title={t(`errors.${problem}`)}
      body={reference === undefined ? undefined : t('errors.reference', { reference })}
      testID="action-problem"
    />
  );
}

/** The visit-day steps, each saying whether it is done, next or to come. */
export function VisitSteps({ visit }: { readonly visit: CustomerVisit }) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const steps = visitSteps(visit.occurrenceStatus);
  if (steps === null) {
    return null;
  }
  const timeOf = (instant: string | undefined) => (instant === undefined ? null : (formatInstant(locale, instant, visit.timeZone)?.time ?? null));
  const detail: Partial<Record<(typeof steps)[number]['key'], string | null>> = {
    arrived: visit.checkIn === undefined ? null : (() => {
      const time = timeOf(visit.checkIn.checkedInAt);
      return time === null ? null : t('visit.checkedInAt', { time });
    })(),
    started: (() => {
      const time = timeOf(visit.startedAt);
      return time === null ? null : t('visit.startedAt', { time });
    })(),
    completed: (() => {
      const time = timeOf(visit.completedAt);
      return time === null ? null : t('visit.completedAt', { time });
    })(),
  };
  const dotColor = (state: StepState) => (state === 'done' ? color.bg.brand : state === 'current' ? color.bg.surface : color.bg.subtle);
  return (
    <Card>
      <AppText variant="titleS" accessibilityRole="header">
        {t('visit.steps')}
      </AppText>
      <View style={{ gap: space[12] }} testID="visit-steps">
        {steps.map((step) => {
          const name = t(`visit.step.${step.key}`);
          const extra = step.state === 'done' ? detail[step.key] : null;
          return (
            <View
              key={step.key}
              accessible
              accessibilityLabel={t(`visit.stepLabel.${step.state}`, { step: name })}
              testID={`step-${step.key}-${step.state}`}
              style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
              <View
                style={{
                  width: componentSize.stepDot,
                  height: componentSize.stepDot,
                  borderRadius: radius.full,
                  backgroundColor: dotColor(step.state),
                  borderWidth: step.state === 'done' ? 0 : componentSize.emphasisBorder,
                  borderColor: step.state === 'current' ? color.border.focus : color.border.default,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}>
                {step.state === 'done' && <Icon name="check" tint={color.icon.onBrand} scale={0.6} />}
              </View>
              <View style={{ flex: 1, gap: space[2] }}>
                <AppText variant="labelL" color={step.state === 'upcoming' ? color.text.secondary : color.text.primary}>
                  {name}
                </AppText>
                {extra !== null && extra !== undefined && (
                  <AppText variant="bodyS" color={color.text.secondary}>
                    {extra}
                  </AppText>
                )}
              </View>
            </View>
          );
        })}
      </View>
    </Card>
  );
}

/**
 * The check-in code (fulfilment.yaml getMyCheckInCode), only while the provider is confirmed or
 * on the way; the screen mounts this section only then, and only while the app is in the
 * foreground and the screen is in view. The code is a secret: it is held in the inner component's state only, never
 * logged, cached or put in a URL, and dropped when the section closes or the code's window ends
 * (the inner component unmounts). A 403 means only the person receiving the service gets it (a
 * gift's payer, Design §6.9); a 409 that the visit moved on (the screen reloads).
 */
export function CheckInSection({
  visit,
  refreshing,
  onVisitChanged,
}: {
  readonly visit: CustomerVisit;
  /** True while the screen reads the visit again. */
  readonly refreshing: boolean;
  readonly onVisitChanged: () => void;
}) {
  const t = useT('mobileOrders');
  // The visit answer at which the code's window was found closed: the next answer (a poll, the
  // return to the foreground) asks for the code again.
  const [closedAt, setClosedAt] = useState<CustomerVisit | null>(null);
  const close = useCallback(() => setClosedAt(visit), [visit]);
  if (closedAt === visit) {
    return <Banner tone="info" icon="info" title={t('checkIn.expired')} testID="check-in-expired" />;
  }
  return <CheckInCode visit={visit} refreshing={refreshing} onVisitChanged={onVisitChanged} onClosed={close} />;
}

function CheckInCode({
  visit,
  refreshing,
  onVisitChanged,
  onClosed,
}: {
  readonly visit: CustomerVisit;
  readonly refreshing: boolean;
  readonly onVisitChanged: () => void;
  readonly onClosed: () => void;
}) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const { now } = useServices();
  const occurrenceId = visit.occurrenceId;
  const load = useCallback<Loader<CustomerCheckInCode>>((api, signal) => getMyCheckInCode(api, occurrenceId, signal), [occurrenceId]);
  const { state, reload } = useLiveResource(load);

  // Each new answer for the visit (the 30 s poll, the return to the foreground) reads the code
  // again, so a lock that started or ended, or code check-in turned off, shows. Not an answer
  // whose read started while the code was being read (the return to the foreground mounts this
  // and reads the visit at once): the code being read is as new as that answer.
  const codeLoading = state.status === 'loading' || (state.status === 'ready' && state.refreshing);
  const readTogether = useRef(false);
  const seen = useRef(visit);
  useEffect(() => {
    if (seen.current !== visit) {
      seen.current = visit;
      if (!readTogether.current) {
        reload();
      }
      readTogether.current = false;
    }
  }, [visit, reload]);
  useEffect(() => {
    if (refreshing && codeLoading) {
      readTogether.current = true;
    } else if (!refreshing) {
      readTogether.current = false;
    }
  }, [refreshing, codeLoading]);

  const validUntil = state.status === 'ready' ? state.data.validUntil : undefined;
  useEffect(() => {
    if (validUntil === undefined) {
      return;
    }
    const left = Date.parse(validUntil) - now().getTime();
    if (!Number.isFinite(left)) {
      return;
    }
    // When the window ends the code is dropped at once; the visit is read again if it ended while
    // shown (not for a code that came already closed, which would ask again and again).
    const timer = setTimeout(() => {
      onClosed();
      if (left > 0) {
        onVisitChanged();
      }
    }, Math.max(left, 0));
    return () => clearTimeout(timer);
  }, [validUntil, now, onClosed, onVisitChanged]);

  const conflict = state.status === 'error' && state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 409;
  useEffect(() => {
    if (conflict) {
      onVisitChanged();
    }
  }, [conflict, onVisitChanged]);

  if (state.status === 'loading') {
    return null;
  }
  if (state.status === 'error') {
    const forbidden = state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 403;
    if (forbidden) {
      return <Banner tone="info" icon="info" title={t('checkIn.recipientOnly')} testID="check-in-recipient-only" />;
    }
    if (conflict) {
      return null;
    }
    return (
      <Card>
        <AppText variant="bodyM" color={color.text.danger} testID="check-in-unavailable">
          {t('checkIn.unavailable')}
        </AppText>
        <Button kind="secondary" icon="refresh" label={t('checkIn.retry')} onPress={reload} fullWidth testID="check-in-retry" />
      </Card>
    );
  }
  const code = state.data;
  if (code.disabled === true) {
    return <Banner tone="info" icon="info" title={t('checkIn.disabled')} testID="check-in-disabled" />;
  }
  // A code whose window has already ended is never shown, not even until the timer above runs.
  const endsAt = Date.parse(code.validUntil);
  if (Number.isFinite(endsAt) && endsAt <= now().getTime()) {
    return <Banner tone="info" icon="info" title={t('checkIn.expired')} testID="check-in-expired" />;
  }
  const lockedUntil = code.lockedUntil === undefined ? null : (formatInstant(locale, code.lockedUntil, visit.timeZone)?.time ?? null);
  const until = formatInstant(locale, code.validUntil, visit.timeZone)?.time ?? null;
  return (
    <View style={{ gap: space[12], alignSelf: 'stretch' }}>
      {code.lockedUntil !== undefined && (
        <Banner tone="info" icon="info" title={lockedUntil === null ? t('checkIn.lockedNoTime') : t('checkIn.locked', { time: lockedUntil })} testID="check-in-locked" />
      )}
      <CheckInCodeCard code={code.code} qrValue={code.qrValue} providerName={leadOf(visit)?.firstName} validUntil={until} />
      <AppText variant="bodyS" color={color.text.secondary}>
        {t('checkIn.warning')}
      </AppText>
    </View>
  );
}

/** The provider's completion report: their note and photos. Signed photo URLs are never cached or logged. */
function CompletionReport({ occurrenceId }: { readonly occurrenceId: string }) {
  const t = useT('mobileOrders');
  const load = useCallback<Loader<CustomerVisitCompletion>>((api, signal) => getMyVisitCompletion(api, occurrenceId, signal), [occurrenceId]);
  const { state } = useLiveResource(load);
  if (state.status === 'loading') {
    return null;
  }
  if (state.status === 'error') {
    return (
      <AppText variant="bodyS" color={color.text.secondary}>
        {t('completion.noteUnavailable')}
      </AppText>
    );
  }
  const report = state.data;
  return (
    <View style={{ gap: space[8] }}>
      {report.noteForCustomer !== undefined && report.noteForCustomer.trim().length > 0 && (
        <View style={{ gap: space[4] }}>
          <AppText variant="labelM">{t('completion.note')}</AppText>
          <AppText variant="bodyM" testID="completion-note">
            {report.noteForCustomer}
          </AppText>
        </View>
      )}
      {report.photos.length > 0 && (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: space[8] }}>
          {report.photos.map((photo, index) => (
            <Image
              key={photo.id}
              source={{ uri: photo.url }}
              cachePolicy="none"
              accessibilityLabel={t('completion.photoLabel', { number: index + 1, count: report.photos.length })}
              contentFit="cover"
              style={{ width: componentSize.completionPhoto, height: componentSize.completionPhoto, borderRadius: radius.md, backgroundColor: color.bg.subtle }}
            />
          ))}
        </View>
      )}
    </View>
  );
}

/**
 * After the visit: the report, "Confirm the visit is done" (fulfilment.yaml
 * confirmMyVisitCompletion, idempotent: no key, confirming again changes nothing), and the rating.
 * One confirmation runs at a time: a second tap while one runs sends nothing.
 *
 * OPEN-QUESTION (fulfilment.yaml P1.E0-C Q10, Design §6.1 step 15): what the customer's
 * confirmation means for the provider's earning and disputes is not decided (P1.F1). Placeholder: the screen
 * only says the customer confirmed the visit, and promises nothing about money.
 */
export function CompletionSection({ visit, onUpdated, onReload }: { readonly visit: CustomerVisit; readonly onUpdated: (visit: CustomerVisit) => void; readonly onReload: () => void }) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const { authorizedApi } = useServices();
  const confirming = useRef(false);
  // False once the screen has gone: a late answer is then neither shown nor announced.
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<{ readonly problem: ActionProblem; readonly reference?: string } | null>(null);

  if (visit.occurrenceStatus !== 'COMPLETED') {
    return null;
  }
  const lead = leadOf(visit);
  const rateBy = visit.rating.rateBy === undefined ? null : (formatInstant(locale, visit.rating.rateBy, visit.timeZone)?.date ?? null);

  const confirm = async () => {
    if (confirming.current || authorizedApi === null) {
      return;
    }
    confirming.current = true;
    setBusy(true);
    setProblem(null);
    try {
      // The screen closes with the session; an answer for an earlier session is not shown
      // (useLiveResource ignores a replace from another scope).
      const updated = await confirmMyVisitCompletion(authorizedApi, visit.occurrenceId);
      if (!mounted.current) {
        return;
      }
      onUpdated(updated);
      announce(t('completion.confirmed'));
    } catch (error) {
      if (!mounted.current) {
        return;
      }
      const found = actionProblemOf(error);
      setProblem({ problem: found, reference: error instanceof ApiError ? error.correlationId : undefined });
      announce(t(`errors.${found}`));
      if (found === 'stateChanged' || found === 'concurrentChange' || found === 'unknownOutcome') {
        onReload();
      }
    } finally {
      confirming.current = false;
      if (mounted.current) {
        setBusy(false);
      }
    }
  };

  return (
    <Card>
      <View style={{ flexDirection: 'row', gap: space[12], alignItems: 'center' }}>
        <View
          style={{
            width: size.touchMin,
            height: size.touchMin,
            borderRadius: radius.full,
            backgroundColor: color.bg.successSubtle,
            alignItems: 'center',
            justifyContent: 'center',
          }}>
          <Icon name="check" tint={color.icon.success} />
        </View>
        <AppText variant="titleS" accessibilityRole="header" style={{ flex: 1 }}>
          {lead === undefined ? t('completion.titleNoName') : t('completion.title', { name: lead.firstName })}
        </AppText>
      </View>
      <CompletionReport occurrenceId={visit.occurrenceId} />
      {problem !== null && <ActionProblemBanner problem={problem.problem} reference={problem.reference} />}
      {canConfirmCompletion(visit) ? (
        <>
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('completion.body')}
          </AppText>
          <Button label={t('completion.confirm')} onPress={() => void confirm()} disabled={busy} fullWidth testID="confirm-completion" />
        </>
      ) : (
        visit.completionConfirmedAt !== undefined && (
          <AppText variant="bodyM" color={color.text.success} testID="completion-confirmed">
            {t('completion.confirmed')}
          </AppText>
        )
      )}
      {visit.rating.rated ? (
        <AppText variant="bodyM" color={color.text.success} testID="visit-rated">
          {t('completion.rated')}
        </AppText>
      ) : (
        visit.rating.canRate && (
          <>
            <Button
              kind={canConfirmCompletion(visit) ? 'secondary' : 'primary'}
              icon="star"
              label={t('completion.rate')}
              onPress={() => router.push({ pathname: '/visits/[occurrenceId]/rate', params: { occurrenceId: visit.occurrenceId } })}
              fullWidth
              testID="rate-visit"
            />
            {rateBy !== null && (
              <AppText variant="bodyS" color={color.text.secondary}>
                {t('completion.rateBy', { date: rateBy })}
              </AppText>
            )}
          </>
        )
      )}
    </Card>
  );
}
