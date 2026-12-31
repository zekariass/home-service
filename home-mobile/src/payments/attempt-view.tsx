// One payment attempt, from the prompt or the gateway's page to its outcome (Design §10.5;
// Figma "11 Checkout": "Mobile-money prompt / Waiting" 27:1917, "Taking longer" 27:1965,
// "Prompt not received / Sheet" 27:2013, "Payment / Pending" 27:2051, "Success" 27:2104, "Failed"
// 27:2160, "Expired" 27:2219).
//
// While the attempt is not final it is read again (billing.yaml STATUS POLLING): every
// `pollAfterSeconds` (5 to 60 s, 10 without one), only while this screen is in view AND the app
// is in the foreground, one read at a time, and exactly one read when the app comes back to the
// foreground or the screen back into view. Back from the gateway's page, that one read is
// recordMyPaymentAttemptReturn, which also asks the server to verify. A read that fails does not
// change the payment: the last answer stays on screen with a calm notice, and reading continues.
//
// A countdown that runs out shows "This is taking longer than usual", never "failed": only the
// gateway's answer fails a payment (§10.5). The new state is announced to screen readers.
import { color, radius, space } from '@home-service/design-tokens';
import { useFocusEffect, useIsFocused } from 'expo-router';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { AccessibilityInfo, AppState, Modal, Pressable, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ApiError } from '@/api/client';
import { formatMoney } from '@/format/money';
import { useLocale, useT } from '@/i18n/locale';
import { useMarket } from '@/markets/reference-data';
import { LabelValue, Status } from '@/orders/components';
import { instantText } from '@/orders/texts';
import { useServices } from '@/services/app-services';
import { AppText } from '@/ui/app-text';
import { Banner, Button, Card } from '@/ui/components';
import { Icon, type IconName } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';

import { useAppActive } from './lifecycle';
import {
  attemptScreen,
  countdown,
  isFinal,
  isWaiting,
  maskedPhoneEnding,
  methodNameOf,
  pollSeconds,
  retryReadSeconds,
  safeCheckoutUrl,
  SCREEN_CHIP,
  type AttemptScreen,
} from './model';
import { SecureNote } from './pay-form';
import { getMyPaymentAttempt, recordMyPaymentAttemptReturn, type PaymentAttemptProgress, type PaymentMethod } from './payments-api';

type T = ReturnType<typeof useT<'mobilePayments'>>;

/** What the customer can do next; the flow decides where each one goes. */
export interface AttemptActions {
  /** "Change payment method", "Use another method": the form, nothing chosen. */
  readonly changeMethod: () => void;
  /** "Send the prompt again", "Try again": the form, the same method chosen. */
  readonly payAgain: (method: string) => void;
  /** "See the invoice". */
  readonly seeInvoice: () => void;
}

const ILLUSTRATION: Readonly<Record<AttemptScreen, { readonly background: string; readonly icon: IconName; readonly tint: string }>> = {
  approve: { background: color.bg.brandSubtle, icon: 'phoneLarge', tint: color.icon.brand },
  takingLonger: { background: color.bg.warningSubtle, icon: 'phoneLarge', tint: color.icon.warning },
  redirect: { background: color.bg.brandSubtle, icon: 'lock', tint: color.icon.brand },
  starting: { background: color.bg.infoSubtle, icon: 'clockLarge', tint: color.text.info },
  confirming: { background: color.bg.infoSubtle, icon: 'clockLarge', tint: color.text.info },
  paid: { background: color.bg.successSubtle, icon: 'checkLarge', tint: color.icon.success },
  failed: { background: color.bg.dangerSubtle, icon: 'alertCircleLarge', tint: color.icon.danger },
  expired: { background: color.bg.warningSubtle, icon: 'clockLarge', tint: color.icon.warning },
  cancelled: { background: color.bg.subtle, icon: 'clockLarge', tint: color.icon.secondary },
  duplicate: { background: color.bg.warningSubtle, icon: 'alertCircleLarge', tint: color.icon.warning },
  refunded: { background: color.bg.subtle, icon: 'checkLarge', tint: color.icon.secondary },
  disputed: { background: color.bg.warningSubtle, icon: 'alertCircleLarge', tint: color.icon.warning },
  reversed: { background: color.bg.dangerSubtle, icon: 'alertCircleLarge', tint: color.icon.danger },
};

