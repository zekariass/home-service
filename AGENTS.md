# home-service: working rules for agents

home-service is a managed home-services platform. AI agents build it, often several at once, and the repository owner decides, reviews and merges. This file is the authoritative copy of the working rules. Read it at the start of every task.

| What | Where |
|---|---|
| **What** to build | [docs/HOME_SERVICE_DESIGN_REQUIREMENTS.md](docs/HOME_SERVICE_DESIGN_REQUIREMENTS.md), cited as "Design §n". It wins over everything else on product and architecture. |
| **In what order**, and the task list | [docs/IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md), cited as "Plan §n". Sections 1.2 to 1.7 explain why the rules below exist. |
| Your task | Its GitHub issue in `zekariass/home-service`, or the row in Plan §4 or §5 if the issue doesn't exist yet |
| Terms | Design, Appendix A (glossary) |

## 1. At the start of every task

1. Read the task card: its goal, "done when", "owns paths" and "depends on". Check that every dependency is merged and every owner decision it needs is recorded (Plan §3). If not, stop and say so.
2. Read the design sections the task cites, not just the task row.
3. Read the reference module (Section 6) and copy its structure.
4. If you touch an app folder, read that app's own `AGENTS.md` as well: `home-mobile/AGENTS.md` (Expo) and `home-website/AGENTS.md` (Next.js). Their framework versions differ from most training data.

## 2. Rules

1. **Read before writing.** Task card, cited design sections and reference module first.
2. **Stay inside the task.** Change only the paths the task owns. Anything else you find is needed goes into the pull request description under "Follow-ups", not into the diff.
3. **Never invent business rules.** If the design doesn't settle a price, money, legal, safety or privacy question, stop. Record the question (Section 5), build the rest behind a clearly named placeholder, and say so in the pull request. A plausible guess here is the most expensive mistake you can make.
4. **Contract first.** An API change starts with a change to the OpenAPI contract, which is reviewed and merged before the implementation (Plan §1.4).
5. **Tests prove behaviour.** Each acceptance criterion has at least one test that fails without the change. A test that cannot fail is not a test.
6. **Follow the reference module.** If you think a better pattern exists, propose it as its own task. Don't introduce it inside a feature.
7. **Check the framework version.** Spring Boot 4, Java 25, Expo SDK 58 and Next.js 16 have changed. Read the versioned documentation before using an API, and confirm that a library supports these versions before adding it.
8. **No secrets.** Never commit credentials, tokens or keys. Local work uses fake adapters, and sandbox keys come from `.env` files, which git ignores. You never need production credentials.
9. **CI decides.** A task is not done until CI is green on its pull request.

## 3. Parallel work: who owns which files

Several agents work at the same time, each on its own branch and git worktree. These rules keep their changes apart:

| Hotspot | Rule |
|---|---|
| Branches | One branch and worktree per task: `task/<ID>-<slug>`, for example `task/P1.C1-candidate-search`, created from the latest `main`. Rebase on `main` before review. Keep it short-lived. |
| Database migrations | Flyway, one folder per module: `db/migration/<module>/`. Timestamp versions, for example `V20261223_1430__assignment_holds.sql`. Never edit a merged migration. When rebasing, rename your migration if needed so its timestamp is later than every migration on `main`. Repeatable (`R__`) migrations and Flyway callbacks are not used; the CI check rejects them. |
| API contract | One file per module under `contracts/openapi/modules/`. Edit only your module's file. |
| Backend code | Your module's package only (Section 6). Call other modules only through their published API. The boundary test fails the build otherwise. |
| Translations | One message file per feature namespace and language, for example `packages/i18n/am/checkout.json`. |
| Admin and website routes | Add your own route folder. The shared navigation list is append-only: add one line, never reorder. |
| `pom.xml` and `package.json` | You may add a dependency your task needs. Never remove or upgrade another module's dependency. Resolve conflicts by rebasing. |
| Seed data | Platform reference data and launch market configuration are Flyway migrations in the owning module's folder: one for platform-wide data and one per market, for example `markets/V20261223_1002__markets_ethiopia.sql`, with fixed UUIDv7 IDs. Every environment, tests included, then has the same configuration, and its history is versioned and reviewed like the schema. To change seeded data, add a migration; never edit a merged one. Label illustrative values (Design §5.2) in the migration. |

Some of these folders don't exist yet. The Phase 0 task that creates each one is listed in Plan §4.

