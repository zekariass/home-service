This is the provider app: an Expo/React Native app for home-service providers (cleaners, nannies and other workers), mostly on low-end Android phones with slow, unstable networks (Design §7.1, §16). Prioritise a small download, offline readability, Amharic first, and simple, icon-and-label UI. Read the repository's root `AGENTS.md` first; this file adds what is specific to this app.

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
| `npm run provider` | Start the Expo dev server |
| `npm run provider:lint` | `expo lint` |
| `npm run provider:typecheck` | Writes the git-ignored `expo-env.d.ts`, then `tsc --noEmit` |
| `npm run provider:test` | Jest (jest-expo): unit tests and the shell rendered with its real routes |
| `npm run provider:export` | `expo export --platform android`: bundles the app with Metro and Hermes, as CI does |

To add a dependency, run `npx expo install <name>` inside `home-provider/` (it picks the SDK-compatible version and updates the root lockfile). Keep `expo`, `react-native` and `react` (19.3.0) at the same versions as `home-mobile/`; `npm run check:react` fails on a second React. Run lint, typecheck and tests before declaring a task done.

Local API: copy `.env.example` to `.env`. `EXPO_PUBLIC_*` values are built into the app, so they never hold secrets. The Android emulator reaches the host at `10.0.2.2`.

## Layout

| Path | What |
|---|---|
| `src/app/` | Routes (Expo Router). `_layout.tsx` boots fonts, language and session, then the stack; `(tabs)/` holds Jobs (`index`), Schedule, Earnings, Training, Profile; `welcome`, `sign-in/` (phone, code, paused) and `market` sit outside the tabs. Every file here is a screen; keep other code out. |
| `src/ui/` | Design components (Button, App bar, Banner, Empty state, Error state, Option card, Bottom navigation), `AppText`, icons, fonts |
| `src/i18n/` | `LocaleProvider`, `useLocale`, `useT(namespace)` over `@home-service/i18n` |
| `src/api/` | The API client, and when a write may reuse its `Idempotency-Key` (`idempotency.ts`) |
| `src/cache/` | The offline cache and `useCachedResource` |
| `src/sign-in/` | Phone sign-in: the requests and their problems (`sign-in-api.ts`), E.164 and masking (`phone.ts`), the flow's in-memory state |
| `src/session/` | Secure storage, the session (refresh token), the access token in memory and its rotation (`access-tokens.ts`), requests as the provider (`authorized-api.ts`), the device ID, the first-run installation marker and the sign-out wipe |
| `src/storage/` | The SQLite database behind the cache and preferences |
| `src/services/` | The services context; `device-services.ts` wires the real ones, `src/test/test-services.ts` the memory ones |
| `assets/icons/` | SVG icons exported from the Figma file, unchanged |

## Architecture decisions (P0.09)

