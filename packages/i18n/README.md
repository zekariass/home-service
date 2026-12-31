# @home-service/i18n

Shared user-facing text for every home-service app (website, mobile, later Admin and the provider app), in English and Amharic, with ICU MessageFormat plurals. Design §13.2 and §16 (Localisation).

**Owned by:** P0.07 created the package and its API. Each feature task owns its own namespace files. P0.15 added the Ethiopian calendar and local time ([below](#ethiopian-calendar-and-local-time)).

## Message files

One flat JSON object per **feature namespace and language**, so parallel tasks never edit the same file (AGENTS.md §3):

```
en/<namespace>.json               English, the reference: its keys define the namespace
am/<namespace>.json               Amharic: exactly the same keys
needs-review/am/<namespace>.json  Amharic keys written by AI, awaiting a native speaker
reviewed/am/<namespace>.json      Amharic keys a native speaker checked, with a fingerprint
src/generated/                    Generated from the files above; never edit by hand
```

Namespace names are lower camelCase (`checkout`, `serviceForms`), because they become TypeScript identifiers. A namespace that only one app uses starts with the app's name: `admin`, `mobile`, `provider` or `website`, for example `websiteShell`. Any other namespace (`common`, `calendar`) is shared by every app.

Messages are [ICU MessageFormat](https://formatjs.github.io/docs/core-concepts/icu-syntax/): `{name}` for an argument, `{count, plural, one {# visit} other {# visits}}` for a plural. Never build a sentence by concatenating messages. Tags such as `<b>` are not interpreted; they are literal text.

### Adding a namespace

1. Add `en/<namespace>.json` and `am/<namespace>.json`.
2. List the Amharic keys you wrote with AI in `needs-review/am/<namespace>.json`.
3. Run `npm run i18n:generate` from the repository root. It rewrites [`src/generated/`](src/generated): one module per namespace (`messages/<namespace>.ts`, with both languages) and one catalogue per app (`catalogs/<app>.ts`, importing that app's namespaces and the shared ones). Commit the result. Its output depends only on the message files, so two tasks that add namespaces at once and conflict in `catalogs/` resolve it by regenerating, not by merging lines.
4. Run `npm run i18n:check`.

### Review status: `needs-review` and `reviewed`

AGENTS.md §7: Amharic that an AI wrote is marked `needs-review` until a native speaker checks it (task H.10). The marker sits in sidecar files, so it stays out of the runtime messages, and tooling can read it. **Every Amharic message must have a review status**, and the check fails for any message that has none. An AI translation nobody marked therefore cannot pass as reviewed.

- `needs-review/am/<namespace>.json` is a JSON array of keys. These are written by AI and not yet checked. `npm run i18n:needs-review` lists them with their text.
- `reviewed/am/<namespace>.json` is an object of key to fingerprint, for keys a native speaker has checked. The fingerprint is a hash of the message as it was reviewed. If someone edits a reviewed message, the check fails until the message goes back to `needs-review` or is reviewed again.

After checking translations, a reviewer runs `npm run i18n:mark-reviewed -- am/common welcome visitCount`. It moves those keys from `needs-review` to `reviewed` and records their fingerprints.

## Using it

```ts
import { createTranslator } from '@home-service/i18n/website';

const t = createTranslator('am', 'websiteShell');
t('welcome');                  // "እንኳን ደህና መጡ"
t('visitCount', { count: 3 }); // "3 ጉብኝቶች", with Amharic plural rules
```

Each app imports its own entry: `@home-service/i18n/admin`, `/mobile`, `/provider` or `/website`. An entry has the app's namespaces and the shared ones, and nothing else, so one app's messages never end up in another app's bundles; a namespace of another app fails the typecheck. The root `@home-service/i18n` has the shared namespaces only. Every entry also exports `locales`, `isLocale` and the Ethiopian calendar.

Namespaces and keys are typed from the English files, so a misspelled key fails the typecheck. The package is plain TypeScript with no React dependency, and the apps use its source directly, with no build step and no configuration. Next.js 16 (Turbopack) compiles workspace packages itself, so no `transpilePackages` entry is needed, and Metro resolves workspaces on its own.

### Why intl-messageformat

[`intl-messageformat`](https://formatjs.github.io/docs/intl-messageformat/) (FormatJS) is the ICU MessageFormat engine underneath `react-intl`. It is framework-free ESM, runs unchanged in Next.js and React Native, and implements the full ICU syntax, including plurals, `selectordinal` and select. i18next needs a separate ICU plugin built on the same library, and adds a resource-loading layer the apps do not need yet. A React binding (a provider and a hook) can be added on top when the apps need locale switching.

Plural rules come from `Intl.PluralRules`. Browsers and Node have it; React Native's Hermes engine does not. [`src/plural-rules.native.ts`](src/plural-rules.native.ts), which Metro picks on Android and iOS, therefore installs the FormatJS polyfill with English and Amharic data. It installs it unconditionally, so an engine whose own implementation knows English but not Amharic cannot pick the wrong Amharic plural. Add a language's locale data there when you add the language.

## Ethiopian calendar and local time

Design §13.2: dates are stored in the Gregorian calendar and instants in UTC, and Ethiopian users can see the Ethiopian calendar (13 months) and Ethiopian local time, whose 12-hour clock starts at 6:00 international time. [`src/calendar.ts`](src/calendar.ts) converts, [`src/calendar-format.ts`](src/calendar-format.ts) makes the display text from the `calendar` namespace. They are the TypeScript twin of the backend's `com.homeservice.api.shared.calendar`, and both pass the same test vectors, [`contracts/test-vectors/ethiopian-calendar.json`](../../contracts/test-vectors/ethiopian-calendar.json). Change behaviour in both, and in the vectors, together.

```ts
import { wallClockAt, formatEthiopianDateWithGregorian, formatTimeWithEthiopianLocalTime } from '@home-service/i18n';

// 1. The API sends a UTC instant; take the wall clock in the service location's time zone,
//    which comes from the market or city (nothing here assumes one).
const { date, time } = wallClockAt(new Date('2026-12-24T05:00:00Z'), 'Africa/Addis_Ababa');

// 2. Show it.
formatEthiopianDateWithGregorian('en', date); // "Tahsas 15, 2019 (December 24, 2026)"
formatTimeWithEthiopianLocalTime('en', time); // "8:00 AM (2:00 local time)"
formatTimeWithEthiopianLocalTime('am', time); // "2:00 ጥዋት (08:00)"
```

| Function | Does |
|---|---|
| `ethiopianFromGregorian('2023-09-11')`, `gregorianFromEthiopian({ year, month, day })` | Convert between `YYYY-MM-DD` and `{ year, month 1-13, day }` |
| `ethiopianDate(year, month, day)` | Validates an Ethiopian date (Pagume has 5 days, 6 when `year mod 4 == 3`) |
| `isEthiopianLeapYear`, `ethiopianMonthLength`, `dayOfWeek` | Calendar facts |
| `toEthiopianLocalTime('08:00')` | `{ hour: 2, minute: 0, dayPeriod: 'MORNING' }`; seconds are dropped |
| `ethiopianLocalTime(hour, minute, dayPeriod)`, `dayPeriodOf` | Validate a local time; the day period of a wall-clock time (CLDR `am` boundaries 00:00, 06:00, 12:00, 18:00) |
| `wallClockAt(instant, timeZone)` | The wall-clock date and time of an instant in an IANA zone, from the engine's `Intl` time-zone data |
| `parseWallClockTime('08:00:30')`, `toWallClockTime` | Parse or validate a wall-clock time; every function above also takes the `HH:mm[:ss]` text |
| `formatEthiopianDate`, `formatEthiopianDateWithGregorian` | "Tahsas 15, 2019", with "(December 24, 2026)" alongside |
| `formatTimeWithEthiopianLocalTime` | Both conventions, so the time cannot be misread |
| `formatTwelveHourTime`, `formatEthiopianLocalTime`, `ethiopianMonthName`, `ethiopianDayPeriodName` | The parts on their own |

Only Gregorian dates from 1900-01-01 to 2199-12-31 convert; others throw a `RangeError`, as in the backend. The Amharic names are CLDR 49.1's, the same as the backend's, and `needs-review`. The Amharic time layout and the date-with-Gregorian layout copy the backend's placeholders and are open questions (PR #10, issue #24). `wallClockAt` and `formatEthiopianDateWithGregorian` rely on `Intl.DateTimeFormat` features Hermes does not document; `wallClockAt` checks the engine's answer and throws rather than show a wrong date, but both must be verified on iOS and Android before the mobile app uses them ([#45](https://github.com/zekariass/home-service/issues/45)).

## Checks

| Command (from the repository root) | Does |
|---|---|
| `npm run i18n:check` | Fails when a language lacks a namespace or key that English has, has a key English lacks, has invalid ICU syntax, uses different arguments from English, or uses a plural category the language does not have. Also fails when a message has no review status, has changed since its review, or is listed as both, when a review file names a missing key, and when a file in `src/generated/` is out of date or no longer generated. |
| `npm run i18n:needs-review` | Lists every message marked `needs-review` |
| `npm run i18n:generate` | Rewrites `src/generated/` from the message files |
| `npm run i18n:mark-reviewed -- <lang>/<namespace> <key>...` | Records a native speaker's review of those keys |
| `npm run typecheck -w @home-service/i18n` | Typechecks the package; also fails when Amharic lacks an English key |
| `npm run test -w @home-service/i18n` | Unit tests (Vitest), including the shared Ethiopian calendar vectors |
