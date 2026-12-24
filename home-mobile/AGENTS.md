This is the customer app: an Expo/React Native app for home-service customers, who book and pay for cleaning, childcare and other help at home (Design §2.1, §6, §16). Many use mid-range and low-end Android phones on slow, unstable networks. Prioritise a small download, offline readability, Amharic and English with equal care, and clear, calm UI. Read the repository's root `AGENTS.md` first; this file adds what is specific to this app.

## Expo has changed — do not trust your training data

Expo ships breaking changes every SDK release. APIs you remember are likely renamed, moved, or removed. Before writing any code that touches an Expo, EAS, or React Native API:

1. Read the major version of the `expo` package in `package.json` (SDK 58: React Native 0.88, React 19.3.0).
2. Fetch the matching versioned docs: `https://docs.expo.dev/versions/v<major>.0.0/`
3. For anything else, fetch https://docs.expo.dev/llms.txt — an index of all Expo docs with corrections to common LLM misconceptions. Follow its links to the specific page you need; never answer from memory.

SDK 58 facts this app already relies on: JavaScript tabs come from `expo-router/js-tabs` (the `Tabs` export of `expo-router` is deprecated), `Stack.Protected` takes `redirectTo` with a route name, `jest-expo` needs Jest 30, and `expo-router/testing-library` needs `@testing-library/react-native` 14, whose `renderRouter` and `fireEvent` are async: always `await` them.

## Commands

Run from the repository root (one npm workspace, one lockfile; never `npm install` inside this folder):

| Command | Does |
|---|---|
| `npm run mobile` | Start the Expo dev server |
| `npm run mobile:lint` | `expo lint` |
| `npm run mobile:typecheck` | Writes the git-ignored `expo-env.d.ts`, then `tsc --noEmit` |
| `npm run mobile:test` | Jest (jest-expo): unit tests, the font coverage of the messages, and the shell rendered with its real routes |
| `npm run mobile:export` | `expo export --platform android`: bundles the app with Metro and Hermes, as CI does |

To add a dependency, run `npx expo install <name>` inside `home-mobile/` (it picks the SDK-compatible version and updates the root lockfile). Keep `expo`, `react-native` and `react` (19.3.0) at the same versions as `home-provider/`; `npm run check:react` fails on a second React. Run lint, typecheck and tests before declaring a task done.

Local API: copy `.env.example` to `.env`. `EXPO_PUBLIC_*` values are built into the app, so they never hold secrets. The Android emulator reaches the host at `10.0.2.2`: the API at port 8080 (`npm run dev:api`), or the contract mock at 4010 (`npm run contract:mock`).

## Layout

| Path | What |
|---|---|
| `src/app/` | Routes (Expo Router). `_layout.tsx` boots fonts, preferences and session, then the stack; `(tabs)/` holds Home (`index`), Bookings, Payments, Support, Profile; `welcome`, `city` and `sign-in` sit outside the tabs. Every file here is a screen; keep other code out. |
| `src/shell/` | Pieces of the shell used by several screens: the shared loading, empty, error, offline and signed-out states (`states.tsx`), the language switch, the city chip, and the shell preferences context |
| `src/ui/` | Design components (Button, App bar, Banner, Empty and Error state, Option card, Market chip, Section header, Category tile, Card, Skeleton, Bottom navigation), `AppText`, icons, fonts, fixed metrics |
| `src/i18n/` | `LocaleProvider`, `useLocale`, `useT(namespace)` over `@home-service/i18n` |
| `src/api/` | The API client |
| `src/markets/` | The market, its cities and its catalogue categories, from `GET /api/v1/markets/{code}/...`, through the offline cache |
| `src/cache/` | The encrypted offline cache and `useCachedResource` |
| `src/session/` | Secure storage, the session (refresh token; placeholder until P1.M1), the first-run installation marker and the sign-out wipe |
| `src/preferences/` | Language, welcome done and city, in SQLite |
| `src/storage/` | The SQLite database behind the cache and preferences |
| `src/services/` | The services context; `device-services.ts` wires the real ones, `src/test/test-services.ts` the memory ones |
| `assets/icons/` | SVG icons exported from the Figma file, unchanged |

## Architecture decisions (P1.M0)

