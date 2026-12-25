// Sign-in, step 1: the phone number (Figma "Provider / Sign in / Phone", node 43:78). The code is
// sent by SMS in the app's language (identity.yaml, `requestSignInChallenge`, accountType PROVIDER).
//
// Not built from the frame, on purpose:
// - The "No smartphone?" card: it names the call-centre number, which is not settled
//   (OPEN-QUESTION, P1.M1 and P1.K1: the call-centre number, Design §6.8; the frame's own note:
//   assisted onboarding by phone).
// - Terms and privacy consent at sign-in (OPEN-QUESTION, carried from P1.M1, Design §16).
// - A country picker: the country code is the market's, shown but not chosen.
//
// Development builds only: the placeholder session of P1.M0 (session-store.ts) stays available
// below the form, for working on the shell without a backend. Release builds never show it.
import { color } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useLocale, useT } from '@/i18n/locale';
import { useMarketCode, useServices } from '@/services/app-services';
import { useSession } from '@/session/session-context';
import { callingCodeOf, toE164 } from '@/sign-in/phone';
import { codeRequestProblem, requestSignInCode } from '@/sign-in/sign-in-api';
import { useCloseSignIn, useProblemText, useSignInFlow } from '@/sign-in/sign-in-flow';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button } from '@/ui/components';
import { FieldMessage, PhoneInput } from '@/ui/form';
import { Screen } from '@/ui/screen';

export default function PhoneScreen() {
  const t = useT('providerSignIn');
  const shell = useT('providerShell');
  const { locale } = useLocale();
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const close = useCloseSignIn();
  const { api, sessions } = useServices();
  const { endReason, startPlaceholderSession } = useSession();
  const { setPending } = useSignInFlow();
  const problemText = useProblemText();
  const callingCode = callingCodeOf(useMarketCode());
  const [phone, setPhone] = useState('');
  const [fieldError, setFieldError] = useState<string | undefined>(undefined);
  const [failure, setFailure] = useState<{ readonly text: string; readonly reference?: string } | undefined>(undefined);
  const [busy, setBusy] = useState(false);
  const [placeholderFailed, setPlaceholderFailed] = useState(false);
  const configured = api !== null && callingCode !== undefined;

  const submit = async () => {
    if (busy || api === null || callingCode === undefined) {
      return;
    }
    const phoneNumber = toE164(phone, callingCode);
    setFailure(undefined);
    if (phoneNumber === undefined) {
      setFieldError(t('errors.phoneInvalid'));
      return;
    }
    setFieldError(undefined);
    setBusy(true);
    try {
      const challenge = await requestSignInCode(api, { phoneNumber, language: locale });
      setPending({ phoneNumber, challenge });
      router.push('/sign-in/code');
    } catch (error) {
      const problem = codeRequestProblem(error);
      if (problem.kind === 'message' && problem.key === 'errors.phoneRejected') {
        setFieldError(t('errors.phoneRejected'));
      } else if (problem.kind !== 'locked') {
        setFailure(problemText(problem));
      }
    } finally {
      setBusy(false);
    }
  };

  const startPlaceholder = async () => {
    setPlaceholderFailed(false);
    setPlaceholderFailed(!(await startPlaceholderSession()));
  };

  return (
    <Screen
      appBar={<BackAppBar title={t('title')} backLabel={shell('actions.back')} onBack={close} close={{ label: t('close'), onPress: close }} />}
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button label={t('phone.submit')} onPress={() => void submit()} disabled={busy || !configured} fullWidth testID="send-code" />
        </ActionBar>
      }>
      {endReason === 'refused' && <Banner tone="info" icon="info" title={t('refused.title')} body={t('refused.body')} testID="session-refused" />}
      <AppText variant="titleL" accessibilityRole="header">
        {t('phone.title')}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary}>
        {t('phone.lead')}
      </AppText>
      {configured ? (
        <PhoneInput
          label={t('phone.label')}
          callingCode={`+${callingCode}`}
          callingCodeLabel={t('phone.callingCode', { code: `+${callingCode}` })}
          value={phone}
          onChangeText={(value) => {
            setPhone(value);
            setFieldError(undefined);
          }}
          helper={t('phone.hint')}
          error={fieldError}
          onSubmit={() => void submit()}
          testID="phone-input"
        />
      ) : (
        <Banner tone="danger" icon="info" title={t('errors.notConfigured')} testID="sign-in-not-configured" />
      )}
      {failure !== undefined && (
        <Banner tone="danger" icon="alertCircle" title={failure.text} body={failure.reference} testID="sign-in-failed" />
      )}
      {sessions.placeholderSignInAvailable && (
        <>
          <Banner tone="info" icon="info" title={t('development.title')} body={t('development.note')} />
          <Button kind="tertiary" label={t('development.continue')} onPress={() => void startPlaceholder()} fullWidth testID="placeholder-sign-in" />
          {placeholderFailed && <FieldMessage error text={t('errors.wipePendingBody')} testID="placeholder-failed" />}
        </>
      )}
    </Screen>
  );
}
