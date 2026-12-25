// The provider's session, kept in secure storage (secure-store.ts) and nowhere else.
//
// What is stored is only what the next app start needs: the refresh token, its expiry and the
// IDs it belongs to. The access token from `SessionTokens` is never written anywhere; it lives in
// memory for the app run (access-tokens.ts), which also rotates the refresh token on every
// refresh (POST /api/v1/auth/tokens/refresh, contracts/openapi/modules/identity.yaml).
//
// Sign-in (phone number and SMS code, src/app/sign-in) calls `saveTokens` with the
// `SessionTokens` of `verifySignInChallenge`, and every refresh saves the rotated ones. A
// development build can also start a DEVELOPMENT PLACEHOLDER session that holds no token, to look
// at the signed-in shell without an SMS. A release build can neither create nor load one
// (`isDevelopment` is `__DEV__`, false in every release build).
//
// Writes and `clear()` run one at a time, in order. A refresh that saves its rotated token while
// sign-out runs therefore either lands before the wipe's `clear()` (which removes it) or finds,
// through its `stillCurrent` guard, that its session has ended and writes nothing: a signed-out
// session is never written back.
import type { Schema } from '@home-service/api-client';

import type { SecureKeyValueStore } from './secure-store';

export const SESSION_KEY = 'provider-session-v1';

export type SessionTokens = Schema<'SessionTokens'>;

/** A signed-in provider, as stored between app starts. */
export interface ProviderSession {
  readonly kind: 'provider';
  /** Opaque and single-use: replaced by the one from every refresh. Never logged or cached. */
  readonly refreshToken: string;
  /** ISO 8601 instant. A session whose refresh token has expired is not loaded. */
  readonly refreshTokenExpiresAt: string;
  readonly sessionId: string;
  readonly accountId: string;
}

export interface DevelopmentPlaceholderSession {
  readonly kind: 'development-placeholder';
  /** ISO 8601 instant. */
  readonly startedAt: string;
}

export type Session = ProviderSession | DevelopmentPlaceholderSession;

export class PlaceholderSignInUnavailableError extends Error {
  constructor() {
    super('The development placeholder sign-in is not available in a release build (P1.K1 added real sign-in).');
    this.name = 'PlaceholderSignInUnavailableError';
  }
}

/** The tokens are not a provider's: this app signs in providers only. */
export class NotAProviderSessionError extends Error {
  constructor() {
    super('The session is not a provider session.');
    this.name = 'NotAProviderSessionError';
  }
}

function isNonEmptyString(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0;
}

function parseSession(raw: string | null, isDevelopment: boolean, now: Date): Session | null {
  if (raw === null) {
    return null;
  }
  let value: unknown;
  try {
    value = JSON.parse(raw);
  } catch {
    return null; // Unreadable: treated as signed out.
  }
  if (typeof value !== 'object' || value === null) {
    return null;
  }
  const candidate = value as Record<string, unknown>;
  if (candidate.kind === 'provider') {
    const { refreshToken, refreshTokenExpiresAt, sessionId, accountId } = candidate;
    const expiresAt = isNonEmptyString(refreshTokenExpiresAt) ? Date.parse(refreshTokenExpiresAt) : NaN;
    if (
      isNonEmptyString(refreshToken) &&
      isNonEmptyString(refreshTokenExpiresAt) &&
      isNonEmptyString(sessionId) &&
      isNonEmptyString(accountId) &&
      Number.isFinite(expiresAt) &&
      expiresAt > now.getTime()
    ) {
      return { kind: 'provider', refreshToken, refreshTokenExpiresAt, sessionId, accountId };
    }
    return null;
  }
  if (candidate.kind === 'development-placeholder' && isDevelopment && isNonEmptyString(candidate.startedAt)) {
    return { kind: 'development-placeholder', startedAt: candidate.startedAt };
  }
  return null;
}

/** `saveTokens` was told its session has ended (signed out meanwhile): nothing was written. */
export class SessionEndedError extends Error {
  constructor() {
    super('The session ended before its tokens could be saved.');
    this.name = 'SessionEndedError';
  }
}

export class SessionStore {
  private queue: Promise<unknown> = Promise.resolve();

  constructor(
    private readonly secureStore: SecureKeyValueStore,
    private readonly isDevelopment: boolean,
    private readonly now: () => Date,
  ) {}

  /** Whether this build offers the placeholder sign-in at all. */
  get placeholderSignInAvailable(): boolean {
    return this.isDevelopment;
  }

  /**
   * The stored session, or null. Anything unusable (unreadable, an expired refresh token, a
   * placeholder that reached a release build) is deleted. Rejects when secure storage cannot be
   * read; the caller then starts signed out.
   */
  async load(): Promise<Session | null> {
    const raw = await this.secureStore.get(SESSION_KEY);
    const session = parseSession(raw, this.isDevelopment, this.now());
    if (session === null && raw !== null) {
      await this.secureStore.delete(SESSION_KEY);
    }
    return session;
  }

  /**
   * Stores the refresh part of a sign-in or refresh answer, replacing what was stored. The
   * access token is deliberately left out. Callers must have run the pending sign-out wipe first
   * (session-context.tsx does), so nothing of a previous session is readable in this one.
   */
  async saveTokens(tokens: SessionTokens, options: { readonly stillCurrent?: () => boolean } = {}): Promise<ProviderSession> {
    const session = providerSessionOf(tokens);
    return this.exclusive(async () => {
      // Checked inside the queue, right before the write: a sign-out queued its clear() first.
      if (options.stillCurrent !== undefined && !options.stillCurrent()) {
        throw new SessionEndedError();
      }
      await this.secureStore.set(SESSION_KEY, JSON.stringify(session));
      return session;
    });
  }

  async startDevelopmentPlaceholder(): Promise<Session> {
    if (!this.isDevelopment) {
      throw new PlaceholderSignInUnavailableError();
    }
    const session: Session = { kind: 'development-placeholder', startedAt: this.now().toISOString() };
    return this.exclusive(async () => {
      await this.secureStore.set(SESSION_KEY, JSON.stringify(session));
      return session;
    });
  }

  async clear(): Promise<void> {
    await this.exclusive(() => this.secureStore.delete(SESSION_KEY));
  }

  /** Runs `work` after every write or clear queued before it. */
  private exclusive<T>(work: () => Promise<T>): Promise<T> {
    const run = this.queue.then(work, work);
    this.queue = run.catch(() => undefined);
    return run;
  }
}

/**
 * The stored form of a sign-in or refresh answer. Throws `NotAProviderSessionError` for another
 * account type: this app signs in providers only.
 */
export function providerSessionOf(tokens: SessionTokens): ProviderSession {
  if (tokens.accountType !== 'PROVIDER') {
    throw new NotAProviderSessionError();
  }
  return {
    kind: 'provider',
    refreshToken: tokens.refreshToken,
    refreshTokenExpiresAt: tokens.refreshTokenExpiresAt,
    sessionId: tokens.sessionId,
    accountId: tokens.accountId,
  };
}
