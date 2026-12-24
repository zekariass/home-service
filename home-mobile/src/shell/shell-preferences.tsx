// The device preferences the shell changes at run time: the chosen city and whether the
// welcome screen was completed. Saved to the preference store; a failed save keeps the choice
// for this app run. The language has its own context (src/i18n/locale.tsx).
import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';

import { saveCityId, saveWelcomeDone } from '@/preferences/preferences';
import { useServices } from '@/services/app-services';

interface ShellPreferencesValue {
  readonly welcomeDone: boolean;
  readonly completeWelcome: () => void;
  readonly cityId: string | null;
  readonly setCityId: (cityId: string) => void;
}

const ShellPreferencesContext = createContext<ShellPreferencesValue | null>(null);

export function ShellPreferencesProvider({
  initialWelcomeDone,
  initialCityId,
  children,
}: {
  readonly initialWelcomeDone: boolean;
  readonly initialCityId: string | null;
  readonly children: ReactNode;
}) {
  const { preferences } = useServices();
  const [welcomeDone, setWelcomeDone] = useState(initialWelcomeDone);
  const [cityId, setCityIdState] = useState(initialCityId);

  const completeWelcome = useCallback(() => {
    setWelcomeDone(true);
    void saveWelcomeDone(preferences).catch(() => undefined);
  }, [preferences]);

  const setCityId = useCallback(
    (next: string) => {
      setCityIdState(next);
      void saveCityId(preferences, next).catch(() => undefined);
    },
    [preferences],
  );

  const value = useMemo(() => ({ welcomeDone, completeWelcome, cityId, setCityId }), [welcomeDone, completeWelcome, cityId, setCityId]);
  return <ShellPreferencesContext.Provider value={value}>{children}</ShellPreferencesContext.Provider>;
}

export function useShellPreferences(): ShellPreferencesValue {
  const value = useContext(ShellPreferencesContext);
  if (value === null) {
    throw new Error('useShellPreferences needs a ShellPreferencesProvider');
  }
  return value;
}
