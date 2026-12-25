// Profile tab, shell only: the language switch, the city and the session. The customer's own
// profile (name, addresses, household, notifications) comes with P1.M1 and P1.M4 (Figma
// "Customer mobile / 20 Profile / ...").
import { color, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { View } from 'react-native';

import { useT } from '@/i18n/locale';
import { useSession } from '@/session/session-context';
import { CityChip } from '@/shell/city-chip';
import { LanguageSwitch } from '@/shell/language-switch';
import { OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { Button, Card, RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function ProfileTab() {
  const t = useT('mobileShell');
  const router = useRouter();
  const { session, signingOut, signOut } = useSession();
  // While sign-out's wipe runs the session is already gone; the button stays, disabled, until
  // the device is clean, so the customer sees it is still signing out and cannot start it twice.
  const showSignOut = session !== null || signingOut;
  return (
    <Screen appBar={<RootAppBar title={t('tabs.profile')} />}>
      <OfflineNotice />
      <AppText variant="labelM" color={color.text.secondary}>
        {t('profile.language')}
      </AppText>
      <LanguageSwitch />
      <AppText variant="labelM" color={color.text.secondary}>
        {t('profile.city')}
      </AppText>
      <CityChip />
      <AppText variant="labelM" color={color.text.secondary}>
        {t('profile.account')}
      </AppText>
      <Card>
        <AppText variant="bodyM" color={color.text.secondary}>
          {session === null ? t('signedOut.profile') : t('profile.signedIn')}
        </AppText>
        <View style={{ gap: space[8] }}>
          {showSignOut ? (
            <Button
              kind="tertiary"
              label={t('actions.signOut')}
              onPress={() => void signOut()}
              disabled={signingOut}
              fullWidth
              testID="sign-out"
            />
          ) : (
            <Button label={t('actions.signIn')} onPress={() => router.push('/sign-in')} fullWidth testID="profile-sign-in" />
          )}
        </View>
      </Card>
    </Screen>
  );
}
