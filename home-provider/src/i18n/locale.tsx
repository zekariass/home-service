// The UI language, Amharic first (Design §7.1), and translators for it from @home-service/i18n.
import { createTranslator, type Locale, type Namespace, type Translator } from '@home-service/i18n/provider';
import { createContext, useContext, useMemo, type ReactNode } from 'react';

interface LocaleContextValue {
  readonly locale: Locale;
  readonly setLocale: (locale: Locale) => void;
}

const LocaleContext = createContext<LocaleContextValue | null>(null);

export function LocaleProvider({
  locale,
  setLocale,
  children,
}: LocaleContextValue & { readonly children: ReactNode }) {
  const value = useMemo(() => ({ locale, setLocale }), [locale, setLocale]);
  return <LocaleContext.Provider value={value}>{children}</LocaleContext.Provider>;
}

export function useLocale(): LocaleContextValue {
  const value = useContext(LocaleContext);
  if (value === null) {
    throw new Error('useLocale needs a LocaleProvider');
  }
  return value;
}

/** A translator for one namespace in the current UI language. */
export function useT<N extends Namespace>(namespace: N): Translator<N> {
  const { locale } = useLocale();
  return useMemo(() => createTranslator(locale, namespace), [locale, namespace]);
}
