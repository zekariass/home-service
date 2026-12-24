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
| `npm run admin` | Dev server on http://localhost:3001 (`next dev`), with the development sign-in placeholder |
| `npm run admin:build` | Production build. It needs no running API: every page renders at request time. |
| `npm run admin:lint` / `admin:typecheck` / `admin:test` | ESLint; `next typegen` then `tsc --noEmit`; Vitest unit and component tests |
| `node home-admin/scripts/check-navigation-append-only.mjs origin/main` | The append-only check CI runs on the navigation registry |

Copy `.env.example` to `.env.local` for `HOME_SERVICE_API_BASE_URL`. Without the API, point it at the contract mock (`npm run contract:mock`, port 4010).

## Layout of the app

```
app/layout.tsx                 html lang from the language cookie, fonts, tokens.css, globals.css
app/(console)/layout.tsx       the shell: requires a staff session, filters the navigation
app/(console)/<feature>/       one route folder per feature (AGENTS.md §3), e.g. markets/
app/sign-in/                   the sign-in placeholder
app/actions.ts                 server actions: market switch, language switch, sign-in and sign-out
features/<feature>/            the feature's views and data loading, kept free of Next.js request APIs so tests render them
lib/navigation/                the navigation registry and the role filter
lib/session/                   who is signed in (today only the development placeholder)
lib/api/                       the API base URL and the typed client (X-Market)
lib/market/                    the selected market
components/                    shell, states (empty, error, loading) and icons from the design
```

## Adding a screen

1. Add `app/(console)/<feature>/page.tsx` and, for its views, `features/<feature>/`. Start the page with `requireStaffSession()` and `requireNavigationAccess(session, market, "<id>")`: layouts do not re-render on navigation, so the page checks access itself.
2. Add its messages as a namespace `admin<Feature>` in `packages/i18n` (`en`, `am`, `needs-review/am`), then `npm run i18n:generate`. The menu label lives in your namespace, not in `adminShell`.
3. **Append one line** at the end of `lib/navigation/registry.ts` (`navigationEntry({ id, href, namespace, labelKey, permission, icon })`) and append the same id at the end of `lib/navigation/registry.lock.json`. If you need a new icon, add the SVG exported from the Figma file to `public/icons/` and one line at the end of `components/icons.ts`.
4. Each state the States page defines: loading (`loading.tsx` with skeletons in the final layout), empty (`EmptyState`), error (`ErrorState` with retry and the API's correlation ID as reference).

## Decisions (P0.08)

- **Navigation registry, append-only.** One file, `lib/navigation/registry.ts`, one line per feature: id, route, the feature's i18n namespace and label key, the permission it needs, and its icon. The sidebar shows entries in registry order. Enforcement has two parts: `test/navigation-registry.test.ts` requires the registry's ids to equal `registry.lock.json`, and the CI admin job runs `scripts/check-navigation-append-only.mjs` against the base branch, which fails unless the base's lock file is a prefix of the new one. Removing, reordering or renaming an entry therefore fails CI even if both files are edited together. The display order is the order of appending, not the design's grouping; if the owner wants the design's order, that is its own task (for example a `section` field).
- **Role-aware navigation.** `visibleNavigation(entries, permissions)` keeps the entries whose permission the staff member holds in the selected market, plus those that need none. Permission codes are the identity module's (`Permission.java`, `<module>.<action>`); this app invents none. The menu is only a convenience: each page checks the permission again, and the API enforces it on every request (403).
- **Sign-in is a development-only placeholder.** Staff sign-in is blocked on open decision D5, and the identity contract has no staff sign-in operation. `lib/session/development-session.ts` gives `next dev` a form for a display name and permission codes, kept in an httpOnly, SameSite=Lax cookie for 8 hours. It works only when `NODE_ENV` is `development`: `next build` inlines `production`, so a production build neither offers nor reads it, and shows "Staff sign-in is not available yet". It carries no token and the API never sees it. When the staff part of P0.12 lands, replace it: the real session keeps its tokens server-side (httpOnly cookies set by a server action or route handler, never `localStorage`), and `permissionsInMarket` calls `GET /api/v1/auth/me` with the market's `X-Market` header.
- **Market switcher.** The design's Market chip, with a native select over it. The active markets come from `GET /api/v1/markets`, fetched without `X-Market` because it is platform-wide reference data. The choice is stored in an httpOnly cookie, validated against that list on every request and in the server action, and sent as `X-Market` on market-scoped calls (`apiForSelectedMarket`). `X-Market` is provisional in the contract; the identity module now checks staff permissions in the market it names.
- **API calls from the server only.** Server components and server actions call `HOME_SERVICE_API_BASE_URL` with `cache: "no-store"`. The base URL is not a `NEXT_PUBLIC_` variable and never reaches the browser. `lib/api/client.ts` types requests and responses from `@home-service/api-client`; a shared runtime client (with authentication) is a later task.
- **Rendering.** Every page is dynamic (cookies), so Cache Components is off and the build fetches nothing.
- **Styling.** CSS Modules and `globals.css`, with every colour, spacing, radius and text style from `@home-service/design-tokens/tokens.css`. No Tailwind. Figtree and Menbere load through `next/font/google` (`app/fonts.ts`); the `.text-*` classes in `globals.css` take each style's size, weight and line height from the token, the family from the loaded font, and switch to the Ethiopic twin when `lang="am"`. Light mode is pinned (`color-scheme: light`): the design has no dark mode.
- **Languages.** English and Amharic from `@home-service/i18n`, chosen with the language switch in the top bar (a cookie). All Amharic is AI-written and listed in `needs-review`.

## Tests

Vitest in Node (`vitest.config.mts`). Components render with `react-dom/server`, so feature views must be plain components that take their data as props; the page component does the request-time work (cookies, session) and passes it in. Mock the API by passing an `ApiClient` or a `fetch` to `createApiClient`.
