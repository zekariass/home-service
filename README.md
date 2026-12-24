# home-service

Managed home-services platform, kept in a single repository.

| Folder | What it is | Stack |
|---|---|---|
| [`home-mobile/`](home-mobile/) | Customer mobile app | Expo, React Native, TypeScript |
| [`home-website/`](home-website/) | Customer website | Next.js |
| [`home-service-api/`](home-service-api/) | Backend REST API | Spring Boot, Java 25 |
| [`contracts/`](contracts/) | OpenAPI contract of the API, and its tooling | OpenAPI 3.1 |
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
| `npm run install:all` | Install the mobile, website and contract-tooling dependencies |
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
| `npm run contract:lint` | Lint the OpenAPI contract (Redocly, rules in `contracts/redocly.yaml`) |
| `npm run contract:breaking` | Check the contract for breaking changes against `origin/main` (or the ref given after `--`), as CI does. It compares the working tree with the commit the branch started from, so `git fetch origin` first. |
| `npm run contract:mock` | Start a mock API (Prism) on `http://127.0.0.1:4010` that answers from the contract's examples |
| `npm run contract:bundle` | Bundle the contract into one file, `contracts/dist/openapi.yaml` (git-ignored) |
| `npm run scripts:test` | Test the repository scripts in `scripts/` |

Each app, and `contracts/`, manages its own dependencies and lockfile.

## API contract

The API's contract is the OpenAPI 3.1 description in [`contracts/openapi/`](contracts/openapi/) (Plan §1.4). Each backend module has its own file in `modules/`, named after the module (`markets.yaml`), and the root file `openapi.yaml` lists every module path with one `$ref` line. Components every module uses, such as problem details and the `X-Correlation-Id` and `X-Market` headers, are in `modules/shared.yaml`. A contract change is its own pull request, reviewed and merged before the implementation.

Four checks keep the contract and the code together:

- **The implementation matches the contract.** `ApiContractIntegrationTest` (in the `api` job) has springdoc derive an OpenAPI document from the running application's controllers and compares it with the contract: operations, parameters, request bodies, success statuses and response schemas, property by property. A controller change without the matching contract change fails it, with one line per difference. What springdoc cannot see (required properties, patterns, error responses, headers) is checked against real responses by each module's own contract tests, for example `MarketsContractIntegrationTest`. springdoc is a test dependency only; the deployed API does not serve its document.
- **The root file lists every module path** (`ContractLayoutTests`), and module files are named after backend modules.
- **Lint** (`npm run contract:lint`): among other rules, examples must match their schemas, operation IDs and component names must be unique across modules, and every operation documents a 4xx problem response.
- **No breaking change without a version bump** (`npm run contract:breaking`, oasdiff). A change that can break a client, such as a removed operation or property, a new required parameter or a response property that became optional, fails unless `info.version` in `openapi.yaml` gets a major bump (a minor bump while it is 0.x). Prefer a backwards-compatible change: add instead of changing, and deprecate before removing.

For frontend work, `npm run contract:mock` serves the contract's examples on port 4010, so the apps can be built before the backend exists. Prism validates requests against the contract, and the `Prefer: code=404` request header selects another documented response.

## Continuous integration

GitHub Actions ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs on every pull request and every push to `main`. The jobs will become required status checks once the owner enables branch protection on `main` (task H.4, which should also require branches to be up to date before merging), so keep the job names stable:

| Job | Runs |
|---|---|
| `api` | `./mvnw -B -ntp verify` in `home-service-api/` on JDK 25, including the Testcontainers integration tests |
| `website` | `npm ci`, lint, typecheck (`next typegen` then `tsc --noEmit`) and build in `home-website/` |
| `mobile` | `npm ci`, `npx expo lint`, `npx tsc --noEmit` and `npx expo export --platform web` in `home-mobile/` |
| `migrations` | The script tests, then `scripts/check-migrations.mjs`: on a pull request against its base branch, on a push to `main` against `main` before the push |
| `contract` | `npm ci` in `contracts/`, the contract lint, the checker's tests, `scripts/check-contract.mjs` (breaking changes, against the same base as `migrations`) and a mock-server smoke test |
