# home-service

Managed home-services platform, kept in a single repository.

| Folder | What it is | Stack |
|---|---|---|
| [`home-mobile/`](home-mobile/) | Customer mobile app | Expo, React Native, TypeScript |
| [`home-provider/`](home-provider/) | Provider app (skeleton: navigation shell, Amharic first, API client, offline cache) | Expo, React Native, TypeScript |
| [`home-website/`](home-website/) | Customer website | Next.js |
| [`home-admin/`](home-admin/) | Admin console for staff (skeleton: shell, market switcher, role-aware navigation, Markets page) | Next.js |
| [`home-service-api/`](home-service-api/) | Backend REST API | Spring Boot, Java 25 |
| [`contracts/`](contracts/) | OpenAPI contract of the API, and its tooling | OpenAPI 3.1 |
| [`packages/`](packages/) | Shared TypeScript packages for the JavaScript apps: [`i18n`](packages/i18n/) (English and Amharic messages), [`design-tokens`](packages/design-tokens/) (placeholder until the brand is decided), [`api-client`](packages/api-client/) (API types generated from the contract) and [`forms`](packages/forms/) (the form definition format; validator to come) | TypeScript |
| [`docs/`](docs/) | Design requirements and implementation plan | |

## Prerequisites

- Node.js 22 and npm
- JDK 25, with `JAVA_HOME` pointing at it. The Maven wrapper uses `JAVA_HOME`, not the `java` on your PATH, and the build stops with a clear message on an older JDK.
- Docker with Docker Compose, for PostgreSQL with PostGIS, Redis, the mail catcher and the object store, and for the API's integration tests (Testcontainers).

## Getting started

Everything at once, from the repository root (after `npm run install:all`):

```bash
npm run dev            # the local services, then the API, Admin, website and provider app
```

It needs Docker running and `JAVA_HOME` pointing at JDK 25. It first starts the local services (`npm run infra:up`) and waits for their health checks, then starts the four apps together, each line of output behind the app's name. None of the apps needs the API to start (Admin and the website call it per request, and Metro bundles the provider app when it is opened), so they don't wait for it. The script reports each app as ready once it answers, and prints a summary when all four do:

| App | Address | Ready when |
|---|---|---|
| API | http://localhost:8080 | `/actuator/health` answers 200 with status `UP` |
| Admin | http://127.0.0.1:3001 (loopback only) | `/sign-in` answers 200 |
| Website | http://localhost:3000 | `/` answers 200 |
| Provider app (Expo dev server, Metro) | port 8081, `exp://` address in the output | Metro's `/status` answers `packager-status:running`: Metro is up. The app itself is bundled only when a device or emulator opens it, so this doesn't show that it bundles (`npm run provider:export` and the `provider` CI job check that) |

The ports are fixed. If one is taken, the command says which and starts nothing. The Expo server runs without key shortcuts or prompts, because its output is piped; open the app from the `exp://` address it prints, or run `npm run provider` in its own terminal to use the shortcuts (`a` for the Android emulator).

**To stop it,** press Ctrl+C. Every app it started gets time to shut down (30 seconds, then it is killed), with its child processes, such as the API's JVM. If an app hangs, press Ctrl+C again (more than a second later) to kill everything at once. It exits with status 130 after Ctrl+C. It also stops everything when any app exits with an error, and shows that app's last lines. The local services keep running; `npm run infra:down` stops them.

If the script itself fails, it kills the apps before it exits. Only a forced kill of the script (`kill -9`, or ending the task in Task Manager) leaves them running; then stop them by hand, for example by closing whatever still listens on ports 8080, 3000, 3001 and 8081.

**From a git worktree,** `npm run dev` runs that worktree's API, so its Flyway migrations are applied to the shared Compose database that every worktree on the machine uses. Run it only from a branch whose migrations you want in that database; a migration that later changes before merging breaks the start of every other checkout (Flyway's checksum check). Tests don't have this problem: `npm run api:test` gets its own database. Options, after `--`: `--skip-infra` when the services are already running, `--dry-run` to print what would start, and `--smoke` for the CI mode (below). `npm run dev -- --help` lists them.

