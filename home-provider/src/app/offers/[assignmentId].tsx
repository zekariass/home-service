// A job offer (Figma "Provider / Job offer" 45:1093, decline sheet "Provider / Job offer /
// Decline reason" 45:1171): what, when, roughly where and the pay, the time left to reply, and
// Accept or Decline (assignment.yaml getMyJobOffer, acceptMyJobOffer, declineMyJobOffer).
// - The answer is sent with an Idempotency-Key and survives a slow network (offer-answers.ts):
//   an answer the app could not confirm says so, and trying again cannot accept twice.
// - 409: the offer is read again and the screen says what became of it (expired, no longer
//   available, already accepted or declined).
// - The countdown follows `respondBy` by this phone's clock; when it reaches zero the offer is
//   read again and the server's answer decides (job-format.ts `timeLeftMs`, OPEN-QUESTION).
//   Screen readers hear the time left at 5 minutes, 1 minute and when it is up, and every result.
// - An accepted job is saved for offline use at once (saved-jobs.ts), then its screen opens.
import { color, radius, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { AccessibilityInfo, ActivityIndicator, Modal, Pressable, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ApiError } from '@/api/client';
import { useT } from '@/i18n/locale';
import { OfferCard } from '@/jobs/job-cards';
import { timeLeftMs, useNow } from '@/jobs/job-format';
import { DECLINE_REASONS, type JobDeclineReasonCode, type MyJobOffer } from '@/jobs/jobs-api';
import { acceptOffer, useJobs, useOffer } from '@/jobs/jobs-context';
import { useServiceList } from '@/jobs/reference-data';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { OfflineBanner } from '@/shell/tab-placeholder';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Banner, Button, ErrorState } from '@/ui/components';
import { Chip } from '@/ui/form';
import { Centered, Screen } from '@/ui/screen';

type Message = { readonly tone: 'info' | 'danger'; readonly title: string; readonly body?: string };

/** Which announcement the time left is in: more than 5 minutes, 5, 1, or none left. */
function countdownStage(left: number | undefined): 'long' | 'five' | 'one' | 'up' | 'none' {
  if (left === undefined) return 'none';
  if (left === 0) return 'up';
  if (left <= 60_000) return 'one';
  if (left <= 5 * 60_000) return 'five';
  return 'long';
}

