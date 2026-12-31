import './plural-rules';

import { IntlMessageFormat } from 'intl-messageformat';

import { locales, type Locale } from './generated/locales';

/** Values for a message's ICU arguments, for example `{ count: 3 }` for a plural. */
export type MessageValues = Readonly<Record<string, string | number | boolean | Date | null | undefined>>;

/** Formats the messages of namespace `N`, whose keys are `K`, in one language. */
export interface Translator<N extends string, K extends string> {
  (key: K, values?: MessageValues): string;
  readonly locale: Locale;
  readonly namespace: N;
}

/** One namespace in every language, as src/generated/messages/<namespace>.ts exports it. */
type NamespaceMessages = { readonly [L in Locale]: Readonly<Record<string, string>> };

export function isLocale(value: unknown): value is Locale {
  return typeof value === 'string' && (locales as readonly string[]).includes(value);
}

// One cache for every catalogue: a namespace has the same messages in each one.
const formatters = new Map<string, IntlMessageFormat>();

function formatterFor(messages: NamespaceMessages, locale: Locale, namespace: string, key: string): IntlMessageFormat {
  const id = `${locale}\u0000${namespace}\u0000${key}`;
  let formatter = formatters.get(id);
  if (formatter === undefined) {
    const message = messages[locale][key];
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
 * The `createTranslator` of a catalogue: the namespaces one app imports
 * (src/generated/catalogs/<app>.ts). Only those namespaces end up in the app's bundles.
 */
export function translatorFor<C extends { readonly [N in keyof C]: NamespaceMessages }>(namespaces: C) {
  return function createTranslator<N extends keyof C & string>(
    locale: Locale,
    namespace: N,
  ): Translator<N, keyof C[N]['en'] & string> {
    const messages: NamespaceMessages | undefined = namespaces[namespace];
    if (messages === undefined) {
      // Only reachable when a caller bypasses the types, for example with another app's namespace.
      throw new Error(`Unknown namespace "${namespace}" in this catalogue`);
    }
    const translate = (key: keyof C[N]['en'] & string, values?: MessageValues): string =>
      String(formatterFor(messages, locale, namespace, key).format(values));
    return Object.assign(translate, { locale, namespace });
  };
}
