// Profile tab (Figma "Customer app / 20 Profile", node 33:4188).
// - Signed in: the avatar, the first name and the masked phone number, then Personal details,
//   Addresses and Language and calendar, and Sign out. The rows of later tasks (household
//   preferences, providers, payment methods, referrals, notifications, privacy and your data)
//   come with them (P1.R1, P1.M4, P1.M6).
// - Signed out: the language, the city and "Sign in", and why the session ended when the server
//   refused it.
// The profile and the addresses are read cache first (personal, sealed for the account), and again
// each time the tab comes back into view.
import { color, space } from '@home-service/design-tokens';
import { createTranslator } from '@home-service/i18n/mobile';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useRef } from 'react';
import { View } from 'react-native';

import { firstNameOf, useAddresses, useProfile } from '@/account/customer-account';
import { useLocale, useT } from '@/i18n/locale';
import { useSession } from '@/session/session-context';
import { CityChip } from '@/shell/city-chip';
import { LanguageSwitch } from '@/shell/language-switch';
import { OfflineNotice } from '@/shell/states';
import { maskPhone } from '@/sign-in/phone';
import { AppText } from '@/ui/app-text';
import { Banner, Button, Card, RootAppBar, Skeleton } from '@/ui/components';
import { Avatar, ListItem } from '@/ui/form';
import { Screen } from '@/ui/screen';

const LANGUAGE_NAMES = {
  en: createTranslator('en', 'mobileShell')('language.english'),
  am: createTranslator('am', 'mobileShell')('language.amharic'),
} as const;

function SignedInProfile() {
  const t = useT('mobileAccount');
  const router = useRouter();
  const { locale } = useLocale();
  const profile = useProfile();
  const addresses = useAddresses();
  const reloadProfile = profile.reload;
  const reloadAddresses = addresses.reload;
  const appeared = useRef(false);
  useFocusEffect(
    useCallback(() => {
      if (appeared.current) {
        reloadProfile();
        reloadAddresses();
      }
      appeared.current = true;
    }, [reloadProfile, reloadAddresses]),
  );

  const data = profile.state.status === 'ready' ? profile.state.data : undefined;
  const name = firstNameOf(data);
  const phone = data === undefined ? undefined : maskPhone(data.phoneNumber);
  const addressCount = addresses.state.status === 'ready' ? t('profile.addressCount', { count: addresses.state.data.items.length }) : t('profile.loadingSummary');
  const settingsSummary =
    data === undefined
      ? t('profile.loadingSummary')
      : t('profile.settingsSummary', {
          language: LANGUAGE_NAMES[locale],
          calendar: data.calendarDisplay === 'ETHIOPIAN' ? t('settings.calendarEthiopian') : t('settings.calendarGregorian'),
        });

  return (
    <>
      {data === undefined && profile.state.status === 'loading' ? (
        <Skeleton height={64} />
      ) : (
        <View
          accessible
          accessibilityLabel={phone === undefined ? undefined : t('profile.headerLabel', { name: name ?? t('profile.addName'), phone })}
          style={{ flexDirection: 'row', alignItems: 'center', gap: space[16] }}
          testID="profile-header">
          <Avatar initial={name === undefined ? undefined : Array.from(name)[0]?.toLocaleUpperCase()} />
          <View style={{ flex: 1, gap: space[2] }}>
            <AppText variant="titleM">{name ?? t('profile.addName')}</AppText>
            {phone !== undefined && (
              <AppText variant="bodyM" color={color.text.secondary} lang="en" testID="profile-phone">
                {phone}
              </AppText>
            )}
          </View>
        </View>
      )}
      <View style={{ gap: space[8] }}>
        <ListItem icon="user" title={t('profile.details')} subtitle={t('profile.detailsHint')} onPress={() => router.push('/account/details')} testID="profile-details" />
        <ListItem icon="pin" title={t('profile.addresses')} subtitle={addressCount} onPress={() => router.push('/account/addresses')} testID="profile-addresses" />
        <ListItem icon="globe" title={t('profile.settings')} subtitle={settingsSummary} onPress={() => router.push('/account/settings')} testID="profile-settings" />
      </View>
    </>
  );
}

export default function ProfileTab() {
  const t = useT('mobileShell');
  const account = useT('mobileAccount');
  const signIn = useT('mobileSignIn');
  const router = useRouter();
  const { session, signingOut, signOut, endReason } = useSession();
  // While sign-out's wipe runs the session is already gone; the button stays, disabled, until
  // the device is clean, so the customer sees it is still signing out and cannot start it twice.
  const showSignOut = session !== null || signingOut;
  const signOutButton = (
    <Button
      kind="secondary"
      label={signingOut ? account('profile.signingOut') : t('actions.signOut')}
      onPress={() => void signOut()}
      disabled={signingOut}
      fullWidth
      testID="sign-out"
    />
  );
  return (
    <Screen appBar={<RootAppBar title={t('tabs.profile')} />}>
      <OfflineNotice />
      {session?.kind === 'customer' ? (
        <>
          <SignedInProfile />
          {signOutButton}
        </>
      ) : (
        <>
          {session === null && endReason === 'refused' && (
            <Banner tone="info" icon="info" title={signIn('refused.title')} body={signIn('refused.body')} testID="session-refused" />
          )}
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
              {session === null ? t('signedOut.profile') : account('profile.placeholderSession')}
            </AppText>
            {showSignOut ? (
              signOutButton
            ) : (
              <Button label={t('actions.signIn')} onPress={() => router.push('/sign-in')} fullWidth testID="profile-sign-in" />
            )}
          </Card>
        </>
      )}
    </Screen>
  );
}
