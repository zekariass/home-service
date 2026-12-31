// Device preferences that are not personal data and survive sign-out, such as the language.
import { isLocale, type Locale } from '@home-service/i18n/provider';

export interface PreferenceStore {
  get(key: string): Promise<string | null>;
  set(key: string, value: string): Promise<void>;
  delete(key: string): Promise<void>;
}

/** Amharic first (Design §7.1): the app starts in Amharic until the provider picks English. */
export const DEFAULT_LOCALE: Locale = 'am';

const LOCALE_KEY = 'locale';

export async function loadLocale(store: PreferenceStore): Promise<Locale> {
  try {
    const stored = await store.get(LOCALE_KEY);
    return isLocale(stored) ? stored : DEFAULT_LOCALE;
  } catch {
    return DEFAULT_LOCALE;
  }
}

export function saveLocale(store: PreferenceStore, locale: Locale): Promise<void> {
  return store.set(LOCALE_KEY, locale);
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
