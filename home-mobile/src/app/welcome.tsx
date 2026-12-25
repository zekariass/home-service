// First launch (Figma: "Customer mobile / 01 Welcome / Language and market / Default"): the
// language comes first, each option in its own script, then the city, then "Get started".
// The product name is a placeholder until decision D3 (brand name) is made.
import { color, radius, space } from '@home-service/design-tokens';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/i18n/locale';
import { CityChip } from '@/shell/city-chip';
import { LanguageSwitch } from '@/shell/language-switch';
import { useShellPreferences } from '@/shell/shell-preferences';
import { AppText } from '@/ui/app-text';
import { Button } from '@/ui/components';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';
import { Screen } from '@/ui/screen';

export default function WelcomeScreen() {
  const t = useT('mobileShell');
  const insets = useSafeAreaInsets();
  const { completeWelcome } = useShellPreferences();
  return (
    <Screen>
      <View style={{ flexGrow: 1, gap: space[20], paddingBottom: insets.bottom }}>
        {/* Illustration placeholder: the artwork comes with the store assets (P1.M6). */}
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{
            height: componentSize.welcomeIllustrationHeight,
            borderRadius: radius.lg,
            backgroundColor: color.bg.brandSubtle,
            alignItems: 'center',
            justifyContent: 'center',
          }}>
          <Icon name="homeLarge" tint={color.icon.brand} />
        </View>
        {/* OPEN-QUESTION: the brand name (D3, Plan §3; https://github.com/zekariass/home-service/pull/65). A placeholder from i18n until it is decided. */}
        <AppText variant="titleL" color={color.text.brand}>
          {t('brand.placeholderName')}
        </AppText>
        <AppText variant="titleM" accessibilityRole="header">
          {t('welcome.title')}
        </AppText>
        {/* OPEN-QUESTION: the approved trust and vetting copy (Q27: provider vetting is off by default
            in production, PR #62; https://github.com/zekariass/home-service/pull/65). Until then welcome.body makes no vetting or training claim. */}
        <AppText variant="bodyM" color={color.text.secondary}>
          {t('welcome.body')}
        </AppText>
        <AppText variant="labelM" lang="am" color={color.text.secondary}>
          {t('welcome.language')}
        </AppText>
        <LanguageSwitch />
        <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[12] }}>
          <AppText variant="labelM" color={color.text.secondary}>
            {t('welcome.city')}
          </AppText>
          <CityChip />
        </View>
        <View style={{ flex: 1 }} />
        <Button label={t('welcome.getStarted')} onPress={completeWelcome} fullWidth testID="get-started" />
      </View>
    </Screen>
  );
}
