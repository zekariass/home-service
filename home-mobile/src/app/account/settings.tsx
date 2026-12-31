// Settings (Figma "Customer app / 20 Profile / Settings", node 33:4480): the language, the
// calendar shown first and the Ethiopian local time, saved to the profile (customer.yaml). The
// language changes on this phone at once, whether or not the save reaches the server.
//
// Not built from the frame: the market switch (customer.yaml Q9: a switch is a sign-in in the
// other market) and the notification settings (communications.yaml, P1.M4). The sample dates under
// each calendar come with the date formatting of the booking screens (Follow-ups).
// FOLLOW-UP (P1.M1): the Market contract does not say whether a market offers the Ethiopian
// calendar and local time; both are shown, and a market without them refuses the change (422).
import { color, space } from '@home-service/design-tokens';
import { createTranslator, type Locale } from '@home-service/i18n/mobile';
import { useRouter } from 'expo-router';
import { useRef, useState } from 'react';
import { View } from 'react-native';

import { updateProfile, useProfile, type CustomerProfile } from '@/account/customer-account';
import { useLocale, useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Banner, OptionCard, Skeleton } from '@/ui/components';
import { Chip, SwitchRow } from '@/ui/form';
import { Screen } from '@/ui/screen';

type Display = Pick<CustomerProfile, 'language' | 'calendarDisplay' | 'showLocalTime'>;

const inEnglish = createTranslator('en', 'mobileShell');
const inAmharic = createTranslator('am', 'mobileShell');

export default function SettingsScreen() {
  const t = useT('mobileAccount');
  const shell = useT('mobileShell');
  const router = useRouter();
  const { locale, setLocale } = useLocale();
  const { authorizedApi } = useServices();
  const { state, reload } = useProfile();
  const profile = state.status === 'ready' ? state.data : undefined;
  const [chosen, setChosen] = useState<Partial<Display>>({});
  const [message, setMessage] = useState<{ readonly tone: 'info' | 'danger'; readonly text: string } | undefined>(undefined);
  /** The profile's lockVersion after our own last save, until the reload brings it. */
  const lockVersion = useRef<number | undefined>(undefined);
  const saving = useRef(Promise.resolve());

  const display: Display | undefined =
    profile === undefined
      ? undefined
      : {
          language: locale,
          calendarDisplay: chosen.calendarDisplay ?? profile.calendarDisplay,
          showLocalTime: chosen.showLocalTime ?? profile.showLocalTime,
        };

  /** Saves the choices that differ from the profile, one save after the other. */
  const choose = (change: Partial<Display>) => {
    if (profile === undefined || authorizedApi === null) {
      return;
    }
    if (change.language !== undefined) {
      setLocale(change.language as Locale);
    }
    const next = { ...chosen, ...change };
    setChosen(next);
    setMessage(undefined);
    saving.current = saving.current.then(async () => {
      try {
        const saved = await updateProfile(authorizedApi, {
          lockVersion: lockVersion.current ?? profile.lockVersion,
          language: next.language ?? locale,
          calendarDisplay: next.calendarDisplay ?? profile.calendarDisplay,
          showLocalTime: next.showLocalTime ?? profile.showLocalTime,
        });
        lockVersion.current = saved.lockVersion;
        setMessage({ tone: 'info', text: t('settings.saved') });
      } catch {
        setMessage({ tone: 'danger', text: t('settings.notSaved') });
      }
    });
  };

  const languageChip = (code: Locale, label: string) => (
    <Chip label={label} lang={code} selected={locale === code} onPress={() => choose({ language: code })} testID={`settings-language-${code}`} />
  );

  return (
    <Screen appBar={<BackAppBar title={t('settings.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />}>
      <OfflineNotice />
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'loading' && <Skeleton height={160} />}
      {display !== undefined && (
        <>
          <AppText variant="labelM" color={color.text.secondary}>
            {t('settings.language')}
          </AppText>
          <View accessibilityRole="radiogroup" style={{ flexDirection: 'row', gap: space[8] }}>
            {languageChip('en', inEnglish('language.english'))}
            {languageChip('am', inAmharic('language.amharic'))}
          </View>
          <AppText variant="labelM" color={color.text.secondary}>
            {t('settings.calendar')}
          </AppText>
          <View accessibilityRole="radiogroup" style={{ gap: space[8] }}>
            <OptionCard
              icon="calendar"
              title={t('settings.calendarGregorian')}
              selected={display.calendarDisplay === 'GREGORIAN'}
              onPress={() => choose({ calendarDisplay: 'GREGORIAN' })}
              testID="settings-calendar-gregorian"
            />
            <OptionCard
              icon="calendar"
              title={t('settings.calendarEthiopian')}
              selected={display.calendarDisplay === 'ETHIOPIAN'}
              onPress={() => choose({ calendarDisplay: 'ETHIOPIAN' })}
              testID="settings-calendar-ethiopian"
            />
          </View>
          <AppText variant="labelM" color={color.text.secondary}>
            {t('settings.time')}
          </AppText>
          <SwitchRow
            label={t('settings.localTime')}
            value={display.showLocalTime}
            onChange={(showLocalTime) => choose({ showLocalTime })}
            testID="settings-local-time"
          />
          {message !== undefined && (
            <Banner tone={message.tone} icon={message.tone === 'danger' ? 'alertCircle' : 'check'} title={message.text} testID="settings-message" />
          )}
        </>
      )}
    </Screen>
  );
}
