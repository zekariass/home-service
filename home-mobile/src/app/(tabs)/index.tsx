// Home (Figma: "Customer mobile / 02 Home / New customer / Default", and its Amharic twin
// "Loc / Home · am · needs-review"): the welcome line with the market chip, the service
// categories of the market from the catalogue API, and "How it works".
//
// The service list is a placeholder for P1.M2: the tiles show the categories the API returns
// and do not open anything yet. The search field, the notifications bell (P1.M5) and the
// "Every provider is checked" card (its vetting text and link page) come with those tasks.
import { color, space } from '@home-service/design-tokens';
import { View } from 'react-native';

import { useLocale, useT } from '@/i18n/locale';
import { categoryName, useCategories, type Category } from '@/markets/reference-data';
import { CityChip } from '@/shell/city-chip';
import { CenteredEmpty, HomeSkeleton, LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { Card, CategoryTile, SectionHeader } from '@/ui/components';
import { Icon, type IconName } from '@/ui/icon';
import { Screen } from '@/ui/screen';

/**
 * The tile icon of a category, by its code. Categories are data, so an unknown code gets the
 * generic tile. The catalogue has no icon field yet (follow-up in https://github.com/zekariass/home-service/pull/65).
 */
const CATEGORY_ICONS: Readonly<Record<string, IconName>> = { cleaning: 'sparkles' };

function categoryIcon(category: Category): IconName {
  return CATEGORY_ICONS[category.code] ?? 'grid';
}

export default function HomeTab() {
  const t = useT('mobileShell');
  const { locale } = useLocale();
  const { state, reload } = useCategories();

  let categories;
  if (state.status === 'loading') {
    categories = <HomeSkeleton />;
  } else if (state.status === 'error') {
    categories = <LoadError error={state.error} onRetry={reload} />;
  } else if (state.data.items.length === 0) {
    categories = <CenteredEmpty icon="grid" titleKey="home.empty.title" bodyKey="home.empty.body" />;
  } else {
    const items = state.data.items;
    categories = (
      <>
        <View testID="categories" style={{ flexDirection: 'row', flexWrap: 'wrap', gap: space[8] }}>
          {items.map((category) => (
            <CategoryTile key={category.code} name={categoryName(category, locale)} icon={categoryIcon(category)} testID={`category-${category.code}`} />
          ))}
        </View>
        {items.some((category) => category.illustrative) && (
          <AppText variant="caption" color={color.text.secondary}>
            {t('home.illustrative')}
          </AppText>
        )}
      </>
    );
  }

  // OPEN-QUESTION: the approved trust and vetting copy (Q27: provider vetting is off by default in
  // production, PR #62; https://github.com/zekariass/home-service/pull/65). Until then the steps make no vetting or training claim.
  const steps = [
    { icon: 'edit', title: t('home.step.request.title'), body: t('home.step.request.body') },
    { icon: 'shieldCheck', title: t('home.step.assign.title'), body: t('home.step.assign.body') },
    { icon: 'cardLarge', title: t('home.step.pay.title'), body: t('home.step.pay.body') },
  ] as const;

  return (
    <Screen>
      <View style={{ gap: space[20] }}>
        <OfflineNotice />
        <View style={{ gap: space[2] }}>
          <AppText variant="titleM" accessibilityRole="header">
            {t('home.welcome', { brand: t('brand.placeholderName') })}
          </AppText>
          <CityChip />
        </View>
        <SectionHeader title={t('home.services')} />
        {categories}
        <SectionHeader title={t('home.howItWorks')} />
        <Card>
          {steps.map((step) => (
            <View key={step.icon} style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
              <Icon name={step.icon} tint={color.icon.brand} />
              <View style={{ flex: 1, gap: space[2] }}>
                <AppText variant="labelL">{step.title}</AppText>
                <AppText variant="bodyS" color={color.text.secondary}>
                  {step.body}
                </AppText>
              </View>
            </View>
          ))}
        </Card>
      </View>
    </Screen>
  );
}
