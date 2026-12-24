// Signed-out start screen (Figma: Provider / Welcome). The language switch comes first, so a
// provider picks Amharic or English before reading anything else.
import { color, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/i18n/locale';
import { LanguageSwitch } from '@/shell/language-switch';
import { AppText } from '@/ui/app-text';
import { ActionBar, Button } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function WelcomeScreen() {
  const t = useT('providerShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  return (
    <Screen
      footer={
        <ActionBar bottomInset={insets.bottom}>
          {/* The application (onboarding, P1 provider tasks) starts with the phone number too. */}
          <Button label={t('welcome.startApplication')} onPress={() => router.push('/sign-in')} fullWidth />
          <Button kind="tertiary" label={t('welcome.signIn')} onPress={() => router.push('/sign-in')} fullWidth />
        </ActionBar>
      }>
      <View style={{ paddingTop: space[32], gap: space[20] }}>
        <AppText variant="titleM" color={color.text.brand}>
          {t('welcome.brand')}
        </AppText>
        <AppText variant="titleL" accessibilityRole="header">
          {t('welcome.title')}
        </AppText>
        <AppText variant="bodyM" color={color.text.secondary}>
          {t('welcome.body')}
        </AppText>
        <AppText variant="labelM" color={color.text.secondary}>
          {t('welcome.chooseLanguage')}
        </AppText>
        <LanguageSwitch />
        <Button kind="tertiary" label={t('profile.market')} onPress={() => router.push('/market')} fullWidth />
      </View>
    </Screen>
  );
}
