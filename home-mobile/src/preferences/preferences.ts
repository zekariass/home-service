// Device preferences that are not personal data and survive sign-out: the language, whether
// the welcome screen was completed, and the chosen city.
import { isLocale, type Locale } from '@home-service/i18n/mobile';

export interface PreferenceStore {
  get(key: string): Promise<string | null>;
  set(key: string, value: string): Promise<void>;
  delete(key: string): Promise<void>;
}

/**
 * OPEN-QUESTION: the default language of a new customer (https://github.com/zekariass/home-service/pull/65, "Open questions"). The design
 * does not settle it (the provider app starts in Amharic); until it is decided, this follows
 * the approved frame.
 *
 * The language before the customer picks one on the welcome screen. The approved frame
 * "Customer mobile / 01 Welcome / Language and market / Default" shows English selected, with
 * Amharic one tap away; the choice is the first thing the screen asks.
 */
export const DEFAULT_LOCALE: Locale = 'en';

const LOCALE_KEY = 'locale';
const WELCOME_DONE_KEY = 'welcome-done';
const CITY_KEY = 'city-id';

export interface DevicePreferences {
  readonly locale: Locale;
  /** The welcome screen (language and city) was completed once on this device. */
  readonly welcomeDone: boolean;
  /** The ID of the chosen city of the market, from GET /api/v1/markets/{code}/cities. */
  readonly cityId: string | null;
}

export const DEFAULT_PREFERENCES: DevicePreferences = { locale: DEFAULT_LOCALE, welcomeDone: false, cityId: null };

/** Reads every preference; a value that cannot be read falls back to its default. */
export async function loadPreferences(store: PreferenceStore): Promise<DevicePreferences> {
  const [locale, welcomeDone, cityId] = await Promise.allSettled([
    store.get(LOCALE_KEY),
    store.get(WELCOME_DONE_KEY),
    store.get(CITY_KEY),
  ]);
  const value = (result: PromiseSettledResult<string | null>) => (result.status === 'fulfilled' ? result.value : null);
  const storedLocale = value(locale);
  return {
    locale: isLocale(storedLocale) ? storedLocale : DEFAULT_LOCALE,
    welcomeDone: value(welcomeDone) === 'true',
    cityId: value(cityId),
  };
}

export function saveLocale(store: PreferenceStore, locale: Locale): Promise<void> {
  return store.set(LOCALE_KEY, locale);
}

export function saveWelcomeDone(store: PreferenceStore): Promise<void> {
  return store.set(WELCOME_DONE_KEY, 'true');
}

export function saveCityId(store: PreferenceStore, cityId: string): Promise<void> {
  return store.set(CITY_KEY, cityId);
}

export class MemoryPreferenceStore implements PreferenceStore {
  readonly values = new Map<string, string>();

  async get(key: string): Promise<string | null> {
    return this.values.get(key) ?? null;
  }

  async set(key: string, value: string): Promise<void> {
    this.values.set(key, value);
  }

  async delete(key: string): Promise<void> {
    this.values.delete(key);
  }
}
