// "Your city": the market's active cities from GET /api/v1/markets/{code}/cities, saved for
// offline use. Loading, offline (saved copy), error and empty follow the States page.
import { space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { View } from 'react-native';

import { useLocale, useT } from '@/i18n/locale';
import { cityName, useCities } from '@/markets/reference-data';
import { useShellPreferences } from '@/shell/shell-preferences';
import { CenteredEmpty, LoadError, OfflineNotice } from '@/shell/states';
import { BackAppBar, OptionCard, Skeleton } from '@/ui/components';
import { componentSize } from '@/ui/metrics';
import { Screen } from '@/ui/screen';

export default function CityScreen() {
  const t = useT('mobileShell');
  const { locale } = useLocale();
  const router = useRouter();
  const { cityId, setCityId } = useShellPreferences();
  const { state, reload } = useCities();
  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  let body;
  if (state.status === 'loading') {
    body = (
      <View testID="loading-skeleton" style={{ gap: space[8] }}>
        <Skeleton height={componentSize.optionIconTile + 2 * space[16]} />
        <Skeleton height={componentSize.optionIconTile + 2 * space[16]} />
      </View>
    );
  } else if (state.status === 'error') {
    body = <LoadError error={state.error} onRetry={reload} />;
  } else if (state.data.items.length === 0) {
    body = <CenteredEmpty icon="globe" titleKey="city.empty.title" bodyKey="city.empty.body" />;
  } else {
    body = (
      <View accessibilityRole="radiogroup" style={{ gap: space[8] }}>
        {state.data.items.map((city) => (
          <OptionCard
            key={city.id}
            icon="pin"
            title={cityName(city, locale)}
            selected={city.id === cityId}
            onPress={() => {
              setCityId(city.id);
              back();
            }}
            testID={`city-${city.id}`}
          />
        ))}
      </View>
    );
  }

  return (
    <Screen appBar={<BackAppBar title={t('city.title')} backLabel={t('actions.back')} onBack={back} />}>
      <OfflineNotice />
      {body}
    </Screen>
  );
}
