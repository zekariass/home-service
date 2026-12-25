// The signed-in customer's tokens for this app run (Design §15.10; identity.yaml).
//
// - The ACCESS token is held here, in memory, and nowhere else: not in secure storage, the
//   offline cache, preferences or logs. A new app run starts without one and refreshes first.
// - The REFRESH token is single-use. Every refresh sends it with the device ID (device-id.ts),
//   and the answer's new refresh token REPLACES it in secure storage (session-store.ts). Reuse
//   of a used token, or a token sent from another device, revokes the whole session on the
//   server ("a stolen refresh token is refused after rotation").
// - Refreshes are SINGLE-FLIGHT: callers that need a token while one refresh runs wait for that
//   one. Two refreshes with the same token would look like reuse and revoke the session.
// - A refresh is sent ONCE, never retried (api/client.ts): a retry of a refresh whose answer was
//   lost would present the used token. It gets a longer timeout instead, for slow 3G.
// - A refused refresh (401, or 400 for a token the server cannot use) ends the session: the
//   listeners run the sign-out wipe (session-context.tsx, the same `SessionWipe.run()`), and the
//   app shows the signed-out state. A network failure or timeout does not end it at once: the
//   request fails like any offline request, and the session is kept UNTIL THE NEXT REFRESH. If
//   the server had rotated the token before its answer was lost, that next refresh presents the
//   used token, is refused, and the customer is signed out and signs in again (fail closed).
//   FOLLOW-UP (P1.M1, identity): a short grace window for re-presenting the token just used
//   would keep such sessions; the website (P1.W1) has the same trade-off.
// - Every change of session (`begin`, `end`) starts a new generation. A refresh that answers for
//   an earlier generation is discarded, and its tokens are neither kept nor saved.
import type { Schema } from '@home-service/api-client';

import { ApiError, type ApiClient } from '@/api/client';

import type { DeviceIdentity } from './device-id';
import { customerSessionOf, SessionEndedError, type CustomerSession, type Session, type SessionStore, type SessionTokens } from './session-store';

export type AccessTokenAnswer = Schema<'AccessToken'>;

/** An access token is refreshed this long before it expires, so it does not expire in flight. */
export const ACCESS_TOKEN_MARGIN_MS = 30_000;

/**
 * One attempt of a refresh may take this long. Longer than the 15 s of other requests, because a
 * refresh that times out after the server rotated the token loses the new one: the next refresh
 * then presents a used token, is refused, and signs the customer out. An engineering default,
 * not a product rule.
 */
export const REFRESH_TIMEOUT_MS = 30_000;

/** No customer session (signed out, the placeholder, or it ended meanwhile). */
export class NotSignedInError extends Error {
  constructor() {
    super('No customer session.');
    this.name = 'NotSignedInError';
  }
}

/** The server refused the session's refresh token: the session is over (and wiped). */
export class SessionRefusedError extends Error {
  constructor(cause?: unknown) {
    super('The session was refused.', { cause });
    this.name = 'SessionRefusedError';
  }
}

/** The device ID cannot be read now (secure storage unavailable): try again later. */
export class DeviceUnavailableError extends Error {
  constructor() {
    super('The device ID cannot be read now.');
    this.name = 'DeviceUnavailableError';
  }
}

interface HeldAccess {
  readonly token: string;
  /** Milliseconds since the epoch, from the injected clock. */
  readonly expiresAt: number;
}

interface Current {
  readonly session: CustomerSession;
  readonly access: HeldAccess | null;
}

/** What `end()` hands to the server sign-out: the ended session's tokens, never stored again. */
export interface EndedSession {
  readonly session: CustomerSession;
  readonly accessToken: string | null;
}

export type SessionRefusedListener = () => void;

export class AccessTokens {
  private current: Current | null = null;
  private generation = 0;
  private refreshing: { readonly generation: number; readonly result: Promise<string> } | null = null;
  private readonly listeners = new Set<SessionRefusedListener>();

  constructor(
    private readonly deps: {
      readonly api: ApiClient | null;
      readonly sessions: SessionStore;
      readonly device: DeviceIdentity;
      readonly now: () => Date;
    },
  ) {}

  /** The customer session the tokens are for, or null. */
  get session(): CustomerSession | null {
    return this.current?.session ?? null;
  }

  /**
   * Holds a session (at start-up, after sign-in, after the active-app re-check), with the access
   * token of the sign-in answer when there is one. Synchronous, like the cache's account binding.
   * Anything else (null, the placeholder) holds nothing.
   */
  begin(session: Session | null, access?: { readonly accessToken: string; readonly expiresIn: number }): void {
    this.generation += 1;
    this.refreshing = null;
    this.current =
      session?.kind === 'customer'
        ? { session, access: access === undefined ? null : this.held(access.accessToken, access.expiresIn) }
        : null;
  }

  /** Drops the session at once (sign-out). Returns its tokens for the server sign-out. */
  end(): EndedSession | null {
    const ended = this.current;
    this.generation += 1;
    this.refreshing = null;
    this.current = null;
    if (ended === null) {
      return null;
    }
    const valid = ended.access !== null && this.isFresh(ended.access);
    return { session: ended.session, accessToken: valid ? ended.access!.token : null };
  }

