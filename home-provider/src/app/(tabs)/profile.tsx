// Profile tab, skeleton: the language switch, the market's reference data and sign-out.
// The provider's own profile (photo, skills, areas, documents) comes with the provider tasks.
import { color } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { View } from 'react-native';

import { useT } from '@/i18n/locale';
import { useNetworkStatus } from '@/network/network-status';
import { useSession } from '@/session/session-context';
import { LanguageSwitch } from '@/shell/language-switch';
import { OfflineBanner } from '@/shell/tab-placeholder';
import { AppText } from '@/ui/app-text';
import { Button, RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function ProfileTab() {
  const t = useT('providerShell');
  const router = useRouter();
  const { signOut } = useSession();
  const offline = useNetworkStatus() === 'offline';
  return (
    <Screen appBar={<RootAppBar title={t('tabs.profile')} />}>
      {offline && <OfflineBanner />}
      <AppText variant="labelM" color={color.text.secondary}>
        {t('profile.language')}
      </AppText>
      <LanguageSwitch />
      <View style={{ flex: 1 }} />
      <Button kind="tertiary" label={t('profile.market')} onPress={() => router.push('/market')} fullWidth />
      <Button kind="tertiary" label={t('profile.signOut')} onPress={() => void signOut()} fullWidth testID="sign-out" />
    </Screen>
  );
}
