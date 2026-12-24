// The market chip of the Welcome and Home frames: the chosen city and the market's currency,
// both from the API ("Addis Ababa · ETB"). Tapping it opens the city list.
import { useRouter } from 'expo-router';

import { useLocale, useT } from '@/i18n/locale';
import { cityName, useCities, useMarket } from '@/markets/reference-data';
import { MarketChip } from '@/ui/components';

import { useShellPreferences } from './shell-preferences';

export function CityChip({ fullWidth = false }: { readonly fullWidth?: boolean }) {
  const t = useT('mobileShell');
  const { locale } = useLocale();
  const router = useRouter();
  const { cityId } = useShellPreferences();
  const cities = useCities().state;
  const market = useMarket().state;

  const city = cities.status === 'ready' ? cities.data.items.find((item) => item.id === cityId) : undefined;
  const currency = market.status === 'ready' ? market.data.defaultCurrency.code : undefined;
  let label = t('city.choose');
  if (city !== undefined) {
    const name = cityName(city, locale);
    label = currency === undefined ? name : t('city.chipLabel', { city: name, currency });
  }
  return <MarketChip label={label} hint={t('city.chipHint')} onPress={() => router.push('/city')} fullWidth={fullWidth} />;
}