## 4. Branches, commits and pull requests

- Never commit to `main` directly, never force-push a branch you didn't create, and never merge your own pull request. The owner merges.
- Commit messages start with the task ID: `P0.05: Add Money with currency exponent and rounding`. Add the attribution trailer your tool requires.
- Pull requests are squash-merged, one per task. Use this description:

```markdown
**Task:** <ID> <title> (link to issue)
**Design sections:** §…
### What changed
### How it was tested
### Open questions
<!-- Questions you stopped on (rule 3), each with the placeholder you used. "None" if none. -->
### Follow-ups
<!-- Work outside this task's paths that you found is needed. -->
```

- Pull requests that touch money (pricing, invoices, payments, ledger, pay rules, payouts), identity and access, personal data or safety features carry the `critical` label. They get a security review, and the owner reads them line by line.

## 5. When you have to stop and ask

1. Write the question in the task's GitHub issue (or the pull request if there is no issue), with the design section that leaves it open and the options you see.
2. In code, mark the placeholder with a comment that starts `OPEN-QUESTION:` and links the issue, so it can be found with a search.
3. Keep the placeholder obviously provisional. For example, use a named configuration value labelled "illustrative" rather than a hardcoded number.
4. List the question in the pull request under "Open questions".

## 6. Backend modules

The backend is a modular monolith (Design §2.3, §15.2) in `home-service-api/`, root package `com.homeservice.api`. Task P0.04 creates one package per module:

| Package | Module (Design §15.2) |
|---|---|
| `shared` | Shared kernel and infrastructure used by every module: money, IDs, clock, market scoping, events, outbox, timers, webhook inbox |
| `identity` | Identity and access |
| `markets` | Market configuration (the reference module, built by P0.05) |
| `customer` | Customer |
| `provider` | Provider |
| `training` | Training |
| `catalogue` | Service catalogue |
| `pricing` | Pricing |
| `scheduling` | Scheduling and agreements: one-time orders, recurring plans and placements, their schedules, occurrences and change requests |
| `booking` | Booking: requests and offers |
| `assignment` | Provider assignment |
| `fulfilment` | Fulfilment |
| `billing` | Billing and payments |
| `ledger` | Ledger and payouts |
| `promotions` | Promotions and referrals |
| `support` | Reviews, support and safety |
| `communications` | Notifications and communications |
| `administration` | Administration and audit |

**Decision (P0.04): agreements live in `scheduling`.** The agreement records of Design §4.3 (one-time orders, recurring plans and placements, their schedules, occurrences and change requests) belong to the `scheduling` module. `booking` holds requests and offers; accepting an offer creates the agreement through `scheduling`'s published API, never by writing its tables.

### Building a backend module

Copy the `markets` module (`home-service-api/src/main/java/com/homeservice/api/markets/`) and its tests. Design §15.3 to §15.5 and §15.9 are the rules behind these steps.

1. **Package layout.** Only the base package is visible to other modules. Sub-packages are internal, and `ModularityTests` fails the build if another module uses them. Other modules call your service; they never touch your repositories or tables.

   ```
   <module>/package-info.java    @ApplicationModule and @NullMarked; says what is published
   <module>/<Thing>Service       published API: the application service (public)
   <module>/<Thing>View          published records the service returns (never entities)
   <module>/<Thing>NotFoundException  published exceptions, with @ResponseStatus
   <module>/<Thing>Views         package-private entity-to-view mapping
   <module>/persistence/         internal: <Thing>Entity classes and Spring Data repositories
   <module>/web/                 internal: @RestController and its request/response records
   ```

2. **Contract first** (rule 4). Write the paths, schemas, examples and problem responses in `contracts/openapi/modules/<module>.yaml`, and add one `$ref` line per path to `contracts/openapi/openapi.yaml`. Shared problem responses and headers are in `modules/shared.yaml`. `ApiContractIntegrationTest` fails when an implemented `/api` endpoint and the contract differ. Add a `<Module>ContractIntegrationTest` like `MarketsContractIntegrationTest`, which checks real responses against the schemas.