- **Navigation.** Expo Router. Root `Stack` with `Stack.Protected`: signed out sees `welcome` and `sign-in`, signed in sees `(tabs)`; `market` is public. Tabs are JavaScript tabs with a custom tab bar (`src/ui/bottom-navigation.tsx`) drawn from the Figma "Bottom navigation" component: Jobs, Schedule, Earnings, Training, Profile. SOS is not a tab (it lives on every job screen, P1.K2).
- **Design tokens only.** Colours come from `color.*`, lengths from `space`, `radius` and `size`, text from `textStyle` through `AppText`. No hex values in code. Fixed component sizes that have no variable in the Figma file yet (app bar 56, nav item 68, illustration circles 72 and 80) are named once in `src/ui/metrics.ts`, never repeated as bare numbers. Touch targets are at least `size.touchMin` (48). Light mode is pinned (`userInterfaceStyle: "light"`): the design has no dark mode.
- **Text and fonts.** Every string comes from `@home-service/i18n` (namespaces `providerShell`, `providerSignIn`; add one per feature). The app starts in Amharic and remembers the provider's choice (`src/preferences/`); the language survives sign-out. `AppText` picks the Ethiopic styles for Amharic and the Latin ones for English; pass `lang` for text in the other language (the language switch shows each language in its own script). Menbere (Ethiopic) and Figtree (Latin) load with `expo-font` from `@expo-google-fonts/*`, three weights each, imported per weight so only those six files are bundled (Menbere is about 1.4 MB per weight). If they fail to load, text uses the system font, which on Android is Noto Sans Ethiopic for Ethiopic script.
- **Icons** are the Figma SVGs, unchanged, shown with `expo-image` at their own size inside the design's icon box and tinted with a token colour. Do not edit or redraw them; export new ones from the Components page.
- **API client** (`src/api/client.ts`). Typed from the contract through `@home-service/api-client` (`api.get('/api/v1/markets')`). Base URL and the provisional `X-Market` header come from `EXPO_PUBLIC_API_BASE_URL` and `EXPO_PUBLIC_MARKET`; a release build accepts only `https`. Each attempt, its response body included, times out after 15 s; network failures, timeouts and 408, 429, 502, 503 and 504 are retried twice with 1 s and 2 s backoff (or a `Retry-After` of up to 10 s on 429 and 503; a longer one fails at once). Pass `signal` to cancel: nothing is sent once it aborted, and a backoff wait stops with it. Every request sends a new `X-Correlation-Id`, and errors carry it as the reference to show. Error messages name the path template (`GET /api/v1/markets/{code}`), never a URL with IDs. A write is sent once unless it carries an `Idempotency-Key`; then it is retried with the same key (P1.K1, tested). After an outcome the app could not see, the next try reuses the key only for the same body, compared with sorted keys (`attemptFor`, `outcomeUnknown` in `src/api/idempotency.ts`). These timings are engineering defaults to tune from field data, not product rules.
- **Network status** is `useNetworkStatus()` (`expo-network`): `online`, `offline` or `unknown` (treated as online).
- **Offline cache** (`src/cache/offline-cache.ts`). SQLite (`expo-sqlite`) holds the rows; every value is encrypted with AES-256-GCM (`expo-crypto`) under a key kept in `expo-secure-store`. A resource declares a `name`, a data `version` (bump it when its shape changes; old entries become misses) and a `maxAgeMs`, plus an optional `parse` check. Each payload is sealed with its row (schema version, resource, key, version, stored time) as associated data, so a payload moved to another row, or a row whose age or version was edited, does not decrypt. `CACHE_SCHEMA_VERSION` versions the storage layout; a mismatch wipes the cache on open. A stored key that cannot be imported (corrupt) is discarded with every row, and a new one is made. `useCachedResource(resource, key, fetch, networkStatus)` shows the saved copy at once, refreshes it when online, and keeps the saved copy if the refresh fails; `fetch` receives an `AbortSignal` that aborts when the screen goes away or the cache is cleared, and must pass it to the API client. `src/app/market.tsx` is the example to copy for job details (P1.K1).
- **Sign-out wipe** (`src/session/session-wipe.ts`). Sign-out runs `SessionWipe.run()`: it stores a "wipe pending" flag, then removes the session record and clears the cache *independently* (a failure in one never skips the other), and removes the flag only when both succeeded. `cache.clear()` moves the cache to a new epoch first (a write that started before is dropped, a request still running is aborted, so data loaded for one session never lands in the next), then destroys the key (every payload is unreadable from that moment), then deletes the rows. A wipe that did not finish is retried at start-up, before the session loads and before any screen reads the cache, and before a new session starts; while it still fails, no session loads or starts. The forced sign-out of a refused session (P1.K1) runs the same `SessionWipe.run()`, never its own subset. As in the customer app (issue #55), the flag is written to both preferences and secure storage, start-up fails closed when either cannot be read, and the cache is locked while a wipe runs or is pending.
- **Secrets.** Tokens and keys go only in `expo-secure-store` (`src/session/secure-store.ts`): never in the cache, preferences, logs or test fixtures. On iOS, Keychain items survive uninstalling the app, so a first-run marker lives in SQLite (`src/session/installation.ts`, which uninstall does delete): no marker means a fresh install, and every secure-store key (`src/session/secure-keys.ts`) is deleted before anything reads it. `Installation.ensure()` is single-flight: callers at the same time share one check. Android removes secure storage on uninstall, and the `expo-secure-store` plugin keeps it out of Auto Backup.
- **Sign-in and tokens (P1.K1)** (`src/session/access-tokens.ts`, identity.yaml), copied from the customer app (P1.M1, `home-mobile/AGENTS.md`) with `accountType: PROVIDER`. Phone and SMS code; `saveTokens` refuses tokens of a non-provider account. Only the refresh token, its expiry and the session and account IDs are stored; the access token is held in memory only. Every refresh rotates the refresh token, is single-flight and sent once (30 s timeout); a refused refresh runs the forced sign-out, and the welcome screen says the session ended. Each session change starts a new generation; answers for an older one are discarded. The `deviceId` lives in secure storage only (`src/session/device-id.ts`). Sign-out also tells the server, best effort. **Only a development build** (`__DEV__`) still offers the placeholder session holding no token, under the phone form; a release build can neither create nor load one (`SessionStore`, tested; `src/services/__tests__/device-services.test.ts` proves the wiring to `__DEV__`).
- **Dates and times** use the Ethiopian calendar helpers of `@home-service/i18n` (`wallClockAt`, `formatEthiopianDateWithGregorian`, `formatTimeWithEthiopianLocalTime`). `wallClockAt` throws when the engine's time-zone data cannot be trusted (issue #45 covers Hermes); catch it and leave the line out, as `formatInstant` in `src/markets/markets.ts` does, rather than show a guessed date.
- **App identity.** Name `home-provider`, scheme `homeprovider`, no Android package or iOS bundle identifier yet: those wait for D3 (brand name and bundle identifiers, Plan §3). A development build (`npx expo run:android`) needs a package; use a local, uncommitted value until D3.

## Testing

Jest with `jest-expo` and React Native Testing Library 14. `src/app/__tests__/shell.test.tsx` and `sign-in.test.tsx` render the real routes with `renderRouter('./src/app')` and memory services (`jest.mock('@/services/device-services')`), so it needs no device. Variables used inside a `jest.mock` factory must start with `mock`. Await every `renderRouter` and `fireEvent`. Use obviously fake data only. `src/test/fake-backend.ts` fakes identity (rotation, reuse detection, device binding, lockout) and the reference data, with latency and lost answers for throttled-network tests.

## Rules

- If `ios/` and `android/` directories do not exist, they are generated (Continuous Native Generation). Never create or edit them by hand — configure native behavior in `app.json` and config plugins.
- Expo Go only includes its bundled native modules. Everything this app uses so far is in Expo Go (`expo-sqlite`, `expo-secure-store`, `expo-crypto`, `expo-network`, `expo-image`, `expo-font`). After adding a library with native code, the app needs a development build: `npx expo run:android`, or `eas build --profile development`. In Expo Go, images and icons load from the Metro dev server, so an icon first shown while the device is offline (the offline banner's) stays blank there; a build bundles its assets.
- Prefer recommended Expo modules over third-party libraries, and check your available skills before adding dependencies. Docs: https://docs.expo.dev/versions/latest/index.md
- Keep the download small: no icon fonts, no image libraries beyond `expo-image`, fonts imported per weight.
