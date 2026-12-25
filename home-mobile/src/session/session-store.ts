// The customer's session, kept in secure storage (secure-store.ts) and nowhere else.
//
// What is stored is only what the next app start needs: the refresh token, its expiry and the
// IDs it belongs to. The access token from `SessionTokens` is never written anywhere; it lives in
// memory for the app run (P1.M1 adds that, with the refresh and rotation of
// POST /api/v1/auth/tokens/refresh, contracts/openapi/modules/identity.yaml).
//
// Real sign-in (phone number and SMS code) is task P1.M1; it calls `saveTokens` with the
// `SessionTokens` of `verifySignInChallenge`. Until then a development build can start a
// DEVELOPMENT PLACEHOLDER session that holds no token. A release build can neither create nor
// load one (`isDevelopment` is `__DEV__`, false in every release build).
import type { Schema } from '@home-service/api-client';

import type { SecureKeyValueStore } from './secure-store';

export const SESSION_KEY = 'customer-session-v1';

export type SessionTokens = Schema<'SessionTokens'>;

/** A signed-in customer, as stored between app starts. */
export interface CustomerSession {
  readonly kind: 'customer';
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

export type Session = CustomerSession | DevelopmentPlaceholderSession;

export class PlaceholderSignInUnavailableError extends Error {
  constructor() {
    super('The development placeholder sign-in is not available in a release build (P1.M1 adds real sign-in).');
    this.name = 'PlaceholderSignInUnavailableError';
  }
}

/** The tokens are not a customer's: this app signs in customers only. */
export class NotACustomerSessionError extends Error {
  constructor() {
    super('The session is not a customer session.');
    this.name = 'NotACustomerSessionError';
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
  if (candidate.kind === 'customer') {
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
      return { kind: 'customer', refreshToken, refreshTokenExpiresAt, sessionId, accountId };
    }
    return null;
  }
  if (candidate.kind === 'development-placeholder' && isDevelopment && isNonEmptyString(candidate.startedAt)) {
    return { kind: 'development-placeholder', startedAt: candidate.startedAt };
  }
  return null;
}

export class SessionStore {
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
  async saveTokens(tokens: SessionTokens): Promise<CustomerSession> {
    if (tokens.accountType !== 'CUSTOMER') {
      throw new NotACustomerSessionError();
    }
    const session: CustomerSession = {
      kind: 'customer',
      refreshToken: tokens.refreshToken,
      refreshTokenExpiresAt: tokens.refreshTokenExpiresAt,
      sessionId: tokens.sessionId,
      accountId: tokens.accountId,
    };
    await this.secureStore.set(SESSION_KEY, JSON.stringify(session));
    return session;
  }

  async startDevelopmentPlaceholder(): Promise<Session> {
    if (!this.isDevelopment) {
      throw new PlaceholderSignInUnavailableError();
    }
    const session: Session = { kind: 'development-placeholder', startedAt: this.now().toISOString() };
    await this.secureStore.set(SESSION_KEY, JSON.stringify(session));
    return session;
  }

  async clear(): Promise<void> {
    await this.secureStore.delete(SESSION_KEY);
  }
}