3. **Migrations.** Use `db/migration/<module>/V<yyyyMMdd>_<HHmm>__<module>_<what>.sql`, with plural snake_case table names. A business table has `id uuid` primary key, `market_id uuid NOT NULL REFERENCES markets (id)`, `version bigint`, and `created_at`/`updated_at timestamptz`. Store money as `<name>_amount numeric(19,4)` plus `<name>_currency char(3) REFERENCES currencies (code)`. Give a reference code the column `reference varchar(16)` with `UNIQUE (market_id, reference)`. Foreign keys stay within one market, except to platform reference data (currencies, languages, markets). Hibernate validates the schema at start-up. Test-only tables go in `src/test/resources/db/test-migration/`.

4. **Entities.** A business entity extends `shared.persistence.MarketScopedEntity`. Only platform reference data extends `BaseEntity` directly. Both give a UUIDv7 ID, an optimistic-lock version, and created and updated times from the `Clock`. Give each entity a protected no-argument constructor for JPA and a public constructor with the required fields, never the market. Use named mutators (`rename`), not setters. Keep associations lazy and fetch them with `@EntityGraph`. Map time zones as `ZoneId`. Embed `Money` with an `@AttributeOverride` for each of its two columns (see `PricedTestItem` in the tests). **Money enters an entity only through a constructor or mutator that calls `money.requireAligned(currency)`**, after the caller has rounded with `MoneyRounding`. The column only guards its own 4 decimal places; it would store ETB 14.9985 or UGX 85000.5 as they are.

5. **Market scoping.** `market_id` is Hibernate's `@TenantId`, with `shared.market.MarketScope` as the current market. Every JPA query, load by ID and bulk update is restricted to that market, and an insert gets it automatically. Repository methods therefore take no market parameter. Without a current market, scoped queries return nothing and inserts throw `MarketScopeRequiredException`.
   - API requests get their market from the `X-Market` header. This is provisional: P0.12 ties it to the signed-in user's permissions.
   - Jobs, event handlers and tests call `MarketScope.run(marketId, ...)` or `MarketScope.call(...)` **before** the transaction starts. Entering a different market inside a transaction throws. A controller whose path names the market (like `GET /api/v1/markets/{code}/cities`) is such an entry point too.
   - **Published services never enter a market scope.** They work in the caller's, and throw `MarketScopeRequiredException` when they need one and there is none (see `MarketService.findActiveCities`).
   - **Other threads do not inherit the scope.** That covers `@Async` methods, async MVC dispatch (`Callable`, `DeferredResult`) and asynchronous event listeners. Without a scope, reads return nothing *silently*, so such code enters the scope again from the market ID it was given; events carry a `marketId` for this (P0.10 relies on it).
   - **jOOQ, `JdbcClient` and native queries are not scoped.** Add `market_id = :marketId` yourself, with `MarketScope.require()` as the value. `CityScopingIntegrationTest` proves the scoping and documents this gap. On a repository of a market-scoped entity, `NativeQueryScopingTests` fails the build for a native query without a `UUID marketId` parameter used as `:marketId`. A query that really must span markets carries `@UnscopedQuery(reason = "...")`, which reviewers check.

