// Step-up: a fresh SMS code before a sensitive change (identity.yaml `requestStepUpChallenge` and
// `verifyStepUpChallenge`; customer.yaml: setting, changing or clearing the email). Shown when the
// save answers 401 `urn:home-service:problem:step-up-required`. The verified access token replaces
// the one in memory (access-tokens.ts), and the screen sends the same change again.
import { color, space } from '@home-service/design-tokens';
import { useState } from 'react';
import { View } from 'react-native';

import { useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { codeRequestProblem, requestStepUpCode, verificationProblem, verifyStepUpCode, type OtpChallenge, type SignInProblem } from '@/sign-in/sign-in-api';
import { useProblemText } from '@/sign-in/sign-in-flow';
import { AppText } from '@/ui/app-text';
import { Banner, Button, Card } from '@/ui/components';
import { FieldMessage, OtpField } from '@/ui/form';

export function StepUpPanel({ onVerified, onCancel }: { readonly onVerified: () => void; readonly onCancel: () => void }) {
  const t = useT('mobileSignIn');
  const { authorizedApi, accessTokens } = useServices();
  const problemText = useProblemText();
  const [challenge, setChallenge] = useState<OtpChallenge | undefined>(undefined);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [codeError, setCodeError] = useState<string | undefined>(undefined);
  const [failure, setFailure] = useState<string | undefined>(undefined);

  const report = (problem: SignInProblem) => {
    if (problem.kind === 'locked') {
      setFailure(problem.minutes === undefined ? t('locked.bodyLater') : t('locked.body', { minutes: problem.minutes }));
    } else if (problem.kind === 'message' && problem.key === 'errors.codeWrong') {
      setCodeError(t('errors.codeWrong'));
    } else {
      setFailure(problemText(problem).text);
    }
  };

  const send = async () => {
    if (authorizedApi === null || busy) {
      return;
    }
    setBusy(true);
    setFailure(undefined);
    try {
      setChallenge(await requestStepUpCode(authorizedApi));
      setCode('');
    } catch (error) {
      report(codeRequestProblem(error));
    } finally {
      setBusy(false);
    }
  };

  const verify = async () => {
    if (authorizedApi === null || challenge === undefined || busy) {
      return;
    }
    if (code.length !== challenge.codeLength) {
      setCodeError(t('errors.codeFormat', { length: challenge.codeLength }));
      return;
    }
    setBusy(true);
    setFailure(undefined);
    const generation = accessTokens.generationNow;
    try {
      const answer = await verifyStepUpCode(authorizedApi, { challengeId: challenge.challengeId, code });
      accessTokens.replaceAccess(answer, generation);
      onVerified();
    } catch (error) {
      report(verificationProblem(error));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card>
      <View style={{ gap: space[12] }} testID="step-up">
        <AppText variant="titleS" accessibilityRole="header">
          {t('stepUp.title')}
        </AppText>
        <AppText variant="bodyM" color={color.text.secondary}>
          {challenge === undefined ? t('stepUp.lead') : t('stepUp.sent')}
        </AppText>
        {challenge !== undefined && (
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
              testID="step-up-otp"
            />
            {codeError !== undefined && <FieldMessage error text={codeError} />}
          </View>
        )}
        {failure !== undefined && <Banner tone="danger" icon="alertCircle" title={failure} testID="step-up-failed" />}
        {challenge === undefined ? (
          <Button label={t('stepUp.send')} onPress={() => void send()} disabled={busy} fullWidth testID="step-up-send" />
        ) : (
          <Button label={t('stepUp.submit')} onPress={() => void verify()} disabled={busy} fullWidth testID="step-up-verify" />
        )}
        <Button kind="tertiary" label={t('stepUp.cancel')} onPress={onCancel} fullWidth testID="step-up-cancel" />
      </View>
    </Card>
  );
}
