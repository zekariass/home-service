// Sign-in, step 2: the code from the SMS (Figma "Customer app / 01 Sign-in / OTP", node 23:150,
// and "Wrong code", node 23:209). Verifying starts a session bound to this device's ID
// (device-id.ts); its refresh token goes to secure storage and its access token stays in memory.
//
// Not built from the frame: "Call me with the code instead". The identity contract has no voice
// channel (Follow-ups).
import { color, space } from '@home-service/design-tokens';
import { Redirect, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { syncLanguageAfterSignIn } from '@/account/profile-language';
import { useLocale, useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { sessionsAllowed, useSession } from '@/session/session-context';
import { maskPhone } from '@/sign-in/phone';
import { codeRequestProblem, requestSignInCode, verificationProblem, verifySignInCode } from '@/sign-in/sign-in-api';
import { useCloseSignIn, useProblemText, useSignInFlow } from '@/sign-in/sign-in-flow';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button } from '@/ui/components';
import { FieldMessage, OtpField } from '@/ui/form';
import { Screen } from '@/ui/screen';

/** Seconds until `at`, by the injected clock, never below 0. */
function secondsUntil(at: string, now: Date): number {
  return Math.max(0, Math.ceil((Date.parse(at) - now.getTime()) / 1000));
}

export default function CodeScreen() {
  const t = useT('mobileSignIn');
  const shell = useT('mobileShell');
  const { locale, setLocale } = useLocale();
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const close = useCloseSignIn();
  const services = useServices();
  const { api, authorizedApi, device, now } = services;
  const { startSession } = useSession();
  const { pending, setPending, setPausedMinutes } = useSignInFlow();
  const problemText = useProblemText();
  const [code, setCode] = useState('');
  const [codeError, setCodeError] = useState<string | undefined>(undefined);
  const [failure, setFailure] = useState<{ readonly title: string; readonly body?: string } | undefined>(undefined);
  const [notice, setNotice] = useState<string | undefined>(undefined);
  const [busy, setBusy] = useState(false);
  const [resendIn, setResendIn] = useState(() => (pending === null ? 0 : secondsUntil(pending.challenge.resendAvailableAt, now())));

  const resendAvailableAt = pending?.challenge.resendAvailableAt;
  useEffect(() => {
    if (resendAvailableAt === undefined) {
      return;
    }
    const tick = () => setResendIn(secondsUntil(resendAvailableAt, now()));
    tick();
    const timer = setInterval(tick, 1000);
    return () => clearInterval(timer);
  }, [resendAvailableAt, now]);

  if (pending === null || api === null) {
    return <Redirect href="/sign-in" />;
  }
  const { challenge, phoneNumber } = pending;

  const verify = async () => {
    if (busy) {
      return;
    }
    setFailure(undefined);
    setNotice(undefined);
    if (code.length !== challenge.codeLength) {
      setCodeError(t('errors.codeFormat', { length: challenge.codeLength }));
      return;
    }
    setBusy(true);
    try {
      // First the install check and any pending sign-out wipe (they may delete the stored device
      // ID), so the session is bound to the ID that stays, and no code is spent while a wipe
      // cannot finish.
      if (!(await sessionsAllowed(services))) {
        setFailure({ title: t('errors.wipePendingTitle'), body: t('errors.wipePendingBody') });
        return;
      }
      const deviceId = await device.get();
      if (deviceId === null) {
        setFailure({ title: t('errors.unavailable') });
        return;
      }
      let tokens;
      try {
        tokens = await verifySignInCode(api, { challengeId: challenge.challengeId, code, deviceId });
      } catch (error) {
        const problem = verificationProblem(error);
        if (problem.kind === 'locked') {
          setPausedMinutes(problem.minutes);
          router.replace('/sign-in/paused');
        } else if (problem.key === 'errors.codeWrong') {
          setCodeError(t('errors.codeWrong'));
        } else {
          const text = problemText(problem);
          setFailure({ title: text.text, body: text.reference });
        }
        return;
      }
      // The stack closes itself once the session starts (the root layout's guard).
      if (await startSession(tokens)) {
        if (authorizedApi !== null) {
          void syncLanguageAfterSignIn(authorizedApi, locale, setLocale);
        }
      } else {
        setFailure({ title: t('errors.wipePendingTitle'), body: t('errors.wipePendingBody') });
      }
    } finally {
      setBusy(false);
    }
  };

  const resend = async () => {
    if (busy) {
      return;
    }
    setBusy(true);
    setFailure(undefined);
    setNotice(undefined);
    try {
      const next = await requestSignInCode(api, { phoneNumber, language: locale });
      setPending({ phoneNumber, challenge: next });
      setCode('');
      setCodeError(undefined);
      setNotice(t('code.resent'));
    } catch (error) {
      const problem = codeRequestProblem(error);
      if (problem.kind !== 'locked') {
        const text = problemText(problem);
        setFailure({ title: text.text, body: text.reference });
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <Screen
      appBar={<BackAppBar title={t('code.appBar')} backLabel={shell('actions.back')} onBack={() => router.back()} close={{ label: t('close'), onPress: close }} />}
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button label={t('code.submit')} onPress={() => void verify()} disabled={busy} fullWidth testID="verify-code" />
        </ActionBar>
      }>
      <AppText variant="titleL" accessibilityRole="header">
        {t('code.title', { length: challenge.codeLength })}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary} testID="code-sent-to">
        {t('code.lead', { phone: maskPhone(phoneNumber) })}
      </AppText>
      <View style={{ gap: space[8] }}>
        <OtpField
          length={challenge.codeLength}
          label={t('code.label')}
          value={code}
          onChangeText={(value) => {
            setCode(value);
            setCodeError(undefined);
          }}
          error={codeError !== undefined}
          testID="otp-input"
        />
        {codeError !== undefined && <FieldMessage error text={codeError} testID="code-error" />}
      </View>
      {notice !== undefined && <Banner tone="info" icon="check" title={notice} testID="code-resent" />}
      {failure !== undefined && <Banner tone="danger" icon="alertCircle" title={failure.title} body={failure.body} testID="code-failed" />}
      {resendIn > 0 ? (
        <AppText variant="bodyS" color={color.text.secondary} align="center" testID="resend-countdown">
          {t('code.resendIn', { seconds: resendIn })}
        </AppText>
      ) : (
        <Button kind="secondary" icon="refresh" label={t('code.resend')} onPress={() => void resend()} disabled={busy} fullWidth testID="resend-code" />
      )}
      <Button kind="tertiary" label={t('code.changeNumber')} onPress={() => router.back()} fullWidth testID="change-number" />
    </Screen>
  );
}
