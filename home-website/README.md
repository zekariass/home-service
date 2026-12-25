# home-website: the customer website

Next.js 16 (App Router, cache components, partial prefetching), React 19. Read [AGENTS.md](AGENTS.md)
first: this Next.js version differs from most training data, and its docs are in
`node_modules/next/dist/docs/`.

P1.W1 (W1a) built the foundation: the brand shell, English and Amharic with a language switch,
phone sign-in with codes, and the account with the profile, preferences, saved addresses and
data-protection requests. "My requests and orders", visits and receipts come next (W1b).

## Run it

From the repository root:

```bash
npm run web            # next dev on 127.0.0.1:3000; calls the API at http://localhost:8080
npm run web:test       # unit, component, accessibility and font-coverage tests (vitest)
npm run web:lint
npm run web:typecheck
npm run web:build
node home-website/scripts/smoke-production.mjs   # after web:build: checks the production build over HTTP
```

The customer-module operations (profile, addresses, data requests) are `x-implementation: planned`
in the contract. Until the API implements them, run the website against the contract mock:
`npm run contract:mock` (Prism, port 4010) and `HOME_SERVICE_API_BASE_URL=http://127.0.0.1:4010`.
Prism answers with the contract's examples, whose dates are fixed: a sign-in challenge from the mock
has already expired, so sign-in against the mock needs fresh `expiresAt` values. Sign-in against the
local API works, but its fake SMS sender keeps the code in memory, where it cannot be read.

Configuration: [.env.example](.env.example). `.env.development` is committed: it holds only the
switch that lets `next dev` use the development session key.

## How it is built

| Part | Where |
|---|---|
| Language in the path (`/en/…`, `/am/…`), redirects, CSRF check, token refresh | `proxy.ts`, `lib/i18n/locale.ts` |
| Session: sealed httpOnly cookies, keys, refresh rotation | `lib/session/` |
| API calls (server only), types from `@home-service/api-client` | `lib/api/` |
| Market reference data (cached), the visitor's market | `lib/market/` |
| Navigation registry (append-only, with its lock file) | `lib/navigation/` |
| Pages (routes only: params, Suspense, data loading) | `app/[locale]/` |
| Views, forms, server actions and their pure logic | `features/<feature>/` |
| Design-system primitives (from the tokens) | `components/ui/` |
| Fonts (self-hosted woff2, SIL OFL) | `app/fonts/`, `app/fonts.ts` |

**Session.** The browser never sees an access or refresh token. After sign-in, the website's
server keeps both, with the session and device IDs, in one cookie sealed with AES-256-GCM
(`__Host-hs-session`: httpOnly, Secure, SameSite=Lax). `proxy.ts` refreshes the tokens shortly
before the access token expires; identity rotates the refresh token on every use, and concurrent
refreshes of one token share a single call (`lib/session/refresh.ts`). Sign-out revokes the
session at identity and deletes the cookies. Keys come from `HOME_WEBSITE_SESSION_KEYS`; without
them nothing is read and sign-in says it is not set up. The development key works only in a
`next dev` build with the `.env.development` switch, and a production build refuses it even when
it is configured (unit tests and the smoke test check this).

**CSRF.** Mutations are server actions. Next.js refuses an action whose Origin names another
host, but lets one without an Origin through; `proxy.ts` therefore refuses every non-GET request
whose Origin is missing, `null` or another site's (or `HOME_WEBSITE_ORIGIN`, when set), on top of
SameSite=Lax.

**Forms work without JavaScript.** Every form posts to a server action (`useActionState` keeps the
values and errors); JavaScript adds the resend countdown and "Use my location".

**Personal data** (phone numbers, names, addresses) is never logged: API failures log the
operation, status and correlation ID only.

**Accessibility.** `test/accessibility.test.tsx` runs axe-core's WCAG 2.0 to 2.2 A and AA rules on
every main page in both languages. Colour contrast is checked on the design tokens instead
(`packages/design-tokens`), because jsdom has no layout. `test/font-coverage.test.ts` reads the
character maps of the bundled woff2 files and fails when an Amharic or English message has a
character its page's fonts cannot draw.

**Navigation.** `lib/navigation/registry.ts` is append-only: add one entry at the end (its `order`
places it) and the same line to `registry.lock.jsonl`. CI checks the lock file against the base.
