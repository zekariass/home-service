# home-admin

The home-service admin console (Design §9), a Next.js 16 app. Read [AGENTS.md](AGENTS.md) for how it is built and the decisions behind it.

From the repository root:

```bash
npm install                 # once, at the root (one workspace, one lockfile)
cp home-admin/.env.example home-admin/.env.local
npm run admin               # http://localhost:3001
```

`npm run admin:build`, `admin:lint`, `admin:typecheck` and `admin:test` build, lint, typecheck and test it.

Staff sign-in is not available yet (open decision D5). In `npm run admin` the sign-in page offers a development-only placeholder: enter a display name and, optionally, permission codes to see the navigation a staff member with those permissions would see. A production build has no such form.

To see data without the API, start the contract mock (`npm run contract:mock`) and set `HOME_SERVICE_API_BASE_URL=http://127.0.0.1:4010`.