function texts(t: T, screen: AttemptScreen, progress: PaymentAttemptProgress, method: string, when: string | null): { readonly title: string; readonly body: string } {
  const { attempt } = progress;
  const amount = formatMoney(attempt.amount);
  switch (screen) {
    case 'approve': {
      const digits = maskedPhoneEnding(attempt.phoneNumberMasked);
      return { title: t('attempt.approve.title'), body: digits === null ? t('attempt.approve.body', { method }) : t('attempt.approve.bodyPhone', { method, digits }) };
    }
    case 'takingLonger':
      // OPEN-QUESTION (refund timing; P1.M3 pull request, as the website's P1.W1c): Figma says when
      // money that left the account comes back if the payment fails. Neither the design nor the
      // contract sets that time, so the screen does not say it.
      return { title: t('attempt.takingLonger.title'), body: t('attempt.takingLonger.body', { method }) };
    case 'redirect':
      return { title: t('attempt.redirect.title'), body: t('attempt.redirect.body', { method }) };
    case 'starting':
      return { title: t('attempt.starting.title'), body: t('attempt.starting.body') };
    case 'confirming':
      return { title: t('attempt.confirming.title'), body: t('attempt.confirming.body') };
    case 'paid':
      if (attempt.status !== 'SUCCEEDED') {
        return { title: t('attempt.alreadyPaid.title'), body: t('attempt.alreadyPaid.body') };
      }
      return { title: t('attempt.paid.title'), body: when === null ? t('attempt.paid.body', { amount, method }) : t('attempt.paid.bodyWhen', { amount, method, when }) };
    case 'failed':
      return { title: t('attempt.failed.title'), body: t(`attempt.failed.${attempt.failureReason ?? 'OTHER'}`) };
    case 'expired':
      return { title: t('attempt.expired.title'), body: t('attempt.expired.body') };
    case 'cancelled':
      return { title: t('attempt.cancelled.title'), body: t('attempt.cancelled.body') };
    case 'duplicate':
      return { title: t('attempt.duplicate.title'), body: t('attempt.duplicate.body') };
    case 'refunded':
      return { title: attempt.status === 'PARTIALLY_REFUNDED' ? t('attempt.partlyRefunded.title') : t('attempt.refunded.title'), body: t('attempt.refunded.body') };
    case 'disputed':
      return { title: t('attempt.disputed.title'), body: t('attempt.disputed.body') };
    case 'reversed':
      return { title: t('attempt.reversed.title'), body: t('attempt.reversed.body') };
  }
}

/** The title and text of a state, in a polite live region (Android) and announced when it changes (both). */
function StateText({ title, body, more, center = false }: { readonly title: string; readonly body: string; readonly more?: string; readonly center?: boolean }) {
  return (
    <View accessibilityLiveRegion="polite" style={{ gap: space[8], alignSelf: 'stretch' }} testID="attempt-text">
      <AppText variant={center ? 'titleM' : 'titleL'} accessibilityRole="header" align={center ? 'center' : 'left'} testID="attempt-title">
        {title}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary} align={center ? 'center' : 'left'} testID="attempt-body">
        {body}
      </AppText>
      {more !== undefined && (
        <AppText variant="bodyM" color={color.text.secondary} align={center ? 'center' : 'left'}>
          {more}
        </AppText>
      )}
    </View>
  );
}

/** Figma "Illustration placeholder" of the checkout states: 150 high, the state's tone and icon. */
function Illustration({ screen }: { readonly screen: AttemptScreen }) {
  const { background, icon, tint } = ILLUSTRATION[screen];
  return (
    <View
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{ height: componentSize.stateIllustrationHeight, borderRadius: radius.lg, backgroundColor: background, alignItems: 'center', justifyContent: 'center', alignSelf: 'stretch' }}>
      <Icon name={icon} tint={tint} />
    </View>
  );
}

