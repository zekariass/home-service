// Root layout: loads the fonts, the language and the session while the splash screen shows,
// then the navigation shell. Signed out: welcome and sign-in. Signed in: the tabs, a job offer
// and a job. The market screen is open to both (it is public reference data).
import { color } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n/provider';
import { useFonts } from 'expo-font';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useState } from 'react';

import { LocaleProvider } from '@/i18n/locale';
import { JobsProvider } from '@/jobs/jobs-context';
import { DEFAULT_LOCALE, loadLocale, saveLocale } from '@/preferences/preferences';
import { ServicesProvider, useServices, type AppServices } from '@/services/app-services';
import { createDeviceServices } from '@/services/device-services';
import { SessionProvider, bindSession, loadSessionAtStart, sessionOf, useSession, type SessionCheck } from '@/session/session-context';
import { FontsLoadedContext } from '@/ui/app-text';
import { appFonts } from '@/ui/fonts';

void SplashScreen.preventAutoHideAsync();

interface Boot {
  readonly locale: Locale;
  readonly session: SessionCheck;
}

export default function RootLayout() {
  const [services] = useState<AppServices>(createDeviceServices);
  const [fontsLoaded, fontError] = useFonts(appFonts);
  const [boot, setBoot] = useState<Boot | null>(null);

  useEffect(() => {
    // The first-run check and an unfinished sign-out wipe run first, before the session loads
    // and before any screen can read the cache. Either failing means no session (fail closed).
    // The cache (its account) and the tokens are bound to the session before the first screen
    // can read it.
    void Promise.all([loadLocale(services.preferences), loadSessionAtStart(services)]).then(
      ([locale, session]) => {
        bindSession(services, sessionOf(session));
        setBoot({ locale, session });
      },
      () => setBoot({ locale: DEFAULT_LOCALE, session: { status: 'unavailable' } }),
    );
  }, [services]);

  // A font that fails to load does not block the app: text then uses the system font.
  const ready = boot !== null && (fontsLoaded || fontError !== null);
  useEffect(() => {
    if (ready) {
      void SplashScreen.hideAsync();
    }
  }, [ready]);

  if (!ready) {
    return null;
  }
  return (
    <ServicesProvider services={services}>
      <FontsLoadedContext value={fontsLoaded}>
        <Shell boot={boot} />
      </FontsLoadedContext>
    </ServicesProvider>
  );
}

function Shell({ boot }: { readonly boot: Boot }) {
  const { preferences } = useServices();
  const [locale, setLocaleState] = useState(boot.locale);
  const setLocale = useCallback((next: Locale) => {
    setLocaleState(next);
    void saveLocale(preferences, next).catch(() => undefined);
  }, [preferences]);

  return (
    <LocaleProvider locale={locale} setLocale={setLocale}>
      <SessionProvider initial={boot.session}>
        {/* Light mode only: the design defines no dark mode (design-tokens README, Known gaps). */}
        <StatusBar style="dark" />
        <JobsProvider>
          <Navigator />
        </JobsProvider>
      </SessionProvider>
    </LocaleProvider>
  );
}

function Navigator() {
  const { session } = useSession();
  const signedIn = session !== null;
  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
      <Stack.Protected guard={signedIn} redirectTo="welcome">
        <Stack.Screen name="(tabs)" />
        <Stack.Screen name="offers/[assignmentId]" />
        <Stack.Screen name="jobs/[assignmentId]" />
      </Stack.Protected>
      <Stack.Protected guard={!signedIn} redirectTo="(tabs)">
        <Stack.Screen name="welcome" />
        <Stack.Screen name="sign-in" />
      </Stack.Protected>
      <Stack.Screen name="market" />
    </Stack>
  );
}