export default function OfferScreen() {
  const t = useT('providerJobs');
  const common = useT('common');
  const router = useRouter();
  const { assignmentId } = useLocalSearchParams<{ assignmentId: string }>();
  const { now: clock, cache } = useServices();
  const { answers, saved } = useJobs();
  const now = useNow(clock, 1000);
  const offline = useNetworkStatus() === 'offline';
  const services = useServiceList();
  const { state, reload, set } = useOffer(assignmentId);
  const [busy, setBusy] = useState<'accept' | 'decline' | null>(null);
  const answering = useRef(false);
  const [message, setMessage] = useState<Message | null>(null);
  const [sheetOpen, setSheetOpen] = useState(false);
  const [reason, setReason] = useState<JobDeclineReasonCode | undefined>(undefined);

  const offer = state.status === 'ready' ? state.offer : undefined;
  const left = offer?.status === 'OPEN' ? timeLeftMs(offer, now) : undefined;
  const stage = countdownStage(left);

  // Announce the time left when it enters the last 5 minutes and the last minute (with the real
  // time left, also when the offer opens inside them) and when it is up, and read the offer
  // again at zero: the server decides whether it can still be answered.
  const [lastStage, setLastStage] = useState<{ readonly stage: typeof stage; readonly left: number | undefined }>({ stage, left });
  if (stage !== lastStage.stage) {
    setLastStage({ stage, left });
  }
  useEffect(() => {
    const { stage: entered, left: leftThen } = lastStage;
    if ((entered === 'five' || entered === 'one') && leftThen !== undefined) {
      AccessibilityInfo.announceForAccessibility(
        leftThen < 60_000 ? t('offer.replyInSecondsLabel') : t('offer.replyInLabel', { minutes: Math.ceil(leftThen / 60_000) }),
      );
    } else if (entered === 'up') {
      AccessibilityInfo.announceForAccessibility(t('offer.timeUp'));
      reload();
    }
    // Only a change of stage announces, not every second.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lastStage.stage]);

  const say = (next: Message) => {
    setMessage(next);
    AccessibilityInfo.announceForAccessibility(next.body === undefined ? next.title : `${next.title}. ${next.body}`);
  };

  const unavailable = (current: MyJobOffer | null) => {
    if (current !== null) {
      set({ status: 'ready', offer: current });
    }
    const status = current?.status;
    say({ tone: 'info', title: status === undefined || status === 'OPEN' ? t('result.unavailable') : t(`result.${status}`) });
  };

  const failed = (error: unknown) =>
    say({
      tone: 'danger',
      title: t('result.failed.title'),
      body:
        error instanceof ApiError && error.correlationId !== undefined
          ? `${t('result.failed.body')} ${t('errorReference', { reference: error.correlationId })}`
          : t('result.failed.body'),
    });

  const accept = async () => {
    // Two taps in one frame both see `busy` still null: the ref stops the second (the answers
    // are single-flight too, so even then one request would be sent).
    if (answers === null || answering.current) return;
    answering.current = true;
    setBusy('accept');
    setMessage(null);
    const outcome = await acceptOffer(answers, saved, cache, assignmentId);
    switch (outcome.kind) {
      case 'done':
        AccessibilityInfo.announceForAccessibility(t('result.accepted'));
        router.replace({ pathname: '/jobs/[assignmentId]', params: { assignmentId } });
        break;
      case 'unknown':
        say({ tone: 'info', title: t('result.unknown.title'), body: t('result.unknown.body') });
        break;
      case 'unavailable':
        unavailable(outcome.offer);
        break;
      case 'gone':
        set({ status: 'gone' });
        AccessibilityInfo.announceForAccessibility(t('result.gone'));
        break;
      case 'failed':
        failed(outcome.error);
        break;
    }
    answering.current = false;
    setBusy(null);
  };

  const decline = async () => {
    if (answers === null || answering.current) return;
    answering.current = true;
    setBusy('decline');
    setMessage(null);
    const outcome = await answers.decline(assignmentId, reason);
    switch (outcome.kind) {
      case 'done':
        setSheetOpen(false);
        set({ status: 'ready', offer: outcome.value });
        say({ tone: 'info', title: t('result.declined') });
        break;
      case 'unknown':
        setSheetOpen(false);
        say({ tone: 'info', title: t('result.unknown.title'), body: t('result.unknown.body') });
        break;
      case 'unavailable':
        setSheetOpen(false);
        unavailable(outcome.offer);
        break;
      case 'gone':
        setSheetOpen(false);
        set({ status: 'gone' });
        AccessibilityInfo.announceForAccessibility(t('result.gone'));
        break;
      case 'failed':
        setSheetOpen(false);
        failed(outcome.error);
        break;
    }
    answering.current = false;
    setBusy(null);
  };

  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  let body;
  if (state.status === 'loading') {
    body = (
      <Centered>
        <View style={{ alignItems: 'center', gap: space[12] }}>
          <ActivityIndicator color={color.icon.brand} />
          <AppText variant="bodyM" color={color.text.secondary}>
            {common('status.loading')}
          </AppText>
        </View>
      </Centered>
    );
  } else if (state.status === 'gone' || state.status === 'offline') {
    body = (
      <View style={{ gap: space[16] }}>
        <Banner
          tone="info"
          icon="info"
          title={state.status === 'gone' ? t('result.gone') : t('offers.offline')}
          testID={state.status === 'gone' ? 'offer-gone' : 'offer-offline'}
        />
        <Button kind="secondary" label={t('backToJobs')} onPress={() => router.replace('/')} fullWidth />
      </View>
    );
  } else if (state.status === 'error') {
    body = <ErrorState title={t('error.title')} body={t('error.body')} retryLabel={common('actions.retry')} onRetry={reload} />;
  } else {
    const current = state.offer;
    const open = current.status === 'OPEN';
    const canAccept = open && current.allowedActions.includes('ACCEPT') && answers !== null && !offline;
    const canDecline = open && current.allowedActions.includes('DECLINE') && answers !== null && !offline;
    body = (
      <View style={{ gap: space[12] }}>
        {message !== null && <Banner tone={message.tone} icon={message.tone === 'danger' ? 'alertCircle' : 'info'} title={message.title} body={message.body} testID="offer-result" />}
        <OfferCard offer={current} now={now} services={services} showPayLines>
          {open && (
            <View style={{ flexDirection: 'row', gap: space[8] }}>
              <View style={{ flex: 1 }}>
                <Button
                  kind="secondary"
                  label={t('offer.decline')}
                  onPress={() => setSheetOpen(true)}
                  disabled={!canDecline || busy !== null}
                  fullWidth
                  testID="offer-decline"
                />
              </View>
              <View style={{ flex: 1 }}>
                <Button
                  label={t('offer.accept')}
                  onPress={() => void accept()}
                  disabled={!canAccept || busy !== null}
                  fullWidth
                  testID="offer-accept"
                />
              </View>
            </View>
          )}
          {busy === 'accept' && <ActivityIndicator color={color.icon.brand} accessibilityLabel={common('status.loading')} />}
        </OfferCard>
        {open ? (
          <AppText variant="bodyS" color={color.text.secondary}>
            {t('offer.declineNote')}
          </AppText>
        ) : current.status === 'ACCEPTED' ? (
          <Button
            kind="secondary"
            label={t('job.appBar')}
            onPress={() => router.replace({ pathname: '/jobs/[assignmentId]', params: { assignmentId } })}
            fullWidth
            testID="offer-see-job"
          />
        ) : (
          <Button kind="secondary" label={t('backToJobs')} onPress={() => router.replace('/')} fullWidth testID="offer-back-to-jobs" />
        )}
      </View>
    );
  }

  return (
    <Screen appBar={<BackAppBar title={t('offer.appBar')} backLabel={t('back')} onBack={back} />}>
      {offline && <OfflineBanner />}
      {body}
      <DeclineSheet
        visible={sheetOpen}
        reason={reason}
        onReason={setReason}
        busy={busy === 'decline'}
        onSend={() => void decline()}
        onClose={() => setSheetOpen(false)}
      />
    </Screen>
  );
}

/** "Why not?": an optional reason, then Send (Figma 45:1171). No free text (assignment.yaml). */
function DeclineSheet({
  visible,
  reason,
  onReason,
  busy,
  onSend,
  onClose,
}: {
  readonly visible: boolean;
  readonly reason: JobDeclineReasonCode | undefined;
  readonly onReason: (reason: JobDeclineReasonCode | undefined) => void;
  readonly busy: boolean;
  readonly onSend: () => void;
  readonly onClose: () => void;
}) {
  const t = useT('providerJobs');
  const insets = useSafeAreaInsets();
  return (
    <Modal visible={visible} transparent animationType="slide" onRequestClose={onClose}>
      <View style={{ flex: 1, justifyContent: 'flex-end' }}>
        <Pressable
          style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0, backgroundColor: color.bg.inverse, opacity: 0.4 }}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel={t('decline.back')}
        />
        <View
          accessibilityViewIsModal
          testID="decline-sheet"
          style={{
            backgroundColor: color.bg.surface,
            borderTopLeftRadius: radius.xl,
            borderTopRightRadius: radius.xl,
            padding: space[16],
            paddingBottom: space[16] + insets.bottom,
            gap: space[16],
          }}>
          <View style={{ gap: space[4] }}>
            <AppText variant="titleM" accessibilityRole="header">
              {t('decline.title')}
            </AppText>
            <AppText variant="bodyS" color={color.text.secondary}>
              {t('decline.subtitle')}
            </AppText>
          </View>
          <View accessibilityRole="radiogroup" style={{ flexDirection: 'row', flexWrap: 'wrap', gap: space[8] }}>
            {DECLINE_REASONS.map((code) => (
              <Chip
                key={code}
                label={t(`decline.reason.${code}`)}
                selected={reason === code}
                onPress={() => onReason(reason === code ? undefined : code)}
                testID={`decline-reason-${code}`}
              />
            ))}
          </View>
          <Button label={t('decline.send')} onPress={onSend} disabled={busy} fullWidth testID="decline-send" />
          <Button kind="tertiary" label={t('decline.back')} onPress={onClose} disabled={busy} fullWidth />
        </View>
      </View>
    </Modal>
  );
}
