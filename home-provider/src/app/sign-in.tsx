// SIGN-IN PLACEHOLDER. Real provider sign-in (phone number, SMS code, tokens in secure storage;
// contracts/openapi/modules/identity.yaml) is task P1.K1, built from the Figma frames
// "Provider / Sign in / Phone" and the OTP field. Until then this screen says so, and only a
// development build offers a button that starts a placeholder session (session-store.ts).
// A release build has no way in: `placeholderSignInAvailable` is `__DEV__`.
import { color } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { useSession } from '@/session/session-context';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function SignInScreen() {
  const t = useT('providerSignIn');
  const shell = useT('providerShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { sessions } = useServices();
  const { startPlaceholderSession } = useSession();
  const placeholderAvailable = sessions.placeholderSignInAvailable;

  return (
    <Screen
      appBar={<BackAppBar title={t('title')} backLabel={shell('actions.back')} onBack={() => router.back()} />}
      footer={
        placeholderAvailable ? (
          <ActionBar bottomInset={insets.bottom}>
            <Button
              label={t('placeholder.developmentOnly')}
              onPress={() => void startPlaceholderSession()}
              fullWidth
              testID="placeholder-sign-in"
            />
          </ActionBar>
        ) : undefined
      }>
      <AppText variant="titleL" accessibilityRole="header">
        {t('placeholder.heading')}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary}>
        {t('placeholder.body')}
      </AppText>
      {placeholderAvailable && (
        <Banner tone="info" icon="info" title={t('placeholder.developmentTitle')} body={t('placeholder.developmentNote')} />
      )}
    </Screen>
  );
}
