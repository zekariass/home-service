# home-mobile

The customer app of home-service (Design §2.1, §6): an Expo SDK 58 app for customers to find services, book and pay for help at home, and follow their bookings. Amharic and English, built for Android phones on slow networks, and for iOS.

This is the foundation from task P1.M0: the navigation shell, welcome with language and city, Home with the catalogue's categories from the API, Amharic and English with the Ethiopic font, the API client, the encrypted offline cache, the secure session layer and a sign-in placeholder. Sign-in, services, checkout, bookings and notifications come with P1.M1 to P1.M5. How it is put together, and the rules for changing it, are in [AGENTS.md](AGENTS.md).

## Run it

From the repository root:

```bash
npm ci                                            # once, at the root (one workspace, one lockfile)
cp home-mobile/.env.example home-mobile/.env      # API address for the emulator, no secrets
npm run mobile                                    # Expo dev server; press "a" for the Android emulator
```

Everything the app uses is in Expo Go, so no development build is needed yet. The emulator reaches an API on the host at `http://10.0.2.2:8080` (`npm run dev:api`), or the contract mock at `http://10.0.2.2:4010` (`npm run contract:mock`).

| Command (root) | Does |
|---|---|
| `npm run mobile` | Start the Expo dev server |
| `npm run mobile:lint` | Lint |
| `npm run mobile:typecheck` | Typecheck |
| `npm run mobile:test` | Unit and component tests (Jest) |
| `npm run mobile:export` | Bundle for Android (`expo export --platform android`), as CI does |