To run one app at a time instead:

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
| `npm run install:all` | Install the dependencies of every JavaScript app and package (`npm install` at the root), and of the contract tooling in `contracts/`. Use `npm ci` for a clean install from the lockfile, as CI does. |
| `npm run infra:up` | Start the local services and wait until they are healthy |
| `npm run infra:down` | Stop the local services, keeping their data |
| `npm run infra:reset` | Stop the local services and delete their data |
| `npm run dev` | Start the local services, then the API, Admin, website and provider app together (see "Getting started"); Ctrl+C stops the apps |
| `npm run dev:api` | Start the local services, then the API |
| `npm run mobile` | Start the Expo dev server |
| `npm run mobile:lint` / `mobile:typecheck` | Lint or typecheck the mobile app (the typecheck first writes the git-ignored `expo-env.d.ts`, as `expo start` would) |
| `npm run provider` | Start the provider app's Expo dev server |
| `npm run provider:lint` / `provider:typecheck` / `provider:test` | Lint, typecheck or test (Jest) the provider app |
| `npm run provider:export` | Bundle the provider app for Android (`expo export --platform android`), as CI does |
| `npm run web` | Start the website dev server |
| `npm run web:build` | Build the website |
| `npm run web:lint` / `web:typecheck` / `web:test` | Lint, typecheck or test the website |
| `npm run admin` | Start the admin console dev server on http://localhost:3001 (loopback only) (see [`home-admin/README.md`](home-admin/README.md)) |
| `npm run admin:build` | Build the admin console |
| `npm run admin:lint` / `admin:typecheck` / `admin:test` | Lint, typecheck or test the admin console |
| `npm run packages:typecheck` / `packages:test` | Typecheck or test every shared package in `packages/` |
| `npm run i18n:check` | Check the message catalogue: Amharic has every English key, valid ICU syntax, the same arguments |
| `npm run i18n:needs-review` | List the Amharic messages marked `needs-review` (written by AI, not yet checked by a native speaker) |
| `npm run i18n:generate` | Regenerate `packages/i18n/src/generated/` after adding a message namespace (on a merge conflict there, regenerate) |
| `npm run i18n:mark-reviewed -- am/<namespace> <key>...` | Record that a native speaker checked these Amharic messages |
| `npm run check:react` | Check that the workspace installs `react` and `react-dom` exactly once |
| `npm run api` | Run the API (the local services must be running) |
| `npm run api:test` | Run the API tests (needs Docker; starts its own containers) |
| `npm run api:build` | Package the API |
| `npm run check:migrations` | Check the Flyway migrations against `origin/main` (or the ref given after `--`): no merged migration changed, new ones named `V<yyyyMMdd>_<HHmm>__<description>.sql`, later than every migration on the base and at most 24 hours in the future. It compares committed `HEAD` with the last-fetched base, so commit and `git fetch origin` first. |
| `npm run contract:lint` | Lint the OpenAPI contract (Redocly, rules in `contracts/redocly.yaml`) |
| `npm run contract:breaking` | Check the contract for breaking changes against `origin/main` (or the ref given after `--`), as CI does. It compares the working tree with the commit the branch started from, so `git fetch origin` first. |
| `npm run contract:mock` | Start a mock API (Prism) on `http://127.0.0.1:4010` that answers from the contract's examples |
| `npm run contract:bundle` | Bundle the contract into one file, `contracts/dist/openapi.yaml` (git-ignored) |
| `npm run api-client:generate` / `api-client:check` | Regenerate the API types in `packages/api-client/src/generated/openapi.ts` from the contract, or check that they are current, as CI does. Needs the contract tooling (`npm run install:all`). |
| `npm run scripts:test` | Test the repository scripts in `scripts/` |

The website, the admin console, the mobile and provider apps and the shared packages share one lockfile (see "JavaScript workspace" below). `contracts/` keeps its own lockfile, and the API is built with Maven.

## JavaScript workspace

