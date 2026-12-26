// Root layout: loads the fonts, the device preferences and the session while the splash screen
// shows, then the navigation shell (Figma Handoff, "Navigation map": bottom tabs Home, Bookings,
// Payments, Support, Profile; the booking flow is a stack above them).
//
// - First launch: the welcome screen (language and city) until "Get started".
// - Then the tabs, signed in or not: the catalogue is public, so a customer can look around
//   before signing in. Tabs that need an account show the signed-out state with "Sign in".
// - `sign-in` is for signed-out customers only; `account` and `(customer)` (orders, visits,
//   invoices, receipts) for signed-in customers only (a sign-out or a refused session closes
//   them); `city` is open to everyone.
import { color } from '@home-service/design-tokens';
import { useFonts } from 'expo-font';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useState } from 'react';

import { LocaleProvider } from '@/i18n/locale';
import { DEFAULT_PREFERENCES, loadPreferences, saveLocale, type DevicePreferences } from '@/preferences/preferences';
import { ServicesProvider, useServices, type AppServices } from '@/services/app-services';
import { createDeviceServices } from '@/services/device-services';
import { ShellPreferencesProvider, useShellPreferences } from '@/shell/shell-preferences';
import { SessionProvider, bindSession, loadSessionAtStart, sessionOf, useSession, type SessionCheck } from '@/session/session-context';
import { FontsLoadedContext } from '@/ui/app-text';
import { appFonts } from '@/ui/fonts';

void SplashScreen.preventAutoHideAsync();

interface Boot {
  readonly preferences: DevicePreferences;
  readonly session: SessionCheck;
}

export default function RootLayout() {
  const [services] = useState<AppServices>(createDeviceServices);
  const [fontsLoaded, fontError] = useFonts(appFonts);
  const [boot, setBoot] = useState<Boot | null>(null);

  useEffect(() => {
    // The first-run check and an unfinished sign-out wipe run first, before the session loads
    // and before any screen can read the cache. Either failing means no session (fail closed).
    // The cache (its account) and the tokens are bound to the session before the first screen can read it.
    void Promise.all([loadPreferences(services.preferences), loadSessionAtStart(services)]).then(
      ([preferences, session]) => {
        bindSession(services, sessionOf(session));
        setBoot({ preferences, session });
      },
      () => setBoot({ preferences: DEFAULT_PREFERENCES, session: { status: 'unavailable' } }),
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
        <ShellPreferencesProvider initialWelcomeDone={boot.preferences.welcomeDone} initialCityId={boot.preferences.cityId}>
          <Shell boot={boot} />
        </ShellPreferencesProvider>
      </FontsLoadedContext>
    </ServicesProvider>
  );
}

function Shell({ boot }: { readonly boot: Boot }) {
  const { preferences } = useServices();
  const [locale, setLocaleState] = useState(boot.preferences.locale);
  const setLocale = useCallback(
    (next: typeof locale) => {
      setLocaleState(next);
      void saveLocale(preferences, next).catch(() => undefined);
    },
    [preferences],
  );

  return (
    <LocaleProvider locale={locale} setLocale={setLocale}>
      <SessionProvider initial={boot.session}>
        {/* Light mode only: the design defines no dark mode (design-tokens README, Known gaps). */}
        <StatusBar style="dark" />
        <Navigator />
      </SessionProvider>
    </LocaleProvider>
  );
}

function Navigator() {
  const { welcomeDone } = useShellPreferences();
  const { session } = useSession();
  const signedIn = session !== null;
  // The account screens need a customer session; the development placeholder has no account.
  const customer = session?.kind === 'customer';
  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
      <Stack.Protected guard={welcomeDone} redirectTo="welcome">
        <Stack.Screen name="(tabs)" />
      </Stack.Protected>
      <Stack.Protected guard={!welcomeDone} redirectTo="(tabs)">
        <Stack.Screen name="welcome" />
      </Stack.Protected>
      <Stack.Protected guard={!signedIn} redirectTo="(tabs)">
        <Stack.Screen name="sign-in" />
      </Stack.Protected>
      <Stack.Protected guard={customer} redirectTo="(tabs)">
        <Stack.Screen name="account" />
        <Stack.Screen name="(customer)" />
      </Stack.Protected>
      <Stack.Screen name="city" />
    </Stack>
  );
}
