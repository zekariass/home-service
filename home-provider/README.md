# home-provider

The provider app of home-service (Design §7.1): an Expo SDK 58 app for providers' job offers, schedule, earnings, training and profile. Amharic first, built for low-end Android phones and slow networks.

This is the skeleton from task P0.09: the navigation shell, Amharic and English with the Ethiopic font, the API client, the encrypted offline cache, and a sign-in placeholder. Job offers and visit day come with P1.K1 and P1.K2. How it is put together, and the rules for changing it, are in [AGENTS.md](AGENTS.md).

## Run it

From the repository root:

```bash
npm ci                               # once, at the root (one workspace, one lockfile)
cp home-provider/.env.example home-provider/.env   # API address for the emulator, no secrets
npm run provider                     # Expo dev server; press "a" for the Android emulator
```

Everything the app uses is in Expo Go, so no development build is needed yet. The emulator reaches an API on the host at `http://10.0.2.2:8080` (`npm run dev:api`).

| Command (root) | Does |
|---|---|
| `npm run provider` | Start the Expo dev server |
| `npm run provider:lint` | Lint |
| `npm run provider:typecheck` | Typecheck |
| `npm run provider:test` | Unit and component tests (Jest) |
| `npm run provider:export` | Bundle for Android (`expo export --platform android`), as CI does |