6. **Money, IDs, time and references** (all in `shared`).
   - `Money`: never `double`. Arithmetic is exact, mixing currencies throws, and rounding is explicit through `MoneyRounding` (a rounding mode plus the currency's minor unit or an increment). Get exponents from the injected `CurrencyDefinitions`, never from `java.util.Currency`. Call `requireAligned` before storing an amount. No module has a default rounding mode or increment (open question).
   - **Money never goes into a request or response record.** Serialised directly, it exposes its accessors and sends the amount as a JSON number. Use `MoneyAmount.of(money, currency)`, contract schema `MoneyAmount` in `modules/shared.yaml`, for example `{"amount": "1250.00", "currency": "ETB"}`. Its amount is a string with exactly the currency's decimals. `MoneyBoundaryTests` fails the build when a `..web..` type holds a `Money`.
   - IDs: UUIDv7, from `BaseEntity` or `UuidV7.next()`.
   - Time: inject `Clock`. `ClockUsageTests` fails the build on `Instant.now()`, `new Date()`, `Calendar.getInstance()` and similar, and on Hibernate's `@CreationTimestamp`/`@UpdateTimestamp`.
   - References: `ReferenceCodeFormat.withPrefix("XX")` plus `ReferenceCodeGenerator.next(format, code -> repository.existsByReference(code.value()))`. If a concurrent insert takes the same code, the unique constraint fails that transaction; nothing retries it automatically. Not for invoice numbers (D6).

7. **Service.** A public `@Service` with `@Transactional(readOnly = true)` reads and `@Transactional` writes. It maps entities to views by hand and throws the module's exceptions. It tells other modules what happened through events (see "Events, timers and webhooks" below).

8. **Web.** A package-private `@RestController` under `/api/v1/...` calls only the module's service. It returns response records that map views by hand with a static `from` method, and lists are wrapped as `{ "items": [...] }`. For errors, throw an exception annotated with `@ResponseStatus`; `GlobalExceptionHandler` turns it into an RFC 9457 problem with the correlation ID. Never build error bodies by hand. Every request is denied unless `TemporarySecurityConfiguration` permits it, until P0.12.

9. **Tests.**

   | Name | What |
   |---|---|
   | `*Tests` | Unit tests, no Spring context. Service logic with mocked repositories (`MarketServiceTests`), mapping (`MarketResponseTests`), value types. |
   | `*IntegrationTest` | `@IntegrationTest`: the full app with PostgreSQL in a container. Covers scoping (`CityScopingIntegrationTest`), seeded data through the service (`MarketsReferenceDataIntegrationTest`), HTTP status, exact JSON, problems and correlation header (`MarketControllerIntegrationTest`), and the contract (`MarketsContractIntegrationTest`). |

   Integration tests share one context and database, so delete the rows a test creates in `@AfterEach`, and don't add `@MockitoBean`. Don't use `@DataJpaTest`: it leaves out the market-scoping configuration. Fix time with the injected `TestClock`, and release it afterwards.

### State machines, history and audit

Every status domain (Design §8.5) is one transition table, and every status change goes through it. Never set a status field directly.

1. **Define the table** in your module with the engine in `shared.statemachine`: a state enum, an event enum, a context record for the guards, and one `TransitionTable` constant built row by row with `.transition(from, event, to)`, `.allowedActors(...)`, `.guard(Guard.of("name", predicate))` and `.sideEffects(SideEffect.named("name"))`. Each (state, event) pair has at most one row; if the outcome depends on a condition, use two events. The sample is `SampleDoor` in the test sources.
2. **Apply transitions inside your transaction:** in your application service, in one `@Transactional` method, call `TABLE.apply(currentStatus, event, actor, context)`. It throws `TransitionRejectedException` (with a `reason()`: no such row, actor not allowed, or guard failed) or returns a `TransitionResult`. Then store `result.to()` on your record, call `StatusHistory.recordTransition(recordType, recordId, marketId, result, source, reason, occurredAt)` from the `administration` module, and run or publish `result.sideEffects()`. When you create a record, record its initial status with `StatusChange.created(...)`: a record's history must start with it. The history requires the active transaction, so the status and its history row commit or roll back together. It throws `StatusHistoryConflictException` for a transition that doesn't continue the record's history, including the second of two concurrent transitions. That protects the history, not your record, so **also version (optimistic locking) or lock the record** you change. Read the time from the injected `Clock`. Like every published service, `StatusHistory` and `AuditLog` work in your market scope: the `marketId` you pass must be `MarketScope.require()`, entered before the transaction starts. Only the audit log's platform chain (`marketId` null) works without a scope.
3. **Test the table** with a `@TestFactory` that returns `TransitionTableTestFactory.forTable(TABLE, fixtures).executor(...).tests()`, where the executor runs each case through your service: it creates a record in the `from` state, applies the event, and returns the result or lets the rejection through. The factory generates a test for every row, every guard, every disallowed actor type and every (state, event) pair without a row. Without `.executor(...)` the tests only exercise the engine against your fixtures. `StatusHistoryIntegrationTest` shows the pattern.
4. **Audit high-impact administrative and financial actions** (Design §15.5; for example the maker-checker actions of §9.2: refunds, payout batches, pricing changes, enhanced-tier assignment overrides and manual payment-status changes) with `AuditLog.append(new AuditRecord(actor, action, targetType, targetId, marketId, details))` in the same transaction. Entries are hash-chained per market, `AuditLog.verifyChain(marketId)` detects a changed or deleted entry (and, given an `AuditChainAnchor` stored earlier outside the database, entries removed from the end), and the correlation ID comes from the MDC. Details are JSON after redaction: credential-like keys are masked automatically, and a module adds an `AuditDetailsRedactor` bean for anything else it must not keep. Keep audited transactions short, because appends to one market's chain wait for each other. If one transaction appends to several chains, append to market chains first (in ascending market ID order) and to the platform chain last, so two such transactions can't deadlock.

Both tables are append-only: the database rejects `UPDATE`, `DELETE` and `TRUNCATE`. Tests therefore can't delete their rows in `@AfterEach`. Use fresh record IDs (`UuidV7.next()`), make assertions relative to the current chain head, and tamper only inside a transaction that rolls back (see `AuditLogIntegrationTest`).

### Events, timers and webhooks

How modules use the `shared` module's async APIs (Design §15.8). The package documentation of `shared.events`, `shared.timers` and `shared.inbox` has the details.

- **Events:** publish a record implementing `MarketEvent` (a `UuidV7` event ID, the `marketId` from `MarketScope.require()`, other IDs, no personal data), or `PlatformEvent` only if it belongs to no market, with `ApplicationEventPublisher` inside your transaction; it is delivered after commit, never after a rollback. Listen with `@ApplicationModuleListener`; the listener runs in the event's market, entered before its transaction. Delivery is at least once, so record the listener's work with `ProcessedEvents.processOnce(...)`. That makes its database effects happen once, not calls to outside systems: an SMS, push or gateway call uses the event ID as the provider's idempotency key, or follows a dispatch record committed before the call.
- **Timers:** business deadlines use `Timers.schedule(...)` in the same transaction as the change, never `@Scheduled`. An idempotency key names one deadline: repeating it returns the existing timer in its current status, and a cancelled timer comes back with `Timers.reschedule(...)`. A timer belongs to the current market, which `Timers` requires; it sees and changes only that market's timers, and `Timers.platformWide()` is the explicit view for timers of no market. Take the due time from stored data, since a repeated key compares it exactly. One `TimerHandler` bean per action runs it in that market, entered before the handler's transaction; it re-checks the record's state, throws to retry, and stays short: it holds a row lock and a connection while it runs, and the transaction timeout cannot interrupt a slow outside call, so outside calls go through a dispatch record or a listener.
- **Webhooks:** the controller verifies the signature and rejects requests whose signed timestamp is outside the tolerance (replay protection, built with each gateway adapter in P0.28), then calls `WebhookInbox.store(...)` with the provider's per-event ID and the market it resolved (required), and answers 2xx. One `WebhookHandler` bean per source, tolerant of duplicates and late or out-of-order events; a `WebhookRedactor` for sensitive fields.

## 7. Conventions

- **Domain terms** use the design document's words and spelling, in code as well as in docs, for example `catalogue`, `fulfilment` and `occurrence`.
- **Money** is never a floating-point number. Use `BigDecimal` with an ISO 4217 currency code, through the shared `Money` type once P0.05 adds it. The backend calculates every price, fee and earning. Clients only display them.
- **Time:** store instants in UTC, together with the IANA time zone of the service location. Read the current time from an injected `Clock`, never directly, so tests can control it.
- **IDs** are UUIDv7. Customer-facing references (order, invoice and request numbers) are separate, short, readable codes for each market.
- **Market scoping:** every business table has a `market_id`, and queries are scoped to one market by default.
- **User-facing text** is never hardcoded. Write it in English and Amharic. Mark AI-written Amharic `needs-review` until a native speaker has checked it.
- **Personal data** never goes into logs, test fixtures or examples. Use obviously fake names, numbers and addresses.
- **Sample prices** are labelled illustrative (Design §5.2).

## 8. Definition of done

- Every acceptance criterion is met, each with a test that fails without the change.
- CI is green: build, unit and integration tests, module boundary test, contract check, lint and typecheck.
- The contract, migrations and seed data are included where the task needs them.
- User-facing strings are externalised in English and Amharic.
- No secrets, personal data or tokens appear in code, logs or fixtures.
- Open questions are listed in the pull request, not silently resolved.

## 9. Commands

Run these from the repository root (see [README.md](README.md)):

| Command | Does |
|---|---|
| `npm run install:all` | Install everything: `npm install` at the root, then the contract tooling (`npm --prefix contracts install`), which `contract:*` and `api-client:*` need |
| `npm install` | Install every JavaScript app and package (one npm workspace, one root `package-lock.json`). Always from the root; `npm install <name> -w <workspace>` adds a dependency, and in `home-mobile/` use `npx expo install <name>`. |
| `npm run dev:api` | Start the local services (Docker Compose) and then the API |
| `npm run infra:up` / `infra:down` / `infra:reset` | Start, stop, or stop and delete the local services |
| `npm run api` / `api:test` / `api:build` | Run, test or package the API. Tests need Docker and start their own containers. |
| `npm run web` / `web:build` / `web:lint` / `web:typecheck` | Run, build, lint or typecheck the website |
| `npm run mobile` / `mobile:lint` / `mobile:typecheck` | Start the Expo dev server, or lint or typecheck the mobile app |
| `npm run packages:typecheck` / `packages:test` | Typecheck or test the shared packages in `packages/` |
| `npm run i18n:check` | Check the message catalogue in `packages/i18n`: every English key exists in Amharic, valid ICU, same arguments, every Amharic message either `needs-review` or reviewed, `src/catalog.ts` current |
| `npm run i18n:generate` | Regenerate `packages/i18n/src/catalog.ts` after adding a namespace (on a merge conflict there, regenerate) |
| `npm run i18n:needs-review` / `i18n:mark-reviewed -- am/<namespace> <key>...` | List the Amharic messages marked `needs-review`, or record a native speaker's review |
| `npm run check:react` | Check that the workspace installs `react` and `react-dom` exactly once |
| `npm run check:migrations` | Check your migrations against `origin/main`, as CI does: merged migrations unchanged, new ones correctly named and later than every migration on `main`. It compares committed `HEAD` with the `origin/main` you last fetched, so commit and run `git fetch origin` first. |
| `npm run contract:lint` | Lint the OpenAPI contract in `contracts/openapi/` (Redocly, rules in `contracts/redocly.yaml`) |
| `npm run contract:breaking` | Check the contract for breaking changes against `origin/main` (or the ref given after `--`), as CI does. A breaking change fails unless `info.version` in `contracts/openapi/openapi.yaml` gets a major bump (a minor bump while it is 0.x). A changed `operationId` is breaking. To remove an operation, deprecate it first with an `x-sunset` date (README, "API contract"). |
| `npm run contract:mock` | Start a mock server (Prism) on `http://127.0.0.1:4010` that answers from the contract's examples, for frontend work |
| `npm run contract:bundle` | Bundle the contract into one file, `contracts/dist/openapi.yaml` |
| `npm run api-client:generate` / `api-client:check` | Regenerate the TypeScript API types (`packages/api-client/src/generated/openapi.ts`) from the contract, or check that they are current, as the `contract` CI job does. Needs the contract tooling (`npm run install:all`, or `npm --prefix contracts ci`). Commit the regenerated file with every contract change; on a merge conflict there, regenerate. |
| `npm run scripts:test` | Test the repository scripts in `scripts/` |

For the mobile app, also run `npx expo lint` inside `home-mobile/` and `npm run mobile:typecheck` (it writes the git-ignored `expo-env.d.ts`, then runs `tsc --noEmit`) before declaring a task done. The API build needs `JAVA_HOME` pointing at JDK 25. **The Docker Compose stack is shared by every worktree on the machine**: verify your work with `npm run api:test` (Testcontainers gives each run its own database), never by running against the Compose database, and never run `infra:reset`. Integration tests are annotated with `@IntegrationTest` (`home-service-api/src/test/java/com/homeservice/api/IntegrationTest.java`), which starts PostgreSQL with PostGIS and Redis through Testcontainers, uses the `test` profile and shares one cached context across test classes. Don't add `@SpringBootTest` with your own container setup. CI (`.github/workflows/ci.yml`) runs the jobs `api`, `website`, `mobile`, `packages`, `migrations` and `contract` on every pull request; all must pass (rule 9). The `api` job also checks that the implemented API matches the contract (`ApiContractIntegrationTest`), so a controller change without its contract change fails it. Run the matching commands above before pushing. Later Phase 0 tasks add the other apps, and update this table and the CI jobs when they do.

## 10. Task card template

When you pick up a task whose issue has only the plan's one-line row, expand it into this card first:

```markdown
## <ID> <title>
**Design sections:** §…
**Depends on:** …            **Blocked by decisions:** …
**Owns paths:** …            **Must not change:** …
### Goal
### Deliverables
### Done when (acceptance criteria, each with a test)
### Out of scope
### Open questions (stop-and-ask items, Section 5)
```

## 11. Changing these rules

Rule changes are their own pull request, approved by the owner. Don't change this file as a side effect of a feature task.