  /** Runs when a refresh is refused, before the caller's request fails. Returns the unsubscribe. */
  onRefused(listener: SessionRefusedListener): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /**
   * A valid access token: the one held, or a new one from a refresh (single-flight). Rejects
   * with `NotSignedInError` without a customer session or when it ends meanwhile,
   * `SessionRefusedError` when the server refused the session, `DeviceUnavailableError`, or the
   * refresh's `ApiError` (network or timeout) while the session stays, until the next refresh
   * (see the file comment).
   */
  async accessToken(): Promise<string> {
    const current = this.current;
    if (current === null) {
      throw new NotSignedInError();
    }
    if (current.access !== null && this.isFresh(current.access)) {
      return current.access.token;
    }
    return this.refresh();
  }

  /** The server refused this access token (401): the next `accessToken()` refreshes. */
  invalidate(token: string): void {
    const current = this.current;
    if (current?.access?.token === token) {
      this.current = { session: current.session, access: null };
    }
  }

  /**
   * The current session generation: it changes on every sign-in, sign-out and refusal. Read it
   * before a step-up starts and pass it to `replaceAccess`.
   */
  get generationNow(): number {
    return this.generation;
  }

  /**
   * Holds the access token of a step-up verification (identity.yaml, `verifyStepUpChallenge`),
   * only for the session the step-up was started in.
   */
  replaceAccess(answer: AccessTokenAnswer, generation: number): void {
    const current = this.current;
    if (current !== null && generation === this.generation) {
      this.current = { session: current.session, access: this.held(answer.accessToken, answer.expiresIn) };
    }
  }

  /**
   * Exchanges an ENDED session's refresh token for an access token, only to sign that session
   * out on the server. Nothing is held or saved, and refusals are not reported.
   */
  async accessTokenForSignOut(ended: CustomerSession): Promise<string | null> {
    const { api, device } = this.deps;
    const deviceId = await device.get();
    if (api === null || deviceId === null) {
      return null;
    }
    try {
      const tokens = await api.request<SessionTokens>('POST', '/api/v1/auth/tokens/refresh', {
        body: { refreshToken: ended.refreshToken, deviceId },
        timeoutMs: REFRESH_TIMEOUT_MS,
      });
      return tokens.accessToken;
    } catch {
      return null;
    }
  }

  private refresh(): Promise<string> {
    const generation = this.generation;
    if (this.refreshing !== null && this.refreshing.generation === generation) {
      return this.refreshing.result;
    }
    const result = this.runRefresh(generation);
    const entry = { generation, result };
    this.refreshing = entry;
    const clear = () => {
      if (this.refreshing === entry) {
        this.refreshing = null;
      }
    };
    result.then(clear, clear);
    return result;
  }

  private async runRefresh(generation: number): Promise<string> {
    const { api, sessions, device } = this.deps;
    const current = this.current;
    if (current === null) {
      throw new NotSignedInError();
    }
    if (api === null) {
      throw new NotSignedInError();
    }
    const deviceId = await device.get();
    if (deviceId === null) {
      throw new DeviceUnavailableError();
    }
    if (generation !== this.generation) {
      throw new NotSignedInError();
    }
    let tokens: SessionTokens;
    try {
      tokens = await api.request<SessionTokens>('POST', '/api/v1/auth/tokens/refresh', {
        body: { refreshToken: current.session.refreshToken, deviceId },
        timeoutMs: REFRESH_TIMEOUT_MS,
      });
    } catch (error) {
      if (generation !== this.generation) {
        throw new NotSignedInError();
      }
      if (error instanceof ApiError && error.kind === 'http' && (error.status === 401 || error.status === 400)) {
        this.refused(generation);
        throw new SessionRefusedError(error);
      }
      throw error;
    }
    if (generation !== this.generation) {
      throw new NotSignedInError(); // Signed out (or signed in again) meanwhile: discarded.
    }
    let next: CustomerSession;
    try {
      next = customerSessionOf(tokens);
    } catch (error) {
      this.refused(generation);
      throw new SessionRefusedError(error);
    }
    if (next.accountId !== current.session.accountId || next.sessionId !== current.session.sessionId) {
      // Not the session this token belonged to: nothing of it is kept.
      this.refused(generation);
      throw new SessionRefusedError();
    }
    // The used token is worthless from here on; only the new one may be kept.
    this.current = { session: next, access: this.held(tokens.accessToken, tokens.expiresIn) };
    try {
      await sessions.saveTokens(tokens, { stillCurrent: () => generation === this.generation });
    } catch (error) {
      if (error instanceof SessionEndedError || generation !== this.generation) {
        throw new NotSignedInError();
      }
      // Secure storage failed: the new token works for this run. After a restart the stored,
      // used token is refused and the customer signs in again (fail closed, never reused twice).
    }
    if (generation !== this.generation) {
      throw new NotSignedInError();
    }
    return tokens.accessToken;
  }

  private refused(generation: number): void {
    if (generation !== this.generation) {
      return;
    }
    this.generation += 1;
    this.refreshing = null;
    this.current = null;
    for (const listener of [...this.listeners]) {
      listener();
    }
  }

  private held(token: string, expiresInSeconds: number): HeldAccess {
    return { token, expiresAt: this.deps.now().getTime() + expiresInSeconds * 1_000 };
  }

  private isFresh(access: HeldAccess): boolean {
    return access.expiresAt - ACCESS_TOKEN_MARGIN_MS > this.deps.now().getTime();
  }
}
