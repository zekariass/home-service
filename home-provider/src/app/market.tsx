// "About this market": the active markets from GET /api/v1/markets, saved for offline use.
// Signed in or out. Loading, offline (saved copy), error and empty follow the States page.
import { color, radius, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useCallback } from 'react';
import { ActivityIndicator, View } from 'react-native';

import { ApiError } from '@/api/client';
import { ApiNotConfiguredError, useCachedResource } from '@/cache/cached-resource';
import { useLocale, useT } from '@/i18n/locale';
import { MARKETS_CACHE_KEY, fetchMarkets, formatInstant, marketsResource, type Market } from '@/markets/markets';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { OfflineBanner } from '@/shell/tab-placeholder';
import { AppText } from '@/ui/app-text';
import { BackAppBar, EmptyState, ErrorState } from '@/ui/components';
import { Screen } from '@/ui/screen';

const MARKET_NAME_KEYS = { ET: 'marketName.ET', UG: 'marketName.UG' } as const;
const CURRENCY_NAME_KEYS = { ETB: 'currencyName.ETB', UGX: 'currencyName.UGX' } as const;
const LANGUAGE_NAME_KEYS = { am: 'languageName.am', en: 'languageName.en' } as const;

function translated<K extends string>(keys: Readonly<Record<string, K>>, code: string, t: (key: K) => string, fallback: string) {
  const key = keys[code];
  return key === undefined ? fallback : t(key);
}

export default function MarketScreen() {
  const t = useT('providerShell');
  const common = useT('common');
  const { locale } = useLocale();
  const router = useRouter();
  const { api, apiConfig } = useServices();
  const network = useNetworkStatus();
  const fetch = useCallback(
    (signal: AbortSignal) => (api === null ? Promise.reject(new ApiNotConfiguredError()) : fetchMarkets(api, signal)),
    [api],
  );
  const { state, reload } = useCachedResource(marketsResource, MARKETS_CACHE_KEY, api === null ? null : fetch, network);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  let body;
  if (state.status === 'loading') {
    body = (
      <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', gap: space[12] }}>
        <ActivityIndicator color={color.icon.brand} />
        <AppText variant="bodyM" color={color.text.secondary}>
          {common('status.loading')}
        </AppText>
      </View>
    );
  } else if (state.status === 'error') {
    const notConfigured = state.error instanceof ApiNotConfiguredError || !apiConfig.ok;
    const reference = state.error instanceof ApiError ? state.error.correlationId : undefined;
    body = (
      <ErrorState
        title={t('error.title')}
        body={notConfigured ? t('error.notConfigured') : t('error.body')}
        retryLabel={common('actions.retry')}
        onRetry={notConfigured ? undefined : reload}
        reference={reference === undefined ? undefined : t('error.reference', { reference })}
      />
    );
  } else {
    const markets = state.data.items;
    const zone = (markets.find((market) => market.code === (apiConfig.ok ? apiConfig.config.market : undefined)) ?? markets[0])
      ?.timeZone;
    const updated = zone === undefined ? null : formatInstant(locale, state.storedAt, zone);
    body = (
      <>
        {state.fromCache && network === 'offline' && <OfflineBanner />}
        {updated !== null && (
          <AppText variant="bodyS" color={color.text.secondary} testID="market-updated">
            {t(state.fromCache ? 'market.savedCopy' : 'market.updatedAt', { date: updated.date, time: updated.time })}
          </AppText>
        )}
        {markets.length === 0 ? (
          <EmptyState icon="globe" title={t('market.empty.title')} body={t('market.empty.body')} />
        ) : (
          markets.map((market) => <MarketCard key={market.code} market={market} />)
        )}
      </>
    );
  }

  return <Screen appBar={<BackAppBar title={t('market.title')} backLabel={t('actions.back')} onBack={back} />}>{body}</Screen>;
}

function MarketCard({ market }: { readonly market: Market }) {
  const t = useT('providerShell');
  const languages = market.languages.map((language) => translated(LANGUAGE_NAME_KEYS, language.code, t, language.name));
  return (
    <View
      testID={`market-${market.code}`}
      style={{
        backgroundColor: color.bg.surface,
        borderWidth: 1,
        borderColor: color.border.default,
        borderRadius: radius.lg,
        padding: space[16],
        gap: space[4],
      }}>
      <AppText variant="titleS">{translated(MARKET_NAME_KEYS, market.code, t, market.name)}</AppText>
      <AppText variant="bodyS" color={color.text.secondary}>
        {t('market.currency', {
          name: translated(CURRENCY_NAME_KEYS, market.defaultCurrency.code, t, market.defaultCurrency.name),
          code: market.defaultCurrency.code,
        })}
      </AppText>
      <AppText variant="bodyS" color={color.text.secondary}>
        {t('market.languages', {
          names: languages.length === 0 ? '' : languages.reduceRight((rest, first) => t('market.languageList', { first, rest })),
        })}
      </AppText>
      <AppText variant="bodyS" color={color.text.secondary}>
        {t('market.timeZone', { zone: market.timeZone })}
      </AppText>
    </View>
  );
}
