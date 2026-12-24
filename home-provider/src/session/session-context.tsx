import { createContext, useCallback, useContext, useMemo, type ReactNode } from 'react';

import { useServices } from '@/services/app-services';

import type { Session } from './session-store';

interface SessionContextValue {
  readonly session: Session | null;
  /**
   * Development builds only: starts the placeholder session (see session-store.ts). Resolves
   * false, and starts nothing, while the previous session's wipe cannot finish.
   */
  readonly startPlaceholderSession: () => Promise<boolean>;
  /**
   * Ends the session and wipes the offline cache with its key (session-wipe.ts). The language
   * stays. Never rejects: a wipe that fails is retried at start-up and before the next session.
   */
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
  const { sessions, sessionWipe } = useServices();

  const startPlaceholderSession = useCallback(async () => {
    try {
      // Nothing of a previous session may be readable in the next one.
      if (!(await sessionWipe.completePending())) {
        return false;
      }
      onSessionChange(await sessions.startDevelopmentPlaceholder());
      return true;
    } catch {
      return false;
    }
  }, [sessions, sessionWipe, onSessionChange]);

  const signOut = useCallback(async () => {
    await sessionWipe.run();
    onSessionChange(null);
  }, [sessionWipe, onSessionChange]);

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
