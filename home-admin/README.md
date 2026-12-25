# home-admin

The home-service admin console (Design §9), a Next.js 16 app. Read [AGENTS.md](AGENTS.md) for how it is built and the decisions behind it.

From the repository root:

```bash
npm install                 # once, at the root (one workspace, one lockfile)
cp home-admin/.env.example home-admin/.env.local
npm run admin               # http://localhost:3001
```

`npm run admin:build`, `admin:lint`, `admin:typecheck` and `admin:test` build, lint, typecheck and test it.

Staff sign-in is not available yet (open decision D5). In `npm run admin` the sign-in page offers a development-only placeholder: enter a display name and, optionally, permission codes to see the navigation a staff member with those permissions would see. It needs all three of: a development build (`next dev`), `HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled` at run time (set by the committed `.env.development`, which only `next dev` loads), and a request to `localhost` or `127.0.0.1`. The dev server listens on 127.0.0.1 only. A production build (`next build`, then `next start`) has no such form and ignores the placeholder's cookie even with the variable set; the CI smoke test checks this.

**Posts come only from the console's own origin.** Every server action is refused (403 from `proxy.ts`, on every path, and again inside the action) unless its `Origin` is exactly `HOME_ADMIN_ORIGIN` (scheme, host and port). A production server without `HOME_ADMIN_ORIGIN` refuses to start. `npm run admin` needs no setting: a development build without it accepts a post whose Origin names the request's own host. See AGENTS.md, "CSRF".

To see data without the API, start the contract mock (`npm run contract:mock`) and set `HOME_SERVICE_API_BASE_URL=http://127.0.0.1:4010`.
