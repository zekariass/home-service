// The language switch from the Welcome frame: one option card per language, each written in
// its own language and script whatever the UI language is, so a customer who cannot read the
// current one still finds theirs.
import { space } from '@home-service/design-tokens';
import { createTranslator } from '@home-service/i18n/mobile';
import { View } from 'react-native';

import { useLocale } from '@/i18n/locale';
import { OptionCard } from '@/ui/components';

const inAmharic = createTranslator('am', 'mobileShell');
const inEnglish = createTranslator('en', 'mobileShell');

export function LanguageSwitch() {
  const { locale, setLocale } = useLocale();
  return (
    <View accessibilityRole="radiogroup" style={{ gap: space[8], alignSelf: 'stretch' }}>
      <OptionCard
        lang="en"
        icon="globe"
        title={inEnglish('language.english')}
        subtitle={inEnglish('language.englishHint')}
        selected={locale === 'en'}
        onPress={() => setLocale('en')}
        testID="language-en"
      />
      <OptionCard
        lang="am"
        icon="globe"
        title={inAmharic('language.amharic')}
        subtitle={inAmharic('language.amharicHint')}
        selected={locale === 'am'}
        onPress={() => setLocale('am')}
        testID="language-am"
      />
    </View>
  );
}