/** The 112 px ring of the prompt (Figma "Countdown" 15:631): the phone and the time left, or "…". */
function Ring({ screen, left }: { readonly screen: AttemptScreen; readonly left: { readonly minutes: number; readonly seconds: number } | null }) {
  const t = useT('mobilePayments');
  const takingLonger = screen === 'takingLonger';
  return (
    <View
      style={{
        width: componentSize.countdownRing,
        height: componentSize.countdownRing,
        borderRadius: radius.full,
        borderWidth: componentSize.countdownRingBorder,
        borderColor: takingLonger ? color.border.strong : color.border.brand,
        backgroundColor: takingLonger ? color.bg.warningSubtle : color.bg.brandSubtle,
        alignItems: 'center',
        justifyContent: 'center',
      }}>
      <Icon name={screen === 'redirect' ? 'lock' : 'phoneLarge'} tint={takingLonger ? color.icon.warning : color.icon.brand} />
      {screen === 'approve' && left !== null && (
        <AppText
          variant="titleS"
          color={color.text.brand}
          accessibilityRole="timer"
          accessibilityLabel={t('attempt.approve.timer', { minutes: left.minutes, seconds: left.seconds })}
          testID="approve-countdown">
          {t('attempt.approve.time', { minutes: left.minutes, seconds: String(left.seconds).padStart(2, '0') })}
        </AppText>
      )}
      {takingLonger && (
        <AppText variant="titleS" color={color.text.warning} accessibilityElementsHidden importantForAccessibility="no">
          …
        </AppText>
      )}
    </View>
  );
}

/** Figma "Prompt not received / Sheet" (27:2013), as a bottom sheet. */
function PromptNotReceivedSheet({ method, visible, onClose, onResend, onAnother }: { readonly method: string; readonly visible: boolean; readonly onClose: () => void; readonly onResend: () => void; readonly onAnother: () => void }) {
  const t = useT('mobilePayments');
  const insets = useSafeAreaInsets();
  // Figma's sheet says the first request is cancelled before a new one is sent. The contract has
  // no way to cancel it (billing.yaml RETRY): the new request carries the earlier-payment warning
  // instead, and the sheet says not to approve both.
  return (
    <Modal visible={visible} transparent animationType="slide" onRequestClose={onClose} statusBarTranslucent>
      <View style={{ flex: 1, justifyContent: 'flex-end' }}>
        <Pressable accessibilityRole="button" accessibilityLabel={t('sheet.close')} onPress={onClose} style={{ flex: 1, backgroundColor: color.bg.inverse, opacity: 0.4 }} testID="sheet-backdrop" />
        <View
          accessibilityViewIsModal
          testID="prompt-sheet"
          style={{
            backgroundColor: color.bg.surface,
            borderTopLeftRadius: radius['2xl'],
            borderTopRightRadius: radius['2xl'],
            padding: space[24],
            paddingBottom: space[24] + insets.bottom,
            gap: space[16],
          }}>
          <View style={{ alignSelf: 'center', width: componentSize.sheetHandleWidth, height: componentSize.sheetHandleHeight, borderRadius: radius.full, backgroundColor: color.border.strong }} />
          <AppText variant="titleM" accessibilityRole="header">
            {t('sheet.title')}
          </AppText>
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('sheet.body', { method })}
          </AppText>
          <AppText variant="labelM">{t('sheet.twice')}</AppText>
          <Button label={t('sheet.resend')} onPress={onResend} fullWidth testID="sheet-resend" />
          <Button kind="tertiary" label={t('sheet.another')} onPress={onAnother} fullWidth testID="sheet-another" />
        </View>
      </View>
    </Modal>
  );
}

function Column({ children, testID }: { readonly children: ReactNode; readonly testID?: string }) {
  return (
    <View style={{ gap: space[16], alignSelf: 'stretch' }} testID={testID}>
      {children}
    </View>
  );
}

/**
 * One attempt's screen. `initial` is the attempt as the start or the checkout answered; the panel
 * then follows it on its own. `openPage` opens the gateway's page at once (after a start).
 */
