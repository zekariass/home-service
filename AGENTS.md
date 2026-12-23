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
| Seed data | One file per module and market, for example `seed/et/catalogue.sql`. |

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

**Building a backend module:** P0.05 adds a step-by-step guide here, pointing at the `markets` reference module. Until then, follow Design §15.3 to §15.5.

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
| `npm run install:all` | Install the mobile and website dependencies |
| `npm run dev:api` | Start the local services (Docker Compose) and then the API |
| `npm run infra:up` / `infra:down` / `infra:reset` | Start, stop, or stop and delete the local services |
| `npm run api` / `api:test` / `api:build` | Run, test or package the API. Tests need Docker and start their own containers. |
| `npm run web` / `web:build` / `web:lint` | Run, build or lint the website |
| `npm run mobile` | Start the Expo dev server |
| `npm run check:migrations` | Check your migrations against `origin/main`, as CI does: merged migrations unchanged, new ones correctly named and later than every migration on `main`. It compares committed `HEAD` with the `origin/main` you last fetched, so commit and run `git fetch origin` first. |
| `npm run scripts:test` | Test the repository scripts in `scripts/` |

For the mobile app, also run `npx expo lint` and `npx tsc --noEmit` inside `home-mobile/` before declaring a task done. The API build needs `JAVA_HOME` pointing at JDK 25. **The Docker Compose stack is shared by every worktree on the machine**: verify your work with `npm run api:test` (Testcontainers gives each run its own database), never by running against the Compose database, and never run `infra:reset`. Integration tests are annotated with `@IntegrationTest` (`home-service-api/src/test/java/com/homeservice/api/IntegrationTest.java`), which starts PostgreSQL with PostGIS and Redis through Testcontainers, uses the `test` profile and shares one cached context across test classes. Don't add `@SpringBootTest` with your own container setup. CI (`.github/workflows/ci.yml`) runs the jobs `api`, `website`, `mobile` and `migrations` on every pull request; all must pass (rule 9). Run the matching commands above before pushing. Later Phase 0 tasks add the other apps, and update this table and the CI jobs when they do.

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