The app copies the structure of the provider app (`home-provider/`, P0.09); its `AGENTS.md` explains the parts both share (API client, offline cache, fonts, icons). What differs, or was fixed here (issue #55):

- **Navigation.** Expo Router. Root `Stack` with `Stack.Protected`: on first launch, until "Get started", only `welcome` (language and city); after it, the `(tabs)`. The tabs open **signed out**: the catalogue is public, and the account tabs (Bookings, Payments, Support, Profile's account card) show the signed-out state with a way to `sign-in`, which is reachable only signed out. `city` is public. Tabs are JavaScript tabs with a custom tab bar (`src/ui/bottom-navigation.tsx`) drawn from the Figma "Bottom navigation" component: Home, Bookings, Payments, Support, Profile (Figma "Handoff" navigation map).
- **No business data in the app.** Categories, cities and the market (its currency) come from the API or the contract mock, never from code. The seeded categories are illustrative (Design §5.2), and Home says so. Category icons are chosen by code for the seeded `cleaning` only, a generic tile otherwise, until the catalogue has an icon field. Prices and payment methods appear only when the API supplies them. **No vetting or training claims**: provider vetting is off by default in production (Q27), so trust copy stays neutral ("We assign a provider and take care of the details") until approved copy exists (`OPEN-QUESTION:` in `welcome.tsx` and `(tabs)/index.tsx`).
- **Design tokens only.** Colours from `color.*`, lengths from `space`, `radius` and `size`, text from `textStyle` through `AppText`. No hex values in code. Fixed component sizes without a Figma variable are named once in `src/ui/metrics.ts`. Touch targets are at least `size.touchMin` (48). Light mode is pinned: the design has no dark mode.
- **Text and fonts.** Every string comes from `@home-service/i18n` (namespaces `common` and `mobileShell`; add one per feature, `mobile<Feature>`). The app starts in English, as the approved Welcome frame shows, and remembers the customer's choice; language and city survive sign-out. `AppText` picks Menbere for Amharic and Figtree for English; pass `lang` for text in the other language. `src/ui/__tests__/font-coverage.test.ts` checks that every character of the messages has a glyph in the bundled font files, so a new Amharic message that the fonts cannot draw fails CI. Never build a sentence or label by concatenation: use one message with placeholders (`a11y.titleWithSubtitle`; Amharic separates with ፣). Customer-facing text names no environment variables or other internals; developer detail is shown only when `isDevelopment` (`AppServices`).
- **Product name.** The brand is not decided (D3, Plan §3): the welcome and home screens show the placeholder `mobileShell` `brand.placeholderName`. App name `home-mobile`, scheme `homemobile`, no Android package or iOS bundle identifier until D3; a development build needs a local, uncommitted package.
- **Session** (`src/session/session-store.ts`). Only what the next start needs goes into `expo-secure-store`: the refresh token, its expiry, the session and account IDs. The access token is never stored (P1.M1 keeps it in memory). `saveTokens` refuses tokens of a non-customer account; an expired or unreadable stored session is not loaded and is deleted. Until P1.M1, only a development build (`__DEV__`) offers a placeholder session holding no token. Sign-out drops the in-memory session (and, from P1.M1, the access token) synchronously, before the wipe starts. If the stored session cannot be checked at start-up (on iOS, an app started in the background while the phone is locked cannot read the Keychain), the app starts signed out and checks again whenever it becomes active (`AppState`), still failing closed.
- **First run** (`src/session/installation.ts`). A first-run marker (the installation ID) lives in SQLite, which an uninstall deletes while iOS Keychain items can outlive the app: no marker means a fresh install, and every secure-store key (`src/session/secure-keys.ts`) is deleted before anything reads it. If the marker or the wipe cannot be checked, no session loads. The marker does not prove a device: iOS backups restore the database (marker and ID) onto a new iPhone but not the `THIS_DEVICE_ONLY` Keychain items; Android does not back the database up. P1.M1 must not bind sessions to the installation ID alone (follow-up in PR #65).
- **Sign-out wipe** (`src/session/session-wipe.ts`), as the provider's, with the fixes of issue #55: the "wipe pending" flag is written to both preferences and secure storage, and **start-up fails closed**: if either flag cannot be read, no session loads or starts. While a wipe runs or is pending and cannot finish (including a flag that cannot be read), the offline cache is **locked**. One wipe runs at a time. A sign-in attempt that is blocked by an unfinished wipe says so and can be retried; Profile's Sign out button stays disabled while the wipe runs. **P1.M1's forced sign-out** must run the same `SessionWipe.run()`.
- **Offline cache**, as the provider's, plus (issue #55): `read` returns nothing if `clear()` ran while it was reading, and a read that finds an unusable key does not discard a key a concurrent write has just created. And (security review of PR #65): while `clear()` runs, after one that failed, and after `lock()`, every read is a miss and every write is dropped, until a `clear()` succeeds; it then unlocks in a new epoch, so a request started during sign-out cannot save the ended session's data. A resource holding the customer's own data sets `personal: true`: it is sealed with the account ID (`cache.setAccount`, set synchronously with the session), so it never decrypts for another account and is not used without one.

## Testing

Jest with `jest-expo` and React Native Testing Library 14. `src/app/__tests__/shell.test.tsx` renders the real routes with `renderRouter('./src/app')` and memory services (`jest.mock('@/services/device-services')`), so it needs no device; seed the cache with `services.cache.write` rather than rendering twice. Variables used inside a `jest.mock` factory must start with `mock`. Await every `renderRouter` and `fireEvent`. Use obviously fake data only.

## Rules

- If `ios/` and `android/` directories do not exist, they are generated (Continuous Native Generation). Never create or edit them by hand — configure native behavior in `app.json` and config plugins.
- Expo Go only includes its bundled native modules. Everything this app uses so far is in Expo Go. After adding a library with native code, the app needs a development build: `npx expo run:android`, or `eas build --profile development`.
- Prefer recommended Expo modules over third-party libraries, and check your available skills before adding dependencies. Docs: https://docs.expo.dev/versions/latest/index.md
- Keep the download small: no icon fonts, no image libraries beyond `expo-image`, fonts imported per weight.
- Code the provider app has too (API client, cache, session wipe, UI primitives) is copied for now; extracting it into a shared package is a separate task. Fix a bug in both apps.
