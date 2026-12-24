// The provider's session. Real sign-in (phone number and SMS code, contracts/openapi/modules/
// identity.yaml) is task P1.K1. Until then the only session is a DEVELOPMENT PLACEHOLDER: it
// holds no token, the API does not know it, and a release build can neither create nor load
// one (`isDevelopment` is `__DEV__`, which is false in every release build).
//
// P1.K1 replaces `DevelopmentPlaceholderSession` with the access and refresh tokens from
// `verifySignInChallenge`, stored with the same `SecureKeyValueStore`.
import type { SecureKeyValueStore } from './secure-store';

export const SESSION_KEY = 'provider-session-v1';

export interface DevelopmentPlaceholderSession {
  readonly kind: 'development-placeholder';
  /** ISO 8601 instant. */
  readonly startedAt: string;
}

export type Session = DevelopmentPlaceholderSession;

export class PlaceholderSignInUnavailableError extends Error {
  constructor() {
    super('The development placeholder sign-in is not available in a release build (P1.K1 adds real sign-in).');
    this.name = 'PlaceholderSignInUnavailableError';
  }
}

function parseSession(raw: string | null, isDevelopment: boolean): Session | null {
  if (raw === null) {
    return null;
  }
  try {
    const value: unknown = JSON.parse(raw);
    if (
      isDevelopment &&
      typeof value === 'object' &&
      value !== null &&
      (value as Session).kind === 'development-placeholder' &&
      typeof (value as Session).startedAt === 'string'
    ) {
      return value as Session;
    }
  } catch {
    // Unreadable: treated as signed out.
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

  async load(): Promise<Session | null> {
    const session = parseSession(await this.secureStore.get(SESSION_KEY), this.isDevelopment);
    if (session === null) {
      // Anything unusable (for example a placeholder that reached a release build) is removed.
      await this.secureStore.delete(SESSION_KEY);
    }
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
