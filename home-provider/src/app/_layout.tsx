// Root layout: loads the fonts, the language and the session while the splash screen shows,
// then the navigation shell. Signed out: welcome and sign-in. Signed in: the tabs. The market
// screen is open to both (it is public reference data).
import { color } from '@home-service/design-tokens';
import type { Locale } from '@home-service/i18n';
import { useFonts } from 'expo-font';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useState } from 'react';

import { LocaleProvider } from '@/i18n/locale';
import { DEFAULT_LOCALE, loadLocale, saveLocale } from '@/preferences/preferences';
import { ServicesProvider, useServices, type AppServices } from '@/services/app-services';
import { createDeviceServices } from '@/services/device-services';
import { SessionProvider } from '@/session/session-context';
import type { Session } from '@/session/session-store';
import { FontsLoadedContext } from '@/ui/app-text';
import { appFonts } from '@/ui/fonts';

void SplashScreen.preventAutoHideAsync();

interface Boot {
  readonly locale: Locale;
  readonly session: Session | null;
}

export default function RootLayout() {
  const [services] = useState<AppServices>(createDeviceServices);
  const [fontsLoaded, fontError] = useFonts(appFonts);
  const [boot, setBoot] = useState<Boot | null>(null);

  useEffect(() => {
    const { preferences, sessions, sessionWipe } = services;
    // A sign-out wipe that did not finish runs first, before any screen can read the cache.
    // While it still fails, no session loads.
    const loadSession = async () => ((await sessionWipe.completePending()) ? sessions.load() : null);
    void Promise.all([
      loadLocale(preferences),
      loadSession().catch(() => null),
    ]).then(([locale, session]) => setBoot({ locale, session }), () => setBoot({ locale: DEFAULT_LOCALE, session: null }));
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
  const [session, setSession] = useState(boot.session);
  const setLocale = useCallback((next: Locale) => {
    setLocaleState(next);
    void saveLocale(preferences, next).catch(() => undefined);
  }, [preferences]);
  const signedIn = session !== null;

  return (
    <LocaleProvider locale={locale} setLocale={setLocale}>
      <SessionProvider session={session} onSessionChange={setSession}>
        {/* Light mode only: the design defines no dark mode (design-tokens README, Known gaps). */}
        <StatusBar style="dark" />
        <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
          <Stack.Protected guard={signedIn} redirectTo="welcome">
            <Stack.Screen name="(tabs)" />
          </Stack.Protected>
          <Stack.Protected guard={!signedIn} redirectTo="(tabs)">
            <Stack.Screen name="welcome" />
            <Stack.Screen name="sign-in" />
          </Stack.Protected>
          <Stack.Screen name="market" />
        </Stack>
      </SessionProvider>
    </LocaleProvider>
  );
}
