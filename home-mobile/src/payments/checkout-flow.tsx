// The checkout of one invoice (Design §10.1, §10.5; billing.yaml CHECKOUT STATE and RETRY): what
// can be paid now, the methods, the request and its Idempotency-Key, and the attempt that follows.
//
// The rules that keep a retry from charging twice (model.ts failedPayState, as the website's):
// - a request whose outcome is unknown (no answer, a timeout, a 5xx, 503 gateway unavailable, 409
//   request in progress) is shown again, read-only, and sent again only with the SAME key and
//   body, so the server answers with the attempt it may have created, never a second one;
// - while that key is uncertain, no answer that leaves it unsettled (429, 403, 409 concurrent
//   change, another lost answer) gives it up, and the screen never says that nothing happened;
// - a 409 earlier-payment-awaiting shows the warning ("if you approve both, you pay twice"); the
//   same request with `acknowledgeEarlierAttemptAwaiting: true` and the same key is sent only when
//   the customer presses "Send a new request anyway";
// - a 409 payment-amount-changed (or in progress, nothing to pay, attempts exhausted) reads the
//   checkout again and says why.
// One request at a time. Nothing of it outlives the screen or the session (lifecycle.ts).
import { space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AccessibilityInfo, View } from 'react-native';

import { useProfile } from '@/account/customer-account';
import { ApiError } from '@/api/client';
import { formatInstant } from '@/format/when';
import { useLocale, useT } from '@/i18n/locale';
import { useMarket } from '@/markets/reference-data';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import { useServices } from '@/services/app-services';
import { LoadError } from '@/shell/states';
import { callingCodeOf, toE164 } from '@/sign-in/phone';
import { AppText } from '@/ui/app-text';
import { Banner, Button, EmptyState, Skeleton } from '@/ui/components';

import { AttemptPanel, type AttemptActions } from './attempt-view';
import { invoiceHref } from './links';
import {
  failedPayState,
  idlePayState,
  lastUnsuccessfulAttempt,
  methodNameOf,
  pendingAttempt,
  reloadNoticeOf,
  startInput,
  type PayRequest,
  type PayState,
  type ReloadNotice,
} from './model';
import { AmountCard, LockedRequest, PayForm } from './pay-form';
import { getMyInvoiceCheckout, startMyPaymentAttempt, type Checkout, type PaymentAttemptProgress } from './payments-api';

/** What the flow shows besides what the checkout's state says. */
type Phase =
  /** Follow the checkout: the form when PAYABLE, the pending attempt when IN_PROGRESS. */
  | { readonly kind: 'checkout' }
  /** The form, also while an attempt is pending (change of method, "Send the prompt again"). */
  | { readonly kind: 'form' }
  /** The attempt a start answered with. */
  | { readonly kind: 'attempt'; readonly progress: PaymentAttemptProgress };

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.kind === 'http' && error.status === 404;
}

/** The national number of the customer's own phone, to suggest for a mobile-money prompt. */
function nationalNumber(e164: string | undefined, callingCode: string | undefined): string {
  return e164 === undefined || callingCode === undefined || !e164.startsWith(`+${callingCode}`) ? '' : e164.slice(callingCode.length + 1);
}