The website, the admin console, the mobile app, the provider app and `packages/*` form one [npm workspace](https://docs.npmjs.com/cli/using-npm/workspaces), declared in the root `package.json`, with **one lockfile**, the root `package-lock.json`. Install from the repository root, never inside an app (that would create a second lockfile). To add a dependency to one app or package, run `npm install <name> -w <workspace>` from the root; in the mobile and provider apps use `npx expo install <name>` inside `home-mobile/` or `home-provider/`, which picks SDK-compatible versions and updates the root lockfile.

The API types in `packages/api-client` are generated from the contract (`npm run api-client:generate`) and committed, so the apps compile without a generation step.

Apps depend on a shared package with `"@home-service/<name>": "*"` and import its TypeScript source directly, with no build step: Next.js 16 (Turbopack) compiles workspace packages itself, and Expo's Metro resolves workspaces without configuration since SDK 52. Two rules keep this working:

- **One React version.** Expo SDK 58 pins `react` and `react-dom` (19.3.0); every app uses exactly that version, so the workspace installs a single copy. Two copies of React break hooks at runtime. If two apps ask for different versions, npm quietly nests a second copy, and root `overrides` don't prevent it. `npm run check:react` (run in CI) fails when that happens.
- **Packages stay platform-neutral.** Code that only React Native needs goes in a `.native.ts` file next to the shared one, which Metro picks on Android and iOS (see `packages/i18n/src/plural-rules.native.ts`).

## API contract

The API's contract is the OpenAPI 3.1 description in [`contracts/openapi/`](contracts/openapi/) (Plan §1.4). Each backend module has its own file in `modules/`, named after the module (`markets.yaml`), and the root file `openapi.yaml` lists every module path with one `$ref` line. Components every module uses, such as problem details and the `X-Correlation-Id` and `X-Market` headers, are in `modules/shared.yaml`. A contract change is its own pull request, reviewed and merged before the implementation.

Four checks keep the contract and the code together:

- **The implementation matches the contract.** `ApiContractIntegrationTest` (in the `api` job) has springdoc derive an OpenAPI document from the running application's controllers and compares it with the contract. It compares operations, parameters, request bodies, success statuses and schemas, property by property. A controller change without the matching contract change fails it, with one line per difference. springdoc is a test dependency only; the deployed API does not serve its document.
  - *Responses* must match exactly, including which properties are guaranteed. A property is guaranteed when it is `required` and not nullable in the contract, and not `@Nullable` in the code. That is why controllers and the records they return must be in `@NullMarked` packages, which the test also checks.
  - *Requests* may be looser in the code, never stricter, so every request that follows the contract is accepted. A parameter or property may be a plain `String` where the contract has an `enum` or `format` and the controller validates it by hand. It may also lack a `required` flag or a limit. Any flag or limit the code declares must be the contract's: Bean Validation (`@NotNull`, `@NotBlank`, `@Size`, `@Min`, `@Max`, `@Pattern`) on the code side, and `required`, `minLength`, `maxLength`, `minimum`, `maximum` and `pattern` in the contract. A property the contract allows to be null must be `@Nullable`.
  - *External JSON Schemas* are opaque. Where the contract refers to a schema outside `contracts/openapi/`, such as `contracts/forms/form-definition.schema.json`, only whether the value is there (and, in a response, guaranteed) is compared, not its shape: the code handles such a document as a JSON tree, which springdoc cannot describe. External JSON Schemas are verified by the module's behaviour tests against real responses, for example `CatalogueContractIntegrationTest`.
  - *Not compared:* descriptions and examples, limits and patterns of responses, error responses, headers, response media types, integer and number formats (`int32`, `int64`), string formats other than `uuid`, `date` and `date-time`, and whether an optional response property is left out or sent as null. Each module's own contract tests check real responses for these, for example `MarketsContractIntegrationTest`.
- **The root file lists every module path exactly once** (`ContractLayoutTests`), and module files are named after backend modules.
- **Lint** (`npm run contract:lint`). Among other rules: examples must match their schemas, operation IDs and component names must be unique across modules, and every operation documents a 4xx problem response.
- **No breaking change without a version bump** (`npm run contract:breaking`, oasdiff). A change that can break a client fails unless `info.version` in `openapi.yaml` gets a major bump (a minor bump while it is 0.x). Breaking changes include a removed operation or property, a new required parameter, a response property that became optional, and a changed `operationId` (generated clients name their functions after it). Prefer a backwards-compatible change: add instead of changing, and deprecate before removing.
  - *Deprecation:* mark the operation `deprecated: true` with an `x-sunset` date (`YYYY-MM-DD`) at least 90 days ahead (30 for operations marked `x-stability-level: beta`). Remove it after that date. Deprecating without a sunset, a sunset inside the window, and removal before the sunset all fail the check. **The window is an open question for the owner:** 90 and 30 days are illustrative placeholders (`DEPRECATION_DAYS` in `scripts/check-contract.mjs`).

**Planned operations.** A contract task merges before its backend task (Plan §1.4), so its operations carry the vendor extension `x-implementation: planned` until they are implemented. Each check treats them as follows:

- *Implementation check* (`ApiContractIntegrationTest`): a planned operation that is not implemented is not a difference. A planned operation that *is* implemented fails the check ("implemented, but marked x-implementation: planned in the contract"), so the backend task removes the marker in the same pull request as the implementation. From then on the operation is compared like any other. "Implemented" means mapped in the test application context, so every controller must be loaded in the `test` profile, with a fake adapter if it needs one. An operation served by a controller that only some configurations load (`@ConditionalOnProperty`, `@Profile`) must never be marked planned: it would escape this check and the breaking-change check while it serves traffic. `ApiContractIntegrationTest` fails when an application controller is not loaded in the `test` profile.
- *Lint*: planned operations are linted like any other. The marker goes on operations, not path items, and `planned` is its only value (`scripts/contract-lint.test.mjs` tests both rules).
- *Breaking changes*: planned operations are left out of both sides of the comparison, because no deployed API serves them and no released client calls them. Changing or removing a planned operation is therefore not breaking. Removing the marker adds the operation. Marking an implemented operation as planned removes it, which is breaking.
- *Mock server*: Prism serves planned operations like any other, so frontends can be built against them first.

Once a merged frontend uses a planned operation, the breaking-change check still ignores changes to it, by design. What protects that frontend is the typecheck against the generated client (P0.07): a contract change that breaks the app then fails the app's build.

**A contract change comes with its regenerated TypeScript types.** Run `npm run api-client:generate` and commit `packages/api-client/src/generated/openapi.ts` with the contract; the `contract` job fails while it is out of date. On a merge conflict in that file, regenerate it.

For frontend work, `npm run contract:mock` serves the contract's examples on port 4010, so the apps can be built before the backend exists. Prism validates requests against the contract, and the `Prefer: code=404` request header selects another documented response.

## Continuous integration

GitHub Actions ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs on every pull request and every push to `main`. The jobs will become required status checks once the owner enables branch protection on `main` (task H.4, which should also require branches to be up to date before merging), so keep the job names stable:

| Job | Runs |
|---|---|
| `api` | `./mvnw -B -ntp verify` in `home-service-api/` on JDK 25, including the Testcontainers integration tests |
| `website` | Root `npm ci`, then lint, typecheck (`next typegen` then `tsc --noEmit`), tests, build, a production smoke test and the navigation append-only check of `home-website/` |
| `admin` | Root `npm ci`, then lint, typecheck, unit tests (Vitest) and build of `home-admin/`, a smoke test of the production build (`next start`: no development sign-in, security headers sent, posts without the console's origin refused with 403 on every path, no start without `HOME_ADMIN_ORIGIN`), and the append-only check of its navigation registry against the same base as `migrations` |
| `mobile` | Root `npm ci`, then `npx expo lint` in `home-mobile/`, `npm run mobile:typecheck` (writes `expo-env.d.ts`, then `tsc --noEmit`) and `npx expo export --platform web` |
| `provider` | Root `npm ci`, then `npx expo lint` in `home-provider/`, `npm run provider:typecheck`, `npm run provider:test` (Jest, including the shell rendered in Amharic) and `npx expo export --platform android` |
| `packages` | Root `npm ci`, then typecheck and test every package in `packages/`, the message catalogue check (`npm run i18n:check`) and the single-React check (`npm run check:react`) |
| `migrations` | The script tests, then `scripts/check-migrations.mjs`: on a pull request against its base branch, on a push to `main` against `main` before the push |
| `contract` | `npm ci` in `contracts/`, the contract lint, the checker's tests, `scripts/check-contract.mjs` (breaking changes, against the same base as `migrations`), a mock-server smoke test, and that the generated API types in `packages/api-client` are current |
| `smoke` | Root `npm ci` on JDK 25, then `npm run dev -- --smoke`: starts the Compose services and all four apps, waits until each answers (15-minute limit), then stops them all and checks that nothing is left running and no app port still answers. On failure it prints each app's last lines and uploads the full logs and the services' logs as the `smoke-logs` artifact |
