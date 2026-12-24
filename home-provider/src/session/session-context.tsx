import { createContext, useCallback, useContext, useMemo, type ReactNode } from 'react';

import { useServices } from '@/services/app-services';

import type { Session } from './session-store';

interface SessionContextValue {
  readonly session: Session | null;
  /** Development builds only: starts the placeholder session (see session-store.ts). */
  readonly startPlaceholderSession: () => Promise<void>;
  /** Ends the session and wipes the offline cache with its key. The language stays. */
  readonly signOut: () => Promise<void>;
}

const SessionContext = createContext<SessionContextValue | null>(null);

export function SessionProvider({
  session,
  onSessionChange,
  children,
}: {
  readonly session: Session | null;
  readonly onSessionChange: (session: Session | null) => void;
  readonly children: ReactNode;
}) {
  const { sessions, cache } = useServices();

  const startPlaceholderSession = useCallback(async () => {
    onSessionChange(await sessions.startDevelopmentPlaceholder());
  }, [sessions, onSessionChange]);

  const signOut = useCallback(async () => {
    try {
      await sessions.clear();
      await cache.clear();
    } finally {
      onSessionChange(null);
    }
  }, [sessions, cache, onSessionChange]);

  const value = useMemo(
    () => ({ session, startPlaceholderSession, signOut }),
    [session, startPlaceholderSession, signOut],
  );
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionContextValue {
  const value = useContext(SessionContext);
  if (value === null) {
    throw new Error('useSession needs a SessionProvider');
  }
  return value;
}
