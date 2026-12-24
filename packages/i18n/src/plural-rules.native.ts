// Hermes, React Native's JavaScript engine, does not implement Intl.PluralRules
// (https://github.com/facebook/hermes/blob/main/doc/IntlAPIs.md), and ICU plural messages
// need it. polyfill-force installs the FormatJS implementation unconditionally: an engine
// whose own Intl.PluralRules covers English but not Amharic would otherwise keep its own and
// pick the wrong Amharic plural form. The locale data covers the languages in this package.
//
// Add a locale-data import here when a language is added to `locales`.
import '@formatjs/intl-pluralrules/polyfill-force.js';
import '@formatjs/intl-pluralrules/locale-data/am.js';
import '@formatjs/intl-pluralrules/locale-data/en.js';
