import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AppState } from 'react-native';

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

/**
 * What the stored-session check found. `unavailable`: it could not be checked (secure storage or
 * the database failed; on iOS, for example, an app started in the background while the phone is
 * locked cannot read the Keychain). No session is used then (fail closed), and the check runs
 * again when the app becomes active.
 */
export type SessionCheck =
  | { readonly status: 'signed-in'; readonly session: Session }
  | { readonly status: 'signed-out' }
  | { readonly status: 'unavailable' };

/** Checks for a stored session that may be used: at start-up, and again when the app becomes active. Never rejects. */
export async function loadSessionAtStart(
  services: Pick<AppServices, 'installation' | 'sessionWipe' | 'sessions'>,
): Promise<SessionCheck> {
  try {
    if (!(await sessionsAllowed(services))) {
      return { status: 'unavailable' };
    }
    const session = await services.sessions.load();
    return session === null ? { status: 'signed-out' } : { status: 'signed-in', session };
  } catch {
    return { status: 'unavailable' };
  }
}

/** The session a check found, or null. */
export function sessionOf(check: SessionCheck): Session | null {
  return check.status === 'signed-in' ? check.session : null;
}

/** The account personal cache entries are bound to (offline-cache.ts). The placeholder has none. */
export function accountOf(session: Session | null): string | null {
  return session?.kind === 'customer' ? session.accountId : null;
}

interface SessionContextValue {
  readonly session: Session | null;
  /** True while sign-out's wipe runs: the session is already gone, the device not yet clean. */
  readonly signingOut: boolean;
  /**
   * Stores a sign-in's tokens (P1.M1). Resolves false, and stores nothing, while the previous
   * session's wipe cannot finish or the install cannot be checked; the screen then says so.
   */
  readonly startSession: (tokens: SessionTokens) => Promise<boolean>;
  /** Development builds only: starts the placeholder session (see session-store.ts). Same result as `startSession`. */
  readonly startPlaceholderSession: () => Promise<boolean>;
  /**
   * Ends the session and wipes the offline cache with its key (session-wipe.ts). The session
   * (and, from P1.M1, the access token held in memory) is dropped at once, before the wipe
   * starts; the language and city stay. Never rejects: a wipe that fails is retried at start-up
   * and before the next session, and the cache stays locked until then.
   */
  readonly signOut: () => Promise<void>;
}

const SessionContext = createContext<SessionContextValue | null>(null);

/**
 * Holds the session. `initial` is the start-up check; the caller has already bound the cache to
 * its account (`cache.setAccount(accountOf(...))`) before the first screen renders.
 */
export function SessionProvider({ initial, children }: { readonly initial: SessionCheck; readonly children: ReactNode }) {
  const services = useServices();
  const { sessions, sessionWipe, cache } = services;
  const [session, setSessionState] = useState<Session | null>(() => sessionOf(initial));
  const [signingOut, setSigningOut] = useState(false);
  /** True while the stored session could not be checked: re-checked when the app becomes active. */
  const unchecked = useRef(initial.status === 'unavailable');

  // The cache is bound to the new account synchronously, before any screen of it renders.
  const setSession = useCallback(
    (next: Session | null) => {
      cache.setAccount(accountOf(next));
      setSessionState(next);
    },
    [cache],
  );

  useEffect(() => {
    let checking = false;
    const subscription = AppState.addEventListener('change', (state) => {
      if (state !== 'active' || !unchecked.current || checking) {
        return;
      }
      checking = true;
      void loadSessionAtStart(services)
        .then((check) => {
          // Signed in or out by the customer meanwhile: their choice wins.
          if (!unchecked.current || check.status === 'unavailable') {
            return;
          }
          unchecked.current = false;
          if (check.status === 'signed-in') {
            setSession(check.session);
          }
        })
        .finally(() => {
          checking = false;
        });
    });
    return () => subscription.remove();
  }, [services, setSession]);

  const start = useCallback(
    async (create: () => Promise<Session>) => {
      try {
        if (!(await sessionsAllowed(services))) {
          return false;
        }
        const created = await create();
        unchecked.current = false;
        setSession(created);
        return true;
      } catch {
        return false;
      }
    },
    [services, setSession],
  );

  const startSession = useCallback((tokens: SessionTokens) => start(() => sessions.saveTokens(tokens)), [start, sessions]);
  const startPlaceholderSession = useCallback(() => start(() => sessions.startDevelopmentPlaceholder()), [start, sessions]);

  const signOut = useCallback(async () => {
    // First, synchronously: nothing of this session is used from here on, whatever the wipe does.
    unchecked.current = false;
    setSession(null);
    setSigningOut(true);
    try {
      await sessionWipe.run();
    } finally {
      setSigningOut(false);
    }
  }, [sessionWipe, setSession]);

  const value = useMemo(
    () => ({ session, signingOut, startSession, startPlaceholderSession, signOut }),
    [session, signingOut, startSession, startPlaceholderSession, signOut],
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
