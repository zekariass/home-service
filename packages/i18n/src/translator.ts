import './plural-rules';

import { IntlMessageFormat } from 'intl-messageformat';

import { catalogs, locales, type CatalogShape } from './catalog';

export { locales };

export type Locale = (typeof locales)[number];

/** A feature namespace: one message file per language, for example `en/common.json`. */
export type Namespace = keyof CatalogShape;

/** A message key in a namespace. English defines the keys; every language has all of them. */
export type MessageKey<N extends Namespace> = keyof CatalogShape[N] & string;

/** Values for a message's ICU arguments, for example `{ count: 3 }` for a plural. */
export type MessageValues = Readonly<Record<string, string | number | boolean | Date | null | undefined>>;

/** Formats the messages of one namespace in one language. */
export interface Translator<N extends Namespace> {
  (key: MessageKey<N>, values?: MessageValues): string;
  readonly locale: Locale;
  readonly namespace: N;
}

export function isLocale(value: unknown): value is Locale {
  return typeof value === 'string' && (locales as readonly string[]).includes(value);
}

const formatters = new Map<string, IntlMessageFormat>();

function formatterFor(locale: Locale, namespace: Namespace, key: string): IntlMessageFormat {
  const id = `${locale}\u0000${namespace}\u0000${key}`;
  let formatter = formatters.get(id);
  if (formatter === undefined) {
    const messages: Readonly<Record<string, string>> = catalogs[locale][namespace];
    const message = messages[key];
    if (message === undefined) {
      // Only reachable when a caller bypasses the types; the catalogue check rules out
      // a key that English has and another language lacks.
      throw new Error(`Unknown message "${namespace}:${key}" for locale "${locale}"`);
    }
    // ignoreTag: messages are plain text; "<" and ">" are literal characters, never markup.
    formatter = new IntlMessageFormat(message, locale, undefined, { ignoreTag: true });
    formatters.set(id, formatter);
  }
  return formatter;
}

/**
 * Returns a translator for one namespace in one language.
 *
 * ```ts
 * const t = createTranslator('am', 'common');
 * t('welcome');                 // "እንኳን ደህና መጡ"
 * t('visitCount', { count: 3 }); // ICU plural, using the language's plural rules
 * ```
 */
export function createTranslator<N extends Namespace>(locale: Locale, namespace: N): Translator<N> {
  const translate = (key: MessageKey<N>, values?: MessageValues): string =>
    String(formatterFor(locale, namespace, key).format(values));
  return Object.assign(translate, { locale, namespace });
}
