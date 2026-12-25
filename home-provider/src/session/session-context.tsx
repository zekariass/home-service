import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AppState } from 'react-native';

import { useServices, type AppServices } from '@/services/app-services';

import type { EndedSession } from './access-tokens';
import type { Session, SessionTokens } from './session-store';

/** A server sign-out may take this long; the device is signed out and wiped whatever it answers. */
export const SERVER_SIGN_OUT_TIMEOUT_MS = 10_000;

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
  return session?.kind === 'provider' ? session.accountId : null;
}

/**
 * Makes `session` the one everything works for, synchronously: the offline cache's account (so
 * personal data is sealed for it and never read for another) and the in-memory tokens. Used at
 * start-up before the first screen renders, and on every change of session.
 */
export function bindSession(
  services: Pick<AppServices, 'cache' | 'accessTokens'>,
  session: Session | null,
  access?: { readonly accessToken: string; readonly expiresIn: number },
): void {
  services.cache.setAccount(accountOf(session));
  services.accessTokens.begin(session, access);
}

/**
 * Ends the session on the server too (identity.yaml, `signOut`), best effort: the device is
 * already signed out and wiped whatever this answers, and it never blocks the provider. Without a
 * valid access token, the ended session's refresh token is exchanged for one, held only here.
 */
async function signOutOnServer(services: Pick<AppServices, 'api' | 'accessTokens'>, ended: EndedSession | null): Promise<void> {
  if (ended === null || services.api === null) {
    return;
  }
  const token = ended.accessToken ?? (await services.accessTokens.accessTokenForSignOut(ended.session));
  if (token === null) {
    return;
  }
  try {
    await services.api.request('DELETE', '/api/v1/auth/sessions/current', { accessToken: token, timeoutMs: SERVER_SIGN_OUT_TIMEOUT_MS });
  } catch {
    // Offline or refused: the session ends on its own when its refresh token expires, and that
    // token is gone from this device.
  }
}

/** Why the last session ended without the provider signing out: the server refused it. */
export type SessionEndReason = 'refused';

interface SessionContextValue {
  readonly session: Session | null;
  /** True while sign-out's wipe runs: the session is already gone, the device not yet clean. */
  readonly signingOut: boolean;
  /**
   * Set when the server refused the session (a reused or revoked refresh token): the app was
   * signed out and wiped, and says so. Cleared by the next sign-in.
   */
  readonly endReason: SessionEndReason | null;
  /**
   * Stores a sign-in's tokens: the refresh token in secure storage, the access token in memory.
   * Resolves false, and stores nothing, while the previous session's wipe cannot finish or the
   * install cannot be checked; the screen then says so.
   */
  readonly startSession: (tokens: SessionTokens) => Promise<boolean>;
  /** Development builds only: starts the placeholder session (see session-store.ts). Same result as `startSession`. */
  readonly startPlaceholderSession: () => Promise<boolean>;
  /**
   * Ends the session and wipes the offline cache with its key (session-wipe.ts). The session
   * and the access token held in memory are dropped at once, before the wipe starts; the
   * language and city stay. The server is told too, best effort. Never rejects: a wipe that
   * fails is retried at start-up and before the next session, and the cache stays locked until
   * then.
   */
  readonly signOut: () => Promise<void>;
}

const SessionContext = createContext<SessionContextValue | null>(null);

/**
 * Holds the session. `initial` is the start-up check; the caller has already bound it
 * (`bindSession`) before the first screen renders.
 */
export function SessionProvider({ initial, children }: { readonly initial: SessionCheck; readonly children: ReactNode }) {
  const services = useServices();
  const { sessions, sessionWipe, accessTokens } = services;
  const [session, setSessionState] = useState<Session | null>(() => sessionOf(initial));
  const [signingOut, setSigningOut] = useState(false);
  const [endReason, setEndReason] = useState<SessionEndReason | null>(null);
  /** True while the stored session could not be checked: re-checked when the app becomes active. */
  const unchecked = useRef(initial.status === 'unavailable');

  // The cache and the tokens are bound to the new session synchronously, before any screen of it renders.
  const setSession = useCallback(
    (next: Session | null, access?: { readonly accessToken: string; readonly expiresIn: number }) => {
      bindSession(services, next, access);
      setSessionState(next);
    },
    [services],
  );

  /** Drops the session at once, then wipes the device (the one wipe, session-wipe.ts). */
  const endAndWipe = useCallback(async () => {
    unchecked.current = false;
    setSession(null);
    setSigningOut(true);
    try {
      await sessionWipe.run();
    } finally {
      setSigningOut(false);
    }
  }, [sessionWipe, setSession]);

  // The server refused the refresh token (reused, revoked, another device): forced sign-out.
  useEffect(
    () =>
      accessTokens.onRefused(() => {
        setEndReason('refused');
        void endAndWipe();
      }),
    [accessTokens, endAndWipe],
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
          // Signed in or out by the provider meanwhile: their choice wins.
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
    async (create: () => Promise<Session>, access?: { readonly accessToken: string; readonly expiresIn: number }) => {
      try {
        if (!(await sessionsAllowed(services))) {
          return false;
        }
        const created = await create();
        unchecked.current = false;
        setEndReason(null);
        setSession(created, access);
        return true;
      } catch {
        return false;
      }
    },
    [services, setSession],
  );

  const startSession = useCallback(
    (tokens: SessionTokens) => start(() => sessions.saveTokens(tokens), { accessToken: tokens.accessToken, expiresIn: tokens.expiresIn }),
    [start, sessions],
  );
  const startPlaceholderSession = useCallback(() => start(() => sessions.startDevelopmentPlaceholder()), [start, sessions]);

  const signOut = useCallback(async () => {
    // First, synchronously: nothing of this session is used from here on, whatever the wipe and
    // the server do. Its tokens go only to the server sign-out, which runs on its own.
    const ended = accessTokens.end();
    void signOutOnServer(services, ended);
    await endAndWipe();
  }, [accessTokens, services, endAndWipe]);

  const value = useMemo(
    () => ({ session, signingOut, endReason, startSession, startPlaceholderSession, signOut }),
    [session, signingOut, endReason, startSession, startPlaceholderSession, signOut],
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