export function CheckoutFlow({ invoiceId }: { readonly invoiceId: string }) {
  const t = useT('mobilePayments');
  const { locale } = useLocale();
  const router = useRouter();
  const { authorizedApi, newId } = useServices();
  const market = useMarket().state;
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  const load = useCallback<Loader<Checkout>>((api, signal) => getMyInvoiceCheckout(api, invoiceId, signal), [invoiceId]);
  const { state: loaded, reload } = useLiveResource(load);
  // The customer's own number is suggested for a mobile-money prompt; it stays in memory only.
  const profile = useProfile().state;
  const ownPhone = profile.status === 'ready' ? profile.data.phoneNumber : undefined;

  const [phase, setPhase] = useState<Phase>({ kind: 'checkout' });
  const [pay, setPay] = useState<PayState>(() => idlePayState(newId()));
  const [selected, setSelected] = useState<string | undefined>(undefined);
  const [phone, setPhone] = useState<string | null>(null);
  const [notice, setNotice] = useState<ReloadNotice | null>(null);
  const [sending, setSending] = useState(false);
  const inFlight = useRef(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  /** Sends one request. Single-flight: a second press while it runs does nothing. */
  const send = useCallback(
    async (request: PayRequest, previous: PayState) => {
      if (authorizedApi === null || inFlight.current) {
        return;
      }
      inFlight.current = true;
      setSending(true);
      setNotice(null);
      try {
        const progress = await startMyPaymentAttempt(authorizedApi, invoiceId, request.input, request.key);
        if (!mounted.current) {
          return;
        }
        setPay(idlePayState(newId()));
        setPhase({ kind: 'attempt', progress });
      } catch (error) {
        if (!mounted.current) {
          return;
        }
        const next = failedPayState(previous, error, request, newId);
        const reloadNotice = reloadNoticeOf(next.error);
        if (reloadNotice !== null) {
          // What is owed or under way changed: show the checkout as it is now, with the reason.
          setPay(idlePayState(next.key));
          setNotice(reloadNotice);
          setPhase({ kind: 'checkout' });
          reload();
          AccessibilityInfo.announceForAccessibility(t(`reload.${reloadNotice}`));
        } else {
          setPay(next);
        }
      } finally {
        inFlight.current = false;
        if (mounted.current) {
          setSending(false);
        }
      }
    },
    [authorizedApi, invoiceId, newId, reload, t],
  );

  const actions: AttemptActions = {
    changeMethod: () => {
      setSelected(undefined);
      setPhase({ kind: 'form' });
      reload();
    },
    payAgain: (method) => {
      setSelected(method);
      setPhase({ kind: 'form' });
      reload();
    },
    seeInvoice: () => router.replace(invoiceHref(invoiceId)),
  };

  if (loaded.status === 'loading') {
    return (
      <View style={{ gap: space[12] }} testID="checkout-loading">
        <Skeleton height={112} />
        <Skeleton height={200} />
      </View>
    );
  }
  if (loaded.status === 'error') {
    return isNotFound(loaded.error) ? (
      <EmptyState icon="card" title={t('errors.notFound')} body={t('notFoundBody')} />
    ) : (
      <LoadError error={loaded.error} onRetry={reload} />
    );
  }
  const checkout = loaded.data;
  const seeInvoice = <Button kind="secondary" label={t('attempt.seeInvoice')} onPress={actions.seeInvoice} fullWidth testID="checkout-see-invoice" />;
  const noticeBanner = notice === null ? null : <Banner tone="info" icon="info" title={t('reload.title')} body={t(`reload.${notice}`)} testID="checkout-notice" />;

  if (phase.kind === 'attempt') {
    return <AttemptPanel key={phase.progress.attempt.id} initial={phase.progress} methods={checkout.methods} openPage actions={actions} />;
  }
  if (checkout.state === 'PAID' || checkout.state === 'NOT_PAYABLE') {
    const paid = checkout.state === 'PAID';
    return (
      <View style={{ gap: space[16] }} testID={paid ? 'checkout-paid' : 'checkout-not-payable'}>
        {noticeBanner}
        <View accessibilityLiveRegion="polite" style={{ gap: space[8] }}>
          <AppText variant="titleL" accessibilityRole="header">
            {paid ? t('checkout.paidTitle') : t('checkout.notPayableTitle')}
          </AppText>
          <AppText variant="bodyM">{paid ? t('checkout.paidBody') : t(`notPayable.${checkout.notPayableReason ?? 'NOTHING_OWED'}`)}</AppText>
          {paid && pendingAttempt(checkout) !== null && <AppText variant="bodyM">{t('checkout.paidOpenRequests')}</AppText>}
        </View>
        {seeInvoice}
      </View>
    );
  }
  const pending = pendingAttempt(checkout);
  if (checkout.state === 'IN_PROGRESS' && phase.kind === 'checkout') {
    if (pending === null) {
      return (
        <View style={{ gap: space[16] }} testID="checkout-in-progress">
          {noticeBanner}
          <AppText variant="titleL" accessibilityRole="header">
            {t('checkout.inProgressTitle')}
          </AppText>
          <AppText variant="bodyM">{t('checkout.inProgressBody')}</AppText>
          <Button kind="tertiary" label={t('attempt.checkAgain')} onPress={reload} fullWidth testID="checkout-check-again" />
          {seeInvoice}
        </View>
      );
    }
    return (
      <View style={{ gap: space[16] }}>
        {noticeBanner}
        <AttemptPanel
          key={pending.id}
          initial={{ attempt: pending, checkoutState: checkout.state, pollAfterSeconds: checkout.pollAfterSeconds }}
          methods={checkout.methods}
          openPage={false}
          actions={actions}
        />
      </View>
    );
  }

  // PAYABLE, or a change of method while an attempt is pending: the form.
  const amount = checkout.amountToPay;
  if (amount === undefined || checkout.methods.length === 0) {
    return (
      <View style={{ gap: space[16] }} testID="checkout-not-payable">
        <AppText variant="titleL" accessibilityRole="header">
          {t('checkout.notPayableTitle')}
        </AppText>
        <AppText variant="bodyM">{t('notPayable.NO_METHOD_AVAILABLE')}</AppText>
        {seeInvoice}
      </View>
    );
  }
  const callingCode = callingCodeOf(checkout.marketCode);
  const due = checkout.invoice.dueAt === undefined || timeZone === undefined ? null : (formatInstant(locale, checkout.invoice.dueAt, timeZone)?.date ?? null);
  const last = lastUnsuccessfulAttempt(checkout);
  const shownPhone = phone ?? nationalNumber(ownPhone, callingCode);

  const submit = () => {
    const method = checkout.methods.find((candidate) => candidate.code === selected);
    const parsed = startInput({ method, phoneInput: shownPhone }, amount, (input) => (callingCode === undefined ? undefined : toE164(input, callingCode)));
    if (!parsed.ok) {
      // Nothing was sent: the same key stays for the corrected request.
      setPay((previous) => ({ ...previous, error: 'invalid', fieldErrors: parsed.fieldErrors, reference: null, attempt: previous.attempt + 1 }));
      return;
    }
    void send({ key: pay.key, input: parsed.input }, pay);
  };

  const locked = pay.locked;
  return (
    <View style={{ gap: space[16] }} testID="checkout-form">
      {noticeBanner}
      <AmountCard checkout={checkout} amount={amount} dueText={due} />
      {checkout.earlierPaymentUnderReview === true && <Banner tone="info" icon="info" title={t('checkout.earlierUnderReview')} />}
      {checkout.earlierPaymentReversed === true && <Banner tone="info" icon="info" title={t('checkout.earlierReversed')} />}
      {pending !== null && <Banner tone="info" icon="info" title={t('checkout.inProgressTitle')} body={t('checkout.inProgressBody')} testID="checkout-pending-notice" />}
      {pending === null && last !== null && locked === null && (
        <Banner
          tone="info"
          icon="info"
          title={
            last.status === 'FAILED'
              ? t('checkout.lastFailed', { method: methodNameOf(locale, last.method, checkout.methods), reason: t(`attempt.failed.${last.failureReason ?? 'OTHER'}`) })
              : last.status === 'EXPIRED'
                ? t('checkout.lastExpired', { method: methodNameOf(locale, last.method, checkout.methods) })
                : t('checkout.lastCancelled', { method: methodNameOf(locale, last.method, checkout.methods) })
          }
          testID="checkout-last-attempt"
        />
      )}
      {locked !== null ? (
        <LockedRequest
          state={{ ...pay, locked }}
          methods={checkout.methods}
          sending={sending}
          onResend={() => void send(locked, pay)}
          onRestart={
            pay.error === 'earlierAwaiting'
              ? () => {
                  // Not sending a second request. If an earlier request of this screen may have
                  // started a payment, the checkout read again shows it.
                  setPay(idlePayState(newId()));
                  setPhase({ kind: 'checkout' });
                  reload();
                }
              : pay.uncertain
                ? null
                : () => setPay(idlePayState(newId()))
          }
        />
      ) : (
        <PayForm
          checkout={checkout}
          amount={amount}
          state={pay}
          selected={selected}
          onSelect={(code) => {
            setSelected(code);
            setPay((previous) => ({ ...previous, fieldErrors: {} }));
          }}
          phone={shownPhone}
          onPhoneChange={(value) => {
            setPhone(value);
            setPay((previous) => ({ ...previous, fieldErrors: { ...previous.fieldErrors, phone: undefined } }));
          }}
          callingCode={callingCode}
          sending={sending}
          onSubmit={submit}
        />
      )}
    </View>
  );
}
