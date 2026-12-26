// Rate a completed visit (Figma "15 Rate the visit", 30:2933; fulfilment.yaml createMyVisitRating):
// an overall score, a score for each aspect the visit asks about, and an optional note. Sent with
// an Idempotency-Key: after a lost answer the same rating is sent again with the same key (it is
// not recorded twice); after a refusal the next attempt gets a new key. One send runs at a time.
//
// Not built from the frame (no operation or field in the contracts): the "What went well" chips,
// tips and "ask for the same provider again".
import { color, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ApiError } from '@/api/client';
import { useT } from '@/i18n/locale';
import { StarInput } from '@/orders/components';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import type { ActionProblem } from '@/orders/model';
import { getMyVisit, idParam, type CustomerVisit } from '@/orders/orders-api';
import { characterCount, checkFeedback, FEEDBACK_MAX_LENGTH, ratingInput, useRatingSender } from '@/orders/rating';
import { aspectName } from '@/orders/texts';
import { ActionProblemBanner, announce, leadOf } from '@/orders/visit-sections';
import { LoadError } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Button, Card, EmptyState, Skeleton } from '@/ui/components';
import { TextField } from '@/ui/form';
import { Screen } from '@/ui/screen';

export default function RateVisitScreen() {
  const t = useT('mobileOrders');
  const shell = useT('mobileShell');
  const router = useRouter();
  const params = useLocalSearchParams<{ occurrenceId?: string }>();
  const occurrenceId = idParam(params.occurrenceId);
  const load = useCallback<Loader<CustomerVisit>>((api, signal) => getMyVisit(api, occurrenceId!, signal), [occurrenceId]);
  const { state, reload } = useLiveResource(occurrenceId === undefined ? null : load);
  const appBar = <BackAppBar title={t('rate.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />;

  if (occurrenceId === undefined || (state.status === 'error' && state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 404)) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="calendarLarge" title={t('errors.notFound')} body={t('visit.notFoundBody')} />
      </Screen>
    );
  }
  if (state.status === 'loading') {
    return (
      <Screen appBar={appBar}>
        <Skeleton height={240} />
      </Screen>
    );
  }
  if (state.status === 'error') {
    return (
      <Screen appBar={appBar}>
        <LoadError error={state.error} onRetry={reload} />
      </Screen>
    );
  }
  const visit = state.data;
  if (visit.rating.rated || !visit.rating.canRate) {
    return (
      <Screen appBar={appBar}>
        <EmptyState
          icon="calendarLarge"
          title={visit.rating.rated ? t('completion.rated') : t('rate.cannotRate')}
          body={t('rate.body')}
          action={<Button kind="secondary" label={shell('actions.back')} onPress={() => router.back()} testID="rate-back" />}
        />
      </Screen>
    );
  }
  return <RatingForm visit={visit} appBar={appBar} onVisitChanged={reload} />;
}

function RatingForm({ visit, appBar, onVisitChanged }: { readonly visit: CustomerVisit; readonly appBar: ReactNode; readonly onVisitChanged: () => void }) {
  const t = useT('mobileOrders');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const sender = useRatingSender();
  // False once the screen has gone (back, or closed with the session): a late answer then neither
  // navigates (that would pop the screen under it) nor is announced.
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const [overall, setOverall] = useState<number | undefined>(undefined);
  const [scores, setScores] = useState<Readonly<Record<string, number>>>({});
  const [feedback, setFeedback] = useState('');
  const [overallMissing, setOverallMissing] = useState(false);
  const [problem, setProblem] = useState<{ readonly problem: ActionProblem; readonly reference?: string } | null>(null);
  const [sending, setSending] = useState(false);
  const sendingRef = useRef(false);

  const aspects = visit.rating.aspects ?? [];
  const checked = checkFeedback(feedback);
  const feedbackError = checked.ok
    ? undefined
    : checked.problem === 'tooLong'
      ? t('rate.feedbackTooLong', { max: FEEDBACK_MAX_LENGTH })
      : t('rate.feedbackInvalid');
  const lead = leadOf(visit);

  const send = async () => {
    if (sendingRef.current || sender === null) {
      return;
    }
    if (overall === undefined) {
      setOverallMissing(true);
      announce(t('rate.overallRequired'));
      return;
    }
    if (!checked.ok) {
      announce(feedbackError!);
      return;
    }
    sendingRef.current = true;
    setSending(true);
    setProblem(null);
    try {
      const outcome = await sender.send(visit.occurrenceId, ratingInput(overall, scores, aspects, checked.value));
      if (!mounted.current) {
        return;
      }
      if (outcome.kind === 'rated') {
        announce(t('rate.sent'));
        router.back();
        return;
      }
      setProblem({ problem: outcome.problem, reference: outcome.reference });
      announce(t(`errors.${outcome.problem}`));
      if (outcome.problem === 'stateChanged' || outcome.problem === 'concurrentChange') {
        onVisitChanged();
      }
    } finally {
      sendingRef.current = false;
      if (mounted.current) {
        setSending(false);
      }
    }
  };

  return (
    <Screen
      appBar={appBar}
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button label={sending ? t('rate.sending') : t('rate.send')} onPress={() => void send()} disabled={sending || sender === null} fullWidth testID="rate-send" />
        </ActionBar>
      }>
      <View style={{ gap: space[4] }}>
        <AppText variant="titleM" accessibilityRole="header">
          {lead === undefined ? t('rate.headingNoName') : t('rate.heading', { name: lead.firstName })}
        </AppText>
        <AppText variant="bodyM" color={color.text.secondary}>
          {t('rate.body')}
        </AppText>
      </View>
      <Card>
        <StarInput
          label={t('rate.overall')}
          value={overall}
          onChange={(score) => {
            setOverall(score);
            setOverallMissing(false);
          }}
          testID="rate-overall"
        />
        {overallMissing && (
          <AppText variant="bodyS" color={color.text.danger} testID="rate-overall-required">
            {t('rate.overallRequired')}
          </AppText>
        )}
        {aspects.map((code) => (
          <StarInput
            key={code}
            label={aspectName(t, code)}
            value={scores[code]}
            onChange={(score) => setScores((previous) => ({ ...previous, [code]: score }))}
            testID={`rate-aspect-${code}`}
          />
        ))}
      </Card>
      <TextField
        label={t('rate.feedback')}
        value={feedback}
        onChangeText={setFeedback}
        placeholder={t('rate.feedbackPlaceholder')}
        helper={t('rate.feedbackHelper')}
        error={feedbackError}
        multiline
        testID="rate-feedback"
      />
      <AppText variant="caption" color={color.text.secondary} testID="rate-feedback-count">
        {t('rate.feedbackCount', { count: characterCount(feedback), max: FEEDBACK_MAX_LENGTH })}
      </AppText>
      {problem !== null && <ActionProblemBanner problem={problem.problem} reference={problem.reference} />}
    </Screen>
  );
}
