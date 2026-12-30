// The app's services, provided through React context so screens never construct them and
// tests can swap in memory versions (see src/test/test-services.ts).
import { createContext, useContext, type ReactNode } from 'react';

import type { ApiClient } from '@/api/client';
import type { OfflineCache } from '@/cache/offline-cache';
import type { ApiConfigResult } from '@/config/api-config';
import type { DeviceLocation } from '@/location/device-location';
import type { PaymentBrowser } from '@/payments/browser';
import type { PreferenceStore } from '@/preferences/preferences';
import type { AccessTokens } from '@/session/access-tokens';
import type { AuthorizedApi } from '@/session/authorized-api';
import type { DeviceIdentity } from '@/session/device-id';
import type { Installation } from '@/session/installation';
import type { SessionStore } from '@/session/session-store';
import type { SessionWipe } from '@/session/session-wipe';

export interface AppServices {
  /** Null when the build has no usable API address; `apiConfig` says why. */
  readonly api: ApiClient | null;
  readonly apiConfig: ApiConfigResult;
  readonly cache: OfflineCache;
  readonly sessions: SessionStore;
  readonly preferences: PreferenceStore;
  /** What sign-out removes; retried at start-up when it could not finish. */
  readonly sessionWipe: SessionWipe;
  /** The first-run marker. Not the `deviceId`: see `device`. */
  readonly installation: Installation;
  /** The `deviceId` of sign-in and refresh, kept in secure storage only (device-id.ts). */
  readonly device: DeviceIdentity;
  /** The signed-in customer's access token (memory only) and the refresh-token rotation. */
  readonly accessTokens: AccessTokens;
  /** Requests as the signed-in customer. Null when the build has no usable API address. */
  readonly authorizedApi: AuthorizedApi | null;
  /** `__DEV__`: a development build. Release builds show no developer detail and no placeholder sign-in. */
  /** The phone's position, for the address pin. */
  readonly location: DeviceLocation;
  /** The in-app browser for a gateway's hosted payment page (src/payments/browser.ts). */
  readonly browser: PaymentBrowser;
  /** A new random UUID, for example an Idempotency-Key. */
  readonly newId: () => string;
  readonly isDevelopment: boolean;
  readonly now: () => Date;
}

const ServicesContext = createContext<AppServices | null>(null);

export function ServicesProvider({ services, children }: { readonly services: AppServices; readonly children: ReactNode }) {
  return <ServicesContext.Provider value={services}>{children}</ServicesContext.Provider>;
}

export function useServices(): AppServices {
  const services = useContext(ServicesContext);
  if (services === null) {
    throw new Error('useServices needs a ServicesProvider');
  }
  return services;
}

/** The market this build serves (EXPO_PUBLIC_MARKET), or undefined when it is not configured. */
export function useMarketCode(): string | undefined {
  const { apiConfig } = useServices();
  return apiConfig.ok ? apiConfig.config.market : undefined;
}