export function AttemptPanel({
  initial,
  methods,
  openPage: openAtStart,
  actions,
}: {
  readonly initial: PaymentAttemptProgress;
  readonly methods: readonly PaymentMethod[];
  readonly openPage: boolean;
  readonly actions: AttemptActions;
}) {
  const t = useT('mobilePayments');
  const orders = useT('mobileOrders');
  const { locale } = useLocale();
  const { authorizedApi, browser, now } = useServices();
  const market = useMarket().state;
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  const active = useAppActive();
  const focused = useIsFocused();
  const attemptId = initial.attempt.id;

  const [progress, setProgress] = useState(initial);
  const [readError, setReadError] = useState<unknown>(null);
  const [clock, setClock] = useState(() => now().getTime());
  const [openFailed, setOpenFailed] = useState(false);
  const [sheet, setSheet] = useState(false);

  const mounted = useRef(true);
  const reading = useRef<AbortController | null>(null);
  /**
   * Where the gateway's page is. 'opening': asked for, and on iOS open until `browser.open`
   * resolves when the customer closes it. 'opened': Android's tab is up, and the next return of
   * the app to the foreground is the customer coming back from it. Only then does AppState record
   * the return: on iOS the app also goes inactive and active again while the page is open (the
   * notification centre, the app switcher), which is not a return.
   */
  const page = useRef<'closed' | 'opening' | 'opened'>('closed');
  const opening = useRef(false);
  /** A return asked for while another read was in flight: recorded right after it, never dropped. */
  const returnPending = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      reading.current?.abort();
    };
  }, []);

  /**
   * One read at a time; an answer after the screen went away is dropped. A poll asked for while a
   * read is in flight is dropped (that read answers it), but a return is not: it is recorded once,
   * right after the read in flight.
   */
  const read = useCallback(
    async (kind: 'poll' | 'return') => {
      if (authorizedApi === null) {
        return;
      }
      if (reading.current !== null) {
        if (kind === 'return') {
          returnPending.current = true;
        }
        return;
      }
      let current: 'poll' | 'return' | null = kind;
      while (current !== null) {
        if (current === 'return') {
          returnPending.current = false;
        }
        const controller = new AbortController();
        reading.current = controller;
        try {
          const next = current === 'return' ? await recordMyPaymentAttemptReturn(authorizedApi, attemptId, controller.signal) : await getMyPaymentAttempt(authorizedApi, attemptId, controller.signal);
          if (mounted.current && !controller.signal.aborted) {
            setProgress(next);
            setReadError(null);
            setClock(now().getTime());
          }
        } catch (error) {
          if (mounted.current && !controller.signal.aborted) {
            setReadError(error);
            setClock(now().getTime());
          }
        } finally {
          if (reading.current === controller) {
            reading.current = null;
          }
        }
        if (!mounted.current || controller.signal.aborted) {
          return;
        }
        current = returnPending.current ? 'return' : null;
      }
    },
    [authorizedApi, attemptId, now],
  );

  const screen = attemptScreen(progress, clock);
  const waiting = !isFinal(progress.attempt.status);
  const method = methodNameOf(locale, progress.attempt.method, methods);
  const when = progress.attempt.confirmedAt === undefined ? null : instantText(orders, locale, progress.attempt.confirmedAt, timeZone);
  const { title, body } = texts(t, screen, progress, method, when);

  // A new state is announced (iOS has no live regions); the first one is the screen's title.
  const announced = useRef<string | null>(null);
  useEffect(() => {
    if (announced.current !== null && announced.current !== title) {
      AccessibilityInfo.announceForAccessibility(title);
    }
    announced.current = title;
  }, [title]);

  // The countdown ticks once a second while it is in view.
  useEffect(() => {
    if (screen !== 'approve' || progress.attempt.customerActionExpiresAt === undefined || !focused || !active) {
      return;
    }
    const timer = setInterval(() => setClock(now().getTime()), 1000);
    return () => clearInterval(timer);
  }, [screen, progress.attempt.customerActionExpiresAt, focused, active, now]);

  // The next read, after every answer, while the attempt is not final, in view and in the foreground.
  useEffect(() => {
    if (!waiting || !focused || !active) {
      return;
    }
    const seconds = readError === null ? pollSeconds(progress.pollAfterSeconds) : retryReadSeconds(readError instanceof ApiError ? readError.retryAfterSeconds : undefined);
    const timer = setTimeout(() => void read('poll'), seconds * 1000);
    return () => clearTimeout(timer);
  }, [waiting, focused, active, progress, readError, read]);

  // Back in the foreground, in view: one read. From Android's tab (page 'opened'), that read records the return.
  const focusedNow = useRef(focused);
  const waitingNow = useRef(waiting);
  useEffect(() => {
    focusedNow.current = focused;
    waitingNow.current = waiting;
  });
  useEffect(() => {
    let last = AppState.currentState;
    const subscription = AppState.addEventListener('change', (next) => {
      const back = next === 'active' && last !== 'active';
      last = next;
      if (!back || !focusedNow.current) {
        return;
      }
      setClock(now().getTime());
      if (page.current === 'opened') {
        page.current = 'closed';
        void read('return');
      } else if (waitingNow.current) {
        void read('poll');
      }
    });
    return () => subscription.remove();
  }, [read, now]);

  // Back into view (from another screen), not when it first opens: one read.
  const appeared = useRef(false);
  useFocusEffect(
    useCallback(() => {
      if (appeared.current && waiting) {
        void read('poll');
      }
      appeared.current = true;
    }, [waiting, read]),
  );

  const openPage = useCallback(async () => {
    const url = safeCheckoutUrl(progress.attempt.checkoutUrl);
    if (url === null) {
      setOpenFailed(true);
      return;
    }
    if (opening.current) {
      return;
    }
    opening.current = true;
    page.current = 'opening';
    setOpenFailed(false);
    try {
      const outcome = await browser.open(url);
      if (!mounted.current) {
        return;
      }
      if (outcome === 'failed') {
        page.current = 'closed';
        setOpenFailed(true);
      } else if (outcome === 'opened') {
        // Android: the tab is up; the return is the app coming back to the foreground (above).
        if (page.current === 'opening') {
          page.current = 'opened';
        }
      } else if (page.current === 'opening') {
        // iOS: the customer closed the page and is back.
        page.current = 'closed';
        void read('return');
      }
    } finally {
      opening.current = false;
    }
  }, [browser, progress.attempt.checkoutUrl, read]);

  // After a start, the gateway's page opens at once; afterwards only when the customer asks.
  const openedAtStart = useRef(false);
  useEffect(() => {
    if (openAtStart && !openedAtStart.current && screen === 'redirect') {
      openedAtStart.current = true;
      void openPage();
    }
  }, [openAtStart, screen, openPage]);

  const chip = SCREEN_CHIP[screen];
  const chipView = <Status style={chip} label={t(`chip.${chip.label}`)} testID="attempt-status" />;
  const checkAgain = <Button kind="tertiary" label={t('attempt.checkAgain')} onPress={() => void read('poll')} fullWidth testID="attempt-check-again" />;
  // Only the reference of a failed read is shown, never the problem's text.
  const uncheckedReference = readError instanceof ApiError ? readError.correlationId : undefined;
  const unchecked =
    readError !== null && waiting ? (
      <View style={{ gap: space[4], alignSelf: 'stretch' }}>
        <Banner tone="info" icon="info" title={t('attempt.unchecked.title')} body={t('attempt.unchecked.body')} testID="attempt-unchecked" />
        {uncheckedReference !== undefined && (
          <AppText variant="caption" color={color.text.secondary}>
            {t('errors.reference', { reference: uncheckedReference })}
          </AppText>
        )}
      </View>
    ) : null;

  // The prompt and the gateway's page (Figma "Mobile-money prompt" 15:695).
  if (screen === 'approve' || screen === 'takingLonger' || screen === 'redirect') {
    const left = screen === 'approve' ? countdown(progress.attempt.customerActionExpiresAt, clock) : null;
    const digits = maskedPhoneEnding(progress.attempt.phoneNumberMasked);
    const line = digits === null ? t('attempt.line', { amount: formatMoney(progress.attempt.amount), method }) : t('attempt.lineEnding', { amount: formatMoney(progress.attempt.amount), method, digits });
    return (
      <Column testID={`attempt-${screen}`}>
        {unchecked}
        <View style={{ backgroundColor: color.bg.surface, borderRadius: radius.xl, padding: space[24], gap: space[16], alignItems: 'center', alignSelf: 'stretch' }}>
          <Ring screen={screen} left={left} />
          <StateText title={title} body={screen === 'approve' ? line : body} more={screen === 'approve' ? body : undefined} center />
          {chipView}
          <View style={{ gap: space[8], alignSelf: 'stretch' }}>
            {screen === 'approve' && (
              <>
                <Button kind="secondary" label={t('attempt.approve.noPrompt')} onPress={() => setSheet(true)} fullWidth testID="attempt-no-prompt" />
                <Button kind="tertiary" label={t('attempt.changeMethod')} onPress={actions.changeMethod} fullWidth testID="attempt-change-method" />
              </>
            )}
            {screen === 'takingLonger' && (
              <>
                <Button label={t('attempt.seeInvoice')} onPress={actions.seeInvoice} fullWidth testID="attempt-see-invoice" />
                {checkAgain}
              </>
            )}
            {screen === 'redirect' && (
              <>
                {openFailed && (
                  <AppText variant="bodyS" color={color.text.danger} accessibilityRole="alert" testID="attempt-open-failed">
                    {t('attempt.redirect.openFailed')}
                  </AppText>
                )}
                <Button label={t('attempt.redirect.continue')} onPress={() => void openPage()} fullWidth testID="attempt-open-page" />
                <AppText variant="bodyS" color={color.text.secondary} align="center">
                  {t('attempt.redirect.closeHint')}
                </AppText>
                {checkAgain}
                <Button kind="tertiary" label={t('attempt.changeMethod')} onPress={actions.changeMethod} fullWidth testID="attempt-change-method" />
              </>
            )}
          </View>
          <SecureNote />
        </View>
        {screen === 'approve' && (
          <PromptNotReceivedSheet
            method={method}
            visible={sheet}
            onClose={() => setSheet(false)}
            onResend={() => {
              setSheet(false);
              actions.payAgain(progress.attempt.method);
            }}
            onAnother={() => {
              setSheet(false);
              actions.changeMethod();
            }}
          />
        )}
      </Column>
    );
  }

  // Every other state (Figma "Payment / Pending", "Success", "Failed", "Expired").
  const amount = formatMoney(progress.attempt.amount);
  const tryAgain = screen === 'failed' || screen === 'expired' || screen === 'cancelled';
  return (
    <Column testID={`attempt-${screen}`}>
      {unchecked}
      <Illustration screen={screen} />
      <StateText title={title} body={body} more={tryAgain ? t('attempt.failed.retry') : undefined} />
      {chipView}
      <Card>
        <View style={{ gap: space[8] }}>
          <LabelValue label={screen === 'paid' && progress.attempt.status === 'SUCCEEDED' ? t('attempt.paidAmount') : t('attempt.amount')} value={amount} strong testID="attempt-amount" />
          <LabelValue label={t('attempt.method')} value={method} />
          {screen === 'paid' && when !== null && <LabelValue label={t('attempt.date')} value={when} />}
        </View>
      </Card>
      {isWaiting(screen) && (
        <AppText variant="bodyS" color={color.text.secondary}>
          {t('attempt.leave')}
        </AppText>
      )}
      {screen === 'failed' && <Banner tone="info" icon="info" title={t('attempt.charged.title')} body={t('attempt.charged.body')} testID="attempt-charged" />}
      <View style={{ gap: space[8], alignSelf: 'stretch' }}>
        {tryAgain && (
          <>
            <Button label={t('attempt.tryAgain')} onPress={() => actions.payAgain(progress.attempt.method)} fullWidth testID="attempt-try-again" />
            <Button kind="secondary" label={t('attempt.anotherMethod')} onPress={actions.changeMethod} fullWidth testID="attempt-another-method" />
          </>
        )}
        <Button kind={isWaiting(screen) ? 'secondary' : tryAgain ? 'tertiary' : 'primary'} label={t('attempt.seeInvoice')} onPress={actions.seeInvoice} fullWidth testID="attempt-see-invoice" />
        {waiting && checkAgain}
      </View>
    </Column>
  );
}
