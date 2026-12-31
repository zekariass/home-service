// The language switch from the Welcome frame: one option card per language, each written in
// its own language and script whatever the UI language is, so a provider who cannot read the
// current one still finds theirs. Amharic is the default (Design §7.1).
import { space } from '@home-service/design-tokens';
import { createTranslator } from '@home-service/i18n/provider';
import { View } from 'react-native';

import { useLocale } from '@/i18n/locale';
import { OptionCard } from '@/ui/components';

const inAmharic = createTranslator('am', 'providerShell');
const inEnglish = createTranslator('en', 'providerShell');

export function LanguageSwitch() {
  const { locale, setLocale } = useLocale();
  return (
    <View accessibilityRole="radiogroup" style={{ gap: space[12], alignSelf: 'stretch' }}>
      <OptionCard
        lang="am"
        icon="globe"
        title={inAmharic('language.amharic')}
        subtitle={inAmharic('language.default')}
        selected={locale === 'am'}
        onPress={() => setLocale('am')}
      />
      <OptionCard
        lang="en"
        icon="globe"
        title={inEnglish('language.english')}
        subtitle={inEnglish('language.changeLater')}
        selected={locale === 'en'}
        onPress={() => setLocale('en')}
      />
    </View>
  );
}
