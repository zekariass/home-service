// The app's language and the profile's (customer.yaml: the profile's `language` is the default
// for the app, the website and every message). After sign-in:
// - a customer without a stored profile (`lockVersion` 0) keeps the language they chose on this
//   phone, and it is saved as theirs, so SMS and notices come in it;
// - an existing customer's profile language is adopted by the app, when the app has it.
// Best effort: offline or failing, nothing changes and nothing is reported.
import { isLocale, type Locale } from '@home-service/i18n/mobile';

import type { AuthorizedApi } from '@/session/authorized-api';

import { fetchProfile, updateProfile } from './customer-account';

export async function syncLanguageAfterSignIn(api: AuthorizedApi, locale: Locale, setLocale: (locale: Locale) => void): Promise<void> {
  try {
    const profile = await fetchProfile(api);
    if (profile.language === locale) {
      return;
    }
    if (profile.lockVersion === 0) {
      await updateProfile(api, { lockVersion: 0, language: locale });
    } else if (isLocale(profile.language)) {
      setLocale(profile.language);
    }
  } catch {
    // Kept as it is; the settings screen changes either.
  }
}
