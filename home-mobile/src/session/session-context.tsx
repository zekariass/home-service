import { createContext, useCallback, useContext, useMemo, type ReactNode } from 'react';

import { useServices, type AppServices } from '@/services/app-services';

import type { Session, SessionTokens } from './session-store';

/**
 * Whether a session may load or start now: the install is checked (installation.ts) and no
 * sign-out wipe is pending (session-wipe.ts). Both fail closed. Used at start-up and before every
 * new session, so nothing of a previous session is readable in the next one.
 */
export async function sessionsAllowed(services: Pick<AppServices, 'installation' | 'sessionWipe'>): Promise<boolean> {
  if ((await services.installation.ensure()) === null) {
    return false;
  }
  return services.sessionWipe.completePending();
}

/** Start-up: the stored session, or null when there is none or sessions are not allowed. Never rejects. */
export async function loadSessionAtStart(
  services: Pick<AppServices, 'installation' | 'sessionWipe' | 'sessions'>,
): Promise<Session | null> {
  try {
    return (await sessionsAllowed(services)) ? await services.sessions.load() : null;
  } catch {
    return null;
  }
}

interface SessionContextValue {
  readonly session: Session | null;
  /**
   * Stores a sign-in's tokens (P1.M1). Resolves false, and stores nothing, while the previous
   * session's wipe cannot finish or the install cannot be checked; the screen then says so.
   */
  readonly startSession: (tokens: SessionTokens) => Promise<boolean>;
  /** Development builds only: starts the placeholder session (see session-store.ts). Same result as `startSession`. */
  readonly startPlaceholderSession: () => Promise<boolean>;
  /**
   * Ends the session and wipes the offline cache with its key (session-wipe.ts). The language
   * and city stay. Never rejects: a wipe that fails is retried at start-up and before the next session.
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
  const services = useServices();
  const { sessions, sessionWipe } = services;

  const start = useCallback(
    async (create: () => Promise<Session>) => {
      try {
        if (!(await sessionsAllowed(services))) {
          return false;
        }
        onSessionChange(await create());
        return true;
      } catch {
        return false;
      }
    },
    [services, onSessionChange],
  );

  const startSession = useCallback((tokens: SessionTokens) => start(() => sessions.saveTokens(tokens)), [start, sessions]);
  const startPlaceholderSession = useCallback(() => start(() => sessions.startDevelopmentPlaceholder()), [start, sessions]);

  const signOut = useCallback(async () => {
    await sessionWipe.run();
    onSessionChange(null);
  }, [sessionWipe, onSessionChange]);

  const value = useMemo(
    () => ({ session, startSession, startPlaceholderSession, signOut }),
    [session, startSession, startPlaceholderSession, signOut],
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
