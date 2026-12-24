# home-service

Managed home-services platform, kept in a single repository.

| Folder | What it is | Stack |
|---|---|---|
| [`home-mobile/`](home-mobile/) | Customer mobile app | Expo, React Native, TypeScript |
| [`home-website/`](home-website/) | Customer website | Next.js |
| [`home-service-api/`](home-service-api/) | Backend REST API | Spring Boot, Java 25 |
| [`docs/`](docs/) | Design requirements and implementation plan | |

## Prerequisites

- Node.js 22 and npm
- JDK 25, with `JAVA_HOME` pointing at it. The Maven wrapper uses `JAVA_HOME`, not the `java` on your PATH, and the build stops with a clear message on an older JDK.
- Docker with Docker Compose, for PostgreSQL with PostGIS, Redis, the mail catcher and the object store, and for the API's integration tests (Testcontainers).

## Getting started

```bash
npm run dev:api        # starts the local services, then the API on http://localhost:8080
```

Check it at `http://localhost:8080/actuator/health`: `db` and `redis` should both be `UP`. `npm run api` runs the API with the `local` profile. The API has no default profile on purpose, so a deployment that forgets to set one fails to start instead of running with local settings. When running it from an IDE, set the active profile to `local` and the working directory to `home-service-api/`. To change a local setting, copy `home-service-api/.env.example` to `home-service-api/.env`.

The local services use non-standard host ports, so they don't collide with other projects on the same machine:

| Service | Host port | Change with (root `.env`, see `.env.example`) |
|---|---|---|
| PostgreSQL with PostGIS | 55432 | `POSTGRES_PORT` |
| Redis | 56379 | `REDIS_PORT` |
| Mailpit (SMTP / web UI) | 51025 / 58025 | `MAILPIT_SMTP_PORT` / `MAILPIT_UI_PORT` |
| RustFS object storage, S3 API / console (bucket `home-service-files`, created by `object-storage-init`) | 59000 / 59001 | `OBJECT_STORAGE_PORT` / `OBJECT_STORAGE_CONSOLE_PORT` |

If you change a port, change the matching value in `home-service-api/.env` too.

## Commands

Run these from the repository root.

| Command | Does |
|---|---|
| `npm run install:all` | Install mobile and website dependencies |
| `npm run infra:up` | Start the local services and wait until they are healthy |
| `npm run infra:down` | Stop the local services, keeping their data |
| `npm run infra:reset` | Stop the local services and delete their data |
| `npm run dev:api` | Start the local services, then the API |
| `npm run mobile` | Start the Expo dev server |
| `npm run web` | Start the website dev server |
| `npm run web:build` | Build the website |
| `npm run web:lint` | Lint the website |
| `npm run api` | Run the API (the local services must be running) |
| `npm run api:test` | Run the API tests (needs Docker; starts its own containers) |
| `npm run api:build` | Package the API |
| `npm run check:migrations` | Check the Flyway migrations against `origin/main` (or the ref given after `--`): no merged migration changed, new ones named `V<yyyyMMdd>_<HHmm>__<description>.sql`, later than every migration on the base and at most 24 hours in the future. It compares committed `HEAD` with the last-fetched base, so commit and `git fetch origin` first. |
| `npm run scripts:test` | Test the repository scripts in `scripts/` |

Each app manages its own dependencies and lockfile.

## Continuous integration

GitHub Actions ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs on every pull request and every push to `main`. The jobs will become required status checks once the owner enables branch protection on `main` (task H.4, which should also require branches to be up to date before merging), so keep the job names stable:

| Job | Runs |
|---|---|
| `api` | `./mvnw -B -ntp verify` in `home-service-api/` on JDK 25, including the Testcontainers integration tests |
| `website` | `npm ci`, lint, typecheck (`next typegen` then `tsc --noEmit`) and build in `home-website/` |
| `mobile` | `npm ci`, `npx expo lint`, `npx tsc --noEmit` and `npx expo export --platform web` in `home-mobile/` |
| `migrations` | The script tests, then `scripts/check-migrations.mjs`: on a pull request against its base branch, on a push to `main` against `main` before the push |
