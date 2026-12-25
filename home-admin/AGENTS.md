<!-- BEGIN:nextjs-agent-rules -->

## This is NOT the Next.js you know

This version has breaking changes — APIs, conventions, and file structure may all differ from your training data. Read the relevant guide in `node_modules/next/dist/docs/` (resolved from this file's directory; in monorepos the `next` package may not be visible from the repo root) before writing any code. Heed deprecation notices.

This block is written and re-added by `next dev` — verify at `node_modules/next/dist/server/lib/generate-agent-files.js`. Removing it from a diff only re-creates the uncommitted change; committing it with your work keeps the tree clean.

<!-- END:nextjs-agent-rules -->

<!-- BEGIN:nextjs-agent-upgrade -->

## Next.js upgrade reminders

Upgrade reminders emitted by this project's installed Next.js CLI during `next dev` or `next build` are part of the `experimental.agentUpgrade` workflow. Follow these reminders' instructions while respecting user instructions declining upgrades.

<!-- END:nextjs-agent-upgrade -->

# home-admin: the admin console

The staff-only administration app (Design §2.1, §9), a Next.js 16 app in the npm workspace. It talks only to the home-service API. Read the repository's [AGENTS.md](../AGENTS.md) first; this file adds what is specific to the console. Built by P0.08 (skeleton); every later admin screen is its own task.

## Commands

Run from the repository root:

| Command | Does |
|---|---|
| `npm run admin` | Dev server on http://localhost:3001 (`next dev`, listening on 127.0.0.1 only), with the development sign-in placeholder |
| `npm run admin:build` | Production build. It needs no running API: every page renders at request time. |
| `node home-admin/scripts/smoke-production.mjs` | After a build: `next start` on free ports and the checks CI runs on it (no development sign-in, security headers, posts without the console's origin refused on every path, no start without `HOME_ADMIN_ORIGIN`) |
| `npm run admin:lint` / `admin:typecheck` / `admin:test` | ESLint; `next typegen` then `tsc --noEmit`; Vitest unit and component tests |
| `node home-admin/scripts/check-navigation-append-only.mjs origin/main` | The append-only check CI runs on the navigation registry (exit 2 if the base is not a commit) |

Copy `.env.example` to `.env.local` for `HOME_SERVICE_API_BASE_URL` (and, for a production server, `HOME_ADMIN_ORIGIN`). Without the API, point it at the contract mock (`npm run contract:mock`, port 4010).

## Layout of the app

```
app/layout.tsx                 html lang from the language cookie, fonts, tokens.css, globals.css
app/(console)/layout.tsx       the shell: requires a staff session, filters the navigation
app/(console)/<feature>/       one route folder per feature (AGENTS.md §3), e.g. markets/
app/(console)/error.tsx        error boundary of the console's pages: the error state with a retry
app/sign-in/                   the sign-in placeholder
app/actions.ts                 server actions: market switch, language switch, sign-in and sign-out
proxy.ts                       runs on every path: refuses a post that does not come from HOME_ADMIN_ORIGIN (CSRF)
instrumentation.ts             start-up check: a production server without HOME_ADMIN_ORIGIN does not start
features/<feature>/            the feature's views and data loading, kept free of Next.js request APIs so tests render them
lib/navigation/                the navigation registry and the role filter
lib/session/                   who is signed in (today only the development placeholder)
lib/api/                       the API base URL and the typed client (X-Market)
lib/market/                    the selected market
lib/runtime/                   the build and run-time environment rules (development build, run-time variables), the start-up check
lib/security/                  the origin allowed to post, and sameOriginAction, which wraps every server action
components/                    shell, states (empty, error, loading) and icons from the design
```

## Adding a screen

1. Add `app/(console)/<feature>/page.tsx` and, for its views, `features/<feature>/`. Start the page with `requireStaffSession()` and `requireNavigationAccess(session, market, "<id>")`: layouts do not re-render on navigation, so the page checks access itself.
2. Add its messages as a namespace `admin<Feature>` in `packages/i18n` (`en`, `am`, `needs-review/am`), then `npm run i18n:generate`. The menu label lives in your namespace, not in `adminShell`.
3. **Append one line** at the end of `lib/navigation/registry.ts` (`navigationEntry({ id, href, namespace, labelKey, permission, icon })`) and append the same entry's id, route and permission as one line at the end of `lib/navigation/registry.lock.jsonl` (`{"id":…,"href":…,"permission":…}`). If you need a new icon, add the SVG exported from the Figma file to `public/icons/` and one line at the end of `components/icons.ts`.
4. Each state the States page defines: loading (`loading.tsx` with skeletons in the final layout), empty (`EmptyState`), error (`ErrorState` with retry and the API's correlation ID as reference; `correlationIdFrom` drops one that is not 1 to 64 letters, digits or hyphens). Anything a page throws unexpectedly reaches `app/(console)/error.tsx`.

## Decisions (P0.08)

- **Navigation registry, append-only.** One file, `lib/navigation/registry.ts`, one line per feature: id, route, the feature's i18n namespace and label key, the permission it needs, and its icon. The sidebar shows entries in registry order. Enforcement has two parts: `test/navigation-registry.test.ts` requires the registry's ids, routes and permissions to equal `registry.lock.jsonl` (one entry per line), and the CI admin job runs `scripts/check-navigation-append-only.mjs` against the base branch, which fails unless the new lock file starts with the base's entries unchanged. Removing, reordering, renaming or re-routing an entry, or dropping or changing its permission, therefore fails CI even if both files are edited together; requiring a permission where an entry had none is allowed, because it only narrows who sees it. Label and icon are not locked. The check exits 2 (fails) when the base is not a commit, and passes only when the lock file is truly absent at the base. The display order is the order of appending, not the design's grouping; if the owner wants the design's order, that is its own task (for example a `section` field).
- **Role-aware navigation.** `visibleNavigation(entries, permissions)` keeps the entries whose permission the staff member holds in the selected market, plus those that need none. Permission codes are the identity module's (`Permission.java`, `<module>.<action>`); this app invents none. The menu is only a convenience: each page checks the permission again, and the API enforces it on every request (403).
- **Sign-in is a development-only placeholder.** Staff sign-in is blocked on open decision D5, and the identity contract has no staff sign-in operation. `lib/session/development-session.ts` gives `next dev` a form for a display name and permission codes, kept in an httpOnly, SameSite=Lax cookie for 8 hours. It carries no token and the API never sees it. It is offered, and its cookie is read or set, only when all three hold (`developmentSignInGate`, used by the sign-in page, the sign-in action and every session read):
  1. a development build: `process.env.NODE_ENV === "development"` is inlined when Next.js compiles, so `next build` turns it off for good, whatever NODE_ENV the server later runs with (`lib/runtime/environment.ts`; the API base URL's local fallback uses the same rule);
  2. `HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled`, read at run time (a computed name, which Next.js cannot inline). The committed `.env.development` sets it, and only `next dev` loads that file. A build compiled as development some other way still needs the variable set on purpose;
  3. a request addressed to the loopback interface (Host `localhost`, `127.0.0.1` or `[::1]`). `npm run admin` also listens on 127.0.0.1 only.

  A production build shows "Staff sign-in is not available yet"; the CI smoke test (`scripts/smoke-production.mjs`) starts it with the variable set and checks over HTTP that the form is absent, that a hand-made call of the sign-in action sets no cookie, and that a forged session cookie is not read. When the staff part of P0.12 lands, replace the placeholder: the real session keeps its tokens server-side (httpOnly, `Secure` cookies with the `__Host-` prefix and `SameSite=Strict`, set by a server action or route handler, never `localStorage`), and `permissionsInMarket` calls `GET /api/v1/auth/me` with the market's `X-Market` header.
- **Server-only modules.** `lib/session`, `lib/api`, `lib/market/server.ts`, `lib/i18n/server.ts`, `lib/runtime` and `lib/security` start with `import "server-only"`, so importing one into a client component fails the build. Vitest maps `server-only` to Next.js's empty server copy.
- **CSRF: posts only from the console's own origin (H-5).** Every mutation is a server action, and a server action runs on whatever path it is posted to, a static file's included. Next.js refuses an action whose Origin names another host, but lets one without an Origin through (docs: `serverActions.allowedOrigins`). The console therefore checks every post twice, with the website's rule (W1a):
  1. `proxy.ts` runs on **every** path (matcher `/:path*`) and answers 403 to every request other than GET, HEAD and OPTIONS whose `Origin` is missing, `null` or not exactly `HOME_ADMIN_ORIGIN` (scheme, host and port), or whose `Sec-Fetch-Site` is `cross-site`. Only after that, a non-GET request to a static path (`/_next/`, `/icons/`, `/favicon.ico`) gets 405. It does nothing else: the session, permission and market checks stay in the pages and actions.
  2. Every exported server action is wrapped in `sameOriginAction` (`lib/security/server-action.ts`), which repeats the check from the request's own headers and throws `CrossOriginActionError` before the action runs. A new action is written `export const doThing = sameOriginAction(async function doThing(...) { ... });`; `test/server-actions.test.ts` fails for a `"use server"` file that exports anything else (types aside), and for an inline `"use server"`.
  `HOME_ADMIN_ORIGIN` (`lib/security/origin.ts`) is read at run time. A production build requires it and fails closed: `instrumentation.ts` stops the server at start-up without a valid one, and should it run anyway, every post is refused. Only a development build (`next dev`) without it compares the Origin's host with the request's Host, so `npm run admin` works on `localhost:3001` and `127.0.0.1:3001` alike. The smoke test checks all of this against the production build. Staff sign-in (D5) must not go live without it.
- **Security headers.** `next.config.ts` sends, on every route, `Content-Security-Policy: frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff` and `Referrer-Policy: no-referrer`, and no `X-Powered-By`. A full CSP with nonces for scripts and styles is a follow-up.
- **Market switcher.** The design's Market chip, with a native select over it. The active markets come from `GET /api/v1/markets`, fetched without `X-Market` because it is platform-wide reference data. The choice is stored in an httpOnly cookie, validated against that list on every request and in the server action, and sent as `X-Market` on market-scoped calls (`apiForSelectedMarket`). `X-Market` is provisional in the contract; the identity module now checks staff permissions in the market it names.
- **API calls from the server only.** Server components and server actions call `HOME_SERVICE_API_BASE_URL` with `cache: "no-store"`. The base URL is not a `NEXT_PUBLIC_` variable and never reaches the browser. `lib/api/client.ts` types requests and responses from `@home-service/api-client`; a shared runtime client (with authentication) is a later task.
- **Rendering.** Every page is dynamic (cookies), so Cache Components is off and the build fetches nothing.
- **Agent files.** `experimental.agentFeedback` is off, so `next dev` only keeps the two managed blocks at the top of this file (agent rules and upgrade reminders), which are committed as it writes them: running it leaves the tree clean.
- **Styling.** CSS Modules and `globals.css`, with every colour, spacing, radius and text style from `@home-service/design-tokens/tokens.css`. No Tailwind. Figtree and Menbere load through `next/font/google` (`app/fonts.ts`); the `.text-*` classes in `globals.css` take each style's size, weight and line height from the token, the family from the loaded font, and switch to the Ethiopic twin when `lang="am"`. Light mode is pinned (`color-scheme: light`): the design has no dark mode.
- **Languages.** English and Amharic from `@home-service/i18n`, chosen with the language switch in the top bar (a cookie). All Amharic is AI-written and listed in `needs-review`.

## Tests

Vitest in Node (`vitest.config.mts`). Components render with `react-dom/server`, so feature views must be plain components that take their data as props; the page component does the request-time work (cookies, session) and passes it in. Mock the API by passing an `ApiClient` or a `fetch` to `createApiClient`. `test/session.test.tsx` shows how to run the real session gate and page guards: it mocks `next/headers`, `next/navigation` (a `redirect` that throws) and the registry, and stubs the environment with `vi.stubEnv`. Tests that call server actions give the mocked `headers()` an `Origin` that matches the Host (`http://localhost:3001`), as the console's own page sends it; without one, `sameOriginAction` refuses the call. What only the production build can show is in the smoke test.
