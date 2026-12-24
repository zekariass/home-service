// SIGN-IN PLACEHOLDER. Real customer sign-in (phone number, SMS code, the refresh token in
// secure storage; contracts/openapi/modules/identity.yaml) is task P1.M1, built from the Figma
// frames "Customer mobile / 01 Sign-in / ...". It calls `startSession(tokens)`. Until then this
// screen says so, and only a development build offers a button that starts a placeholder
// session (session-store.ts). A release build has no way in: `placeholderSignInAvailable` is `__DEV__`.
import { color } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { useSession } from '@/session/session-context';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function SignInScreen() {
  const t = useT('mobileShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { sessions } = useServices();
  const { startPlaceholderSession } = useSession();
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const placeholderAvailable = sessions.placeholderSignInAvailable;
  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  const start = async () => {
    setBusy(true);
    setFailed(false);
    // False while the previous session's wipe cannot finish (issue #55): say so, and let the
    // customer try again, instead of a button that silently does nothing.
    const started = await startPlaceholderSession();
    setBusy(false);
    setFailed(!started);
  };

  return (
    <Screen
      appBar={<BackAppBar title={t('signIn.title')} backLabel={t('actions.back')} onBack={back} />}
      footer={
        placeholderAvailable ? (
          <ActionBar bottomInset={insets.bottom}>
            <Button
              label={t('signIn.developmentOnly')}
              onPress={() => void start()}
              disabled={busy}
              fullWidth
              testID="placeholder-sign-in"
            />
          </ActionBar>
        ) : undefined
      }>
      <AppText variant="titleL" accessibilityRole="header">
        {t('signIn.heading')}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary}>
        {t('signIn.body')}
      </AppText>
      {failed && <Banner tone="danger" icon="info" title={t('signIn.failed.title')} body={t('signIn.failed.body')} testID="sign-in-failed" />}
      {placeholderAvailable && (
        <Banner tone="info" icon="info" title={t('signIn.developmentTitle')} body={t('signIn.developmentNote')} />
      )}
    </Screen>
  );
}
