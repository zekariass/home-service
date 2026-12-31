# home-service: Implementation Plan

| | |
|---|---|
| **Purpose** | How home-service gets built: the order of work, the tasks, how parallel AI agents work without colliding, and what only the owner can do. |
| **Builders** | Claude and other AI coding agents, several at a time where tasks are independent. The repository owner orchestrates, decides and reviews. There is no human engineering team. |
| **Source of truth for *what* to build** | [HOME_SERVICE_DESIGN_REQUIREMENTS.md](HOME_SERVICE_DESIGN_REQUIREMENTS.md) (v2.3), cited below as "Design §n". This plan covers *how* and *in what order*. Where they disagree, the design document wins, and this plan is corrected. |
| **Planning approach** | Phase 0 and Phase 1, the complete launch (owner decision of 2026-12-24: "There is no middle launch. I need the complete system."), are planned task by task. Phases 2 (further markets, Uganda first) and 3 (Scale) are planned at milestone level and re-planned in detail when the launch is done. |
| **Version** | 1.4 (December 2026): D1 to D15 decided, and every contract question in docs/DECISION_REGISTER.md answered as recommended. 1.3: D16 decided, only the owner approves go-live. 1.2: any market by configuration (workstream Y). 1.1: one complete launch; configurable assignment mode |

---

## 1. How this project is built

### 1.1 Roles

| Role | Who | Does |
|---|---|---|
| **Owner** | The repository owner | Takes the business, legal and commercial decisions (Section 3), opens external accounts, reviews and merges pull requests, and decides when a phase is done. |
| **Orchestrator** | One Claude session, run by the owner | Picks the next ready tasks from the board, starts an agent per task, checks results against the task's "done when", and keeps this plan and the board up to date. |
| **Implementer** | One AI agent per task | Builds exactly one task on its own branch, in its own git worktree, and opens a pull request. |
| **Reviewer** | A separate AI agent, never the implementer | Reviews each pull request for correctness and against the design document before the owner merges. Money, identity and safety code also get a security review (Section 1.5). |

### 1.2 Rules every agent follows

These rules go into the root `AGENTS.md` (task P0.01), so every agent reads them at the start of every task. Once P0.01 is merged, `AGENTS.md` is the authoritative copy of the working rules, and this section and Section 1.3 explain why they exist.

1. **Read before writing.** Read the task card, the design sections it cites, and the reference module (P0.05) before changing code.
2. **Stay inside the task.** Change only the paths the task card says the task owns. Anything else needed goes into the pull request description as a follow-up, not into the diff.
3. **Never invent business rules.** If the design document doesn't settle a price, money, legal, safety or privacy question, stop. Record the question in the task's issue, implement the rest behind a clearly named placeholder, and say so in the pull request. Guessing here is the most expensive failure mode of AI-built software.
4. **Contract first.** Any change to the API starts with a change to the OpenAPI contract, which is reviewed before the implementation (Section 1.4).
5. **Tests prove behaviour.** Each acceptance criterion has at least one test that fails without the change. A test that cannot fail is not a test.
6. **Follow the reference module.** New modules copy the structure, naming and testing style of the reference module (P0.05). A better pattern is proposed in its own task, not introduced quietly inside a feature.
7. **Check the framework version.** Spring Boot 4, Expo SDK 58 and Next.js 16 have changed since most training data. Agents read the versioned documentation before using an API (see `home-mobile/AGENTS.md` and `home-website/AGENTS.md`).
8. **No secrets.** Agents never receive production credentials. Local work uses fake adapters and gateway sandbox keys from `.env` files, which git ignores.
9. **CI decides.** A task is not done until CI is green on its pull request.

### 1.3 Parallel work without collisions

Parallel agents fail in predictable ways: two agents edit the same file, two migrations take the same version number, or two modules invent different patterns for the same thing. The repository is set up so that independent tasks touch different files.

| Hotspot | Rule |
|---|---|
| Branches | One branch and one git worktree per task, named `task/<ID>-<slug>`, created from the latest `main`. Rebase on `main` before review. Short-lived: merged or closed within a few days. |
| Flyway migrations | Timestamp versions, for example `V20261223_1430__assignment_holds.sql`, in a folder per module (`db/migration/<module>/`). Never edit a merged migration. Because parallel branches merge in any order, a new migration's timestamp must be later than every migration already on `main` when it merges: the agent renames it while rebasing if needed, and CI checks this. |
| OpenAPI contract | One file per module under `contracts/openapi/modules/`, referenced from a root file. A task edits only its own module's file. |
| Backend code | Each module is its own package, `com.homeservice.api.<module>`. Modules call each other only through the published API of the other module, and the boundary test (P0.04) fails the build otherwise. |
| Translations | One message file per feature namespace and language, for example `packages/i18n/am/checkout.json`. No shared "all strings" file. |
| Admin and website routes | File-based routing: each feature adds its own route folder. The shared navigation list is append-only, with one line per feature. |
| Build files (`pom.xml`, `package.json`) | Adding a dependency is allowed when the task needs it. Two parallel tasks adding dependencies resolve the conflict by rebasing; neither removes or upgrades another module's dependency. |
| Seed data | One seed file per module and market, for example `seed/et/catalogue.sql`. |

**How many agents at once:** start with 3 to 4 parallel implementers. More agents produce more pull requests than one owner can review well, and review quality is what protects the money and safety code. Raise the number once review is keeping up comfortably.

### 1.4 Contract-first parallelism

Backend and frontend work on the same feature run in parallel by agreeing the contract first:

1. A small **contract task** (suffix `-C`) adds or changes the module's OpenAPI file, with examples. The owner or a reviewer agent approves it, and it merges first.
2. The **backend task** implements the contract. CI checks that the implemented API matches the contract file.
3. The **frontend tasks** build against a mock server generated from the contract (for example Prism) and the generated TypeScript client, so they never wait for the backend.
4. An **integration check** at the end of each workstream runs the frontend against the real backend in the golden-journey end-to-end suite (Section 5.3).

### 1.5 Review and merge

- Every pull request gets an independent agent review against its task card and the cited design sections.
- Pull requests that touch money (pricing, invoices, payments, ledger, payouts), identity and access, personal data or safety features (SOS, safeguarding) also get a security review, and the owner reads them line by line before merging. These are marked **[critical]** in the task tables.
- `main` is protected: CI green, review done, branch up to date. Merges are squash merges, one per task.

### 1.6 The task board

Each task in this plan becomes a GitHub issue in `zekariass/home-service`, labelled with its phase, workstream and status (`blocked`, `ready`, `in progress`, `in review`, `done`). A task is **ready** when everything in its "Depends on" column is done, and any owner decision it needs is recorded (Section 3). The orchestrator only starts ready tasks.

When an agent picks up a task, it expands the table row into a full card in the issue, using this template:

```markdown
## <ID> <title>
**Design sections:** §…
**Depends on:** …            **Blocked by decisions:** …
**Owns paths:** …            **Must not change:** …
### Goal
### Deliverables
### Done when (acceptance criteria, each with a test)
### Out of scope
### Open questions (stop-and-ask items, see rule 3)
```

### 1.7 Definition of done (every task)

- The acceptance criteria are met, each with a test that fails without the change.
- CI is green: build, unit and integration tests, module boundary test, contract check, lint and typecheck.
- The OpenAPI contract, Flyway migration and seed data are included where relevant.
- All user-facing strings are externalised in English and Amharic. Amharic produced by AI is marked `needs-review` until a native speaker checks it (task H.10).
- No secrets, personal data or tokens in code, logs or test fixtures.
- Open questions are listed in the pull request, not silently resolved.

---

## 2. Work at a glance

```
Phase 0  Foundations
  Wave 0.1  Repository skeleton and reference module      (sequential, 1 agent)
  Wave 0.2  Cross-cutting platform modules                (parallel, up to 6)
  Wave 0.3  Domain core: config, catalogue, pricing, pay,  (parallel in two lanes)
            agreements, billing, ledger
Phase 1  Launch: the complete product, Addis Ababa
  Workstreams A–G, K, L, M, N, P, Q, R, S, T, V, W, X, Y (parallel, contract-first)
  Milestones M1–M6, ending in the launch
Phase 2  Further markets         ┐ milestone level only; re-planned
Phase 3  Scale                   ┘ in detail when the launch is done
Owner track H  Decisions, accounts, legal, people           (runs alongside everything)
```

**The critical path is mostly not code.** Agents can build Phase 0 and much of Phase 1 quickly. What sets the launch date is the owner track: the employment-model decision, the Chapa merchant account, the SMS sender ID, the legal entity, legal documents, and recruiting real operators and providers (Section 3). Start those on day one.

---

## 3. Owner track: decisions and external work

Agents cannot do these. Each one lists the tasks it blocks. Until a decision is made, agents build the mechanism with a placeholder, but nothing that depends on the answer is released.

### 3.1 Decisions

| ID | Decision | Design ref | Needed by | Blocks |
|---|---|---|---|---|
| D1 | **Provider employment model** for Ethiopia (employed, contractor, agency placement). **Decided 2026-12-31:** independent contractors paid per job (option b); pay rules stay configuration, so a market can change model later | §4.2, §19.1 | Decided | P0.24 pay-rule defaults, P1.F payouts, all placement work |
| D2 | Hosting provider and region, including whether Ethiopian law requires in-country data (and so whether Ethiopia starts in its own cell, Design §15.9). **Decided 2026-12-31:** a large international cloud in the nearest region; the system stays cell-ready (Design §15.9) so a market can move to its own cell later if the law requires it | §15.6, §15.9, §19.7 | Decided | P1.L1 to L3 (staging and production) |
| D3 | Brand name, domain, app names and bundle identifiers. **Decided 2026-12-31:** the domain is qelel.com (brand Qelel); app names and bundle identifiers follow it | §20, §15.12 | Decided | Store listings, SMS sender ID, payment-link domain |
| D4 | Maps and geocoding provider (cost and Addis Ababa coverage). **Decided 2026-12-31:** Google Maps Platform | §13.2 | Decided | P0.13 address and zone tooling, P1.C map view |
| D5 | Staff sign-in: which identity provider for staff SSO with MFA. **Decided 2026-12-31:** staff sign in with a company email address on the company domain (SSO with MFA) | §15.10 | Decided | P0.12 staff login |
| D6 | Invoice numbering, VAT treatment and receipt format (with a tax advisor). **Decided 2026-12-31:** configurable per country: tax, VAT, invoice numbering and receipt format are market configuration, set at market set-up | §10.11, §19.6 | Decided | Live invoices and receipts (the mechanism is built configurable in P0.26) |
| D7 | Cancellation, refund and replacement policies for launch services. **Decided 2026-12-31:** as recommended in the decision register: free until 24 hours before a visit, a partial fee inside 24 hours, the full price for a no-access visit, and a share of each fee to the provider; the hours and percentages are configuration | §5.1, §10.7 | Decided | Policy configuration seed data |
| D8 | Launch prices and provider pay rates (illustrative values until then). **Decided 2026-12-31:** configurable: prices and pay rates are set in the price books and pay books per market | §5.2, §10.8 | Decided | Live pricing and pay seed data |
| D9 | Hire-direct terms and non-solicitation (with counsel). **Decided 2026-12-31:** hire-direct is allowed for a conversion fee, behind an on/off switch per market | §1.4, §19.16 | Decided | Customer terms text |
| D10 | Cash policy (current rule: no cash). **Decided 2026-12-31:** no cash at launch, reviewed with data after launch | §19.15 | Decided | Nothing before launch |
| D11 | Binding instant price model. **Decided 2026-12-31:** capacity-checked hold, then payment, then assignment | §5.3, §19.10 | Decided | P1.A4, P1.A5 (quote and estimate modes don't wait for it) |
| D12 | Automatic assignment for the enhanced-safeguarding tier (allowed or not, and any extra checks). **Decided 2026-12-31:** manual only at launch; reconsider with safeguarding data | §8.2, §19.18 | Decided | Nothing: until decided, enhanced-tier services are manual only (P1.C3) |
| D13 | Promotion, referral and credit terms: credit amounts, who qualifies, expiry, limits, abuse rules. **Decided 2026-12-31:** as recommended in the decision register, all configurable: one referral credit for both sides once the referred customer's first paid visit is completed, with an expiry, and one reward per phone number and per address | §6.8, §10.9 | Decided | Live promotion seed data (the mechanism is built configurable in P1.Q1) |
| D14 | Diaspora payments: which international methods, foreign-currency display and settlement rules. **Decided 2026-12-31:** international payments go through an international payment gateway, configured as a market payment method | §6.9, §19.5 | Decided | P1.X2 |
| D15 | Service guarantee terms per service (re-do window, partial credit or refund). **Decided 2026-12-31:** a free re-do when a complaint comes within 24 hours of the visit, then a credit or refund if the re-do fails; the windows are configuration | §6.7 | Decided | The guarantee is not advertised until configured |
| D16 | Market go-live sign-off. **Decided 2026-12-31:** a super admin requests go-live and only the owner approves it, never their own request; the approval is the owner's account alone | §9.2, §13.5, §19.19 | Decided | Nothing |

### 3.2 External work

| ID | Work | Lead time | Blocks |
|---|---|---|---|
| H.1 | Legal entity, business licence and bank account in Ethiopia; check whether a placement-agency licence is needed (§19.2) | Longest; start first | Merchant accounts, launch |
| H.2 | Chapa merchant account: sandbox keys first, then live keys and payout (transfer) access | Sandbox fast, live after H.1 | P1.D2 sandbox certification, P1.F2 payouts, launch |
| H.3 | SMS provider for Ethiopia and a registered sender ID | Weeks | P1.G2 real OTP and SMS (fake adapter until then) |
| H.4 | GitHub repository settings: branch protection, Actions enabled, issue labels | Hours | P0.03 |
| H.5 | Cloud account, domain and DNS | Days, after D2 and D3 | P1.L |
| H.6 | Apple and Google developer accounts | Days to weeks | P1.K and P1.M6 store builds and listings (internal testing builds don't need store accounts) |
| H.7 | Terms of service, privacy notice and provider agreement in Amharic and English, reviewed by counsel; data-protection registration if required | Weeks | Launch |
| H.8 | Hire and train the first operations staff (at least one operator who runs Admin daily) | Weeks | milestone M4 |
| H.9 | Recruit, vet and train the first providers (enough for the launch zones) | Weeks | milestone M4 |
| H.10 | Native-speaker review of all Amharic and Afaan Oromo text and templates | Ongoing, before launch | Launch |
| H.11 | WhatsApp Business account and template approval | Weeks | P1.G4 WhatsApp channel, launch |
| H.12 | ArifPay merchant account: sandbox keys, then live keys | Weeks, after H.1 | P1.D5 certification, launch |
| H.13 | Telegram bot and business presence for each market | Days | P1.G5 Telegram channel, launch |
| H.14 | Safeguarding officer appointed, and written safeguarding procedures (meet-and-greet, first-visit supervisor review, incident handling) | Weeks | P1.S1 configuration, enhanced-tier services at launch |
| H.15 | Police-clearance and health-check arrangements for providers of enhanced-tier services (§19.8) | Weeks | Activating childcare and elderly-assistance providers |
| H.16 | Recruit and train enough providers for every launch category, including enhanced-tier and placement providers | Weeks to months | milestone M6 |

An ops-assisted launch needs real people on the ground. The software can be ready long before H.8 and H.9 are done, so treat those as part of the critical path, not as an afterthought.

---

## 4. Phase 0: Foundations

**Goal:** a repository in which any agent can build a feature module the same way, safely, with every cross-cutting concern (money, IDs, markets, events, timers, audit, identity, notifications, configuration versioning) already solved once.

**Exit criteria:**

- `docker compose up` plus one command starts the API, Admin, website and provider app locally against PostgreSQL with PostGIS and Redis.
- CI runs on every pull request: API build and tests (Testcontainers), module boundary test, contract check, and lint, typecheck and build for every frontend.
- An operator can sign in to Admin, edit and publish a versioned cleaning service with a form and a price, and see the price test cases pass.
- An agreement created in a test generates occurrences and an invoice, and posts balanced ledger entries.
- A payment through the fake gateway, including its webhook, moves an invoice to paid exactly once, even when the webhook is delivered twice.

### 4.1 Wave 0.1: Repository skeleton (sequential, one agent at a time)

These tasks set the patterns that everything else copies, so they run in order and are reviewed carefully.

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P0.01 | **Root `AGENTS.md` and conventions.** The rules in Sections 1.2 and 1.3, the definition of done, branch and commit conventions, the module list, and the task-card template. Also `.editorconfig` and a `CLAUDE.md` that points to `AGENTS.md`. | — | An agent starting a fresh session in the repository can find every rule from `AGENTS.md`. |
| P0.02 | **Local environment.** `docker-compose.yml` with PostgreSQL plus PostGIS and Redis (and a local mail catcher). `.env.example` for each app. API profiles `local`, `test`, `staging` and `prod` in `application.yaml`. Root scripts updated. | P0.01 | A fresh clone starts the API against the containers with one documented command, and `/actuator/health` reports the database and Redis as up. |
| P0.03 | **CI pipeline** (GitHub Actions). Jobs for the API (build, test with Testcontainers), website, mobile app, and later Admin and provider app (lint, typecheck, build). Required status checks on `main`. | P0.02, H.4 | A pull request with a failing test, a type error or a lint error cannot be merged. |
| P0.04 | **Backend skeleton.** One package per module from Design §15.2 (empty, each with a `package-info.java`). Spring Modulith (or ArchUnit) boundary test. Flyway with timestamped, per-module migration folders; first migration enables `postgis` and `btree_gist`. Testcontainers base class using a PostGIS image. RFC 9457 problem-details error responses. Correlation IDs and structured JSON logging. **Verify that each library chosen supports Spring Boot 4.2 and Java 25 before adding it.** | P0.02 | The boundary test fails when one module imports another module's internals. An integration test runs a PostGIS query in a container. |
| P0.05 | **Shared kernel and reference module** [critical]. Shared kernel: `Money` (BigDecimal plus ISO 4217 code, currency exponent, rounding modes), UUIDv7 IDs, market-scoped base entity with `market_id` and optimistic-lock `version`, an injectable `Clock`, human-readable reference codes per market (Design §15.9). Reference module: **market configuration**, a minimal slice (markets, currencies, languages) built through every layer (contract, migration, entity, repository, service, controller, DTO mapping, events, unit and integration tests). This module is the pattern all others copy. | P0.04 | UGX amounts never show minor units and ETB keeps 2 decimals, proven by tests. Market-scoped queries cannot return another market's rows, proven by a test. A written "how to build a module" section is added to `AGENTS.md`, pointing at this module. |
| P0.06 | **Contract pipeline.** `contracts/openapi/` with a root file and one file per module. The chosen mechanism that keeps the implementation matching the contract in CI (generated server interfaces, or a diff of the runtime spec against the contract). Breaking-change check against `main` (for example oasdiff). Mock server command for frontend work (for example Prism). | P0.05 | Changing a controller without changing the contract fails CI. A breaking change without a version bump fails CI. |
| P0.07 | **JavaScript workspace and shared packages.** npm workspaces at the root with `packages/api-client` (TypeScript client generated from the contract, for example openapi-typescript), `packages/design-tokens`, `packages/i18n` (namespace-per-feature message files, English and Amharic, ICU plurals), `packages/forms` (the shared form schema and validator, filled in by P0.21). Update the README, which currently says each app manages its own lockfile. Confirm that Expo SDK 58 resolves workspace packages. | P0.06 | The website and mobile app import a generated API type and a shared translation and build in CI. |
| P0.08 | **Admin app skeleton** (`home-admin/`, Next.js). Layout, market switcher, role-aware navigation, sign-in placeholder, API client wiring, the append-only navigation registry. | P0.07 | Admin builds in CI and shows the reference module's markets list from the API. |
| P0.09 | **Provider app skeleton** (`home-provider/`, Expo). Navigation shell, Amharic-first i18n with an Ethiopic font (for example Noto Sans Ethiopic), API client, offline-cache foundation. Rename the customer app's starter identifiers if D3 is decided. | P0.07 | The provider app runs on an Android emulator in Amharic and builds in CI. |

### 4.2 Wave 0.2: Cross-cutting platform modules (parallel)

After P0.05 merges, these are independent of each other. Each owns its module package, its migrations folder and its contract file.

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P0.10 | **Events, outbox and durable timers** [critical]. Transactional outbox (for example the Spring Modulith event publication registry on PostgreSQL), idempotent consumer support (processed-event records), a database-backed cluster-safe scheduler, a `Timer` API (schedule, cancel, list due timers by record), and a webhook inbox table with asynchronous processing. Design §15.8. | P0.05 | An event is delivered after commit and not delivered after a rollback. A timer fires once with two API instances running. Restarting the API mid-way loses no timer. A duplicate inbound webhook is processed once. |
| P0.11 | **State machines and audit.** A small framework that runs a transition table (from state, event, guard, to state, side effects, allowed actors), writes the status history (previous, new, actor, source, reason, time), and generates tests from the table. A tamper-evident audit log for admin and financial actions. Design §8.5. | P0.05 | An illegal transition is rejected with a clear error. Every transition writes exactly one history row. A test is generated for every row of a sample table. |
| P0.12 | **Identity and access** [critical]. Customer and provider phone OTP sign-in (fake SMS adapter for now) with rate limits and lockout; token issuance (for example Spring Authorization Server) with short-lived access tokens and rotating refresh tokens bound to a device; staff sign-in through the identity provider chosen in D5, with MFA; roles and market-scoped permissions; maker-checker approval primitive; step-up verification for sensitive actions. Design §15.10, §9.2, §16. | P0.05, D5 for the staff part | An OTP cannot be brute-forced (lockout tested). A refresh token used twice revokes the session. A staff user without the market permission gets 403. A maker cannot approve their own request. |
| P0.13 | **Market configuration, full.** Extends the reference module: cities, coverage zones as PostGIS polygons, address schema per market, phone formats and validation, ID types, public holidays, business hours with a business-time calculator (for SLAs), legal-document versions. Ethiopia seed data (Addis Ababa and its sub-cities, illustrative zones). Design §13.1, §13.2. | P0.05, D4 for geocoding | "2 business hours from Friday 16:00" is computed correctly across a weekend and an Ethiopian public holiday. A point inside a zone polygon resolves to that zone. |
| P0.14 | **Notifications core.** Versioned templates per channel, language and market; a channel adapter interface with fake SMS, push, email and in-app adapters; idempotent dispatch with a delivery log; customer channel preferences with the minimum-channel policy for critical notices. Design §11. | P0.05, P0.10 | The same event dispatched twice sends one message. A critical notice ignores an opt-out where the policy says so. |
| P0.15 | **Ethiopian calendar and local time.** Gregorian to Ethiopian date conversion and Ethiopian local-time display, in Java (backend: receipts, templates) and TypeScript (`packages/i18n`), both tested against **one shared file of test vectors**. Design §13.2. | P0.07 | Both implementations pass the same vectors, including Pagume and the leap year, and "08:00" displays with "2:00 local time". |
| P0.16 | **File storage.** Private object storage adapter (local container for development), signed short-lived URLs, upload validation, file classification for retention (normal, sensitive, child or elderly data). Design §15.5, §16. | P0.05 | An expired URL is refused. A file classified as sensitive cannot be fetched without the right permission. |

### 4.3 Wave 0.3: Domain core (parallel in two lanes)

These are the heart of the system. Lane A is configuration-driven; lane B is the money and agreement backbone. Cross-lane dependencies are through published interfaces, so an implementer can start against the interface while the other lane is finishing.

| ID | Task | Lane | Depends on | Done when |
|---|---|---|---|---|
| P0.20 | **Configuration versioning framework.** Generic draft, publish-at and archive lifecycle with immutable published versions, readable history, a diff between versions, and export and import with approval for environment promotion. Used by catalogue, pricing, pay, policies and templates. Design §5.6. | A | P0.11 | A published version can't be edited. An agreement referencing version 3 still reads version 3 after version 4 is published. Export from one database and import into another produces an identical version. |
| P0.21 | **Catalogue and form engine.** Categories, services, variants, risk tiers, inclusions and exclusions, translations, availability by zone. Form definitions in one schema format with a UI layer, conditional questions and validation, stored versioned; answers stored with their form version. The shared validator in `packages/forms` and server-side validation use the same schema. Pricing-dimension mapping per field. Design §3, §5.1, §5.5, §5.6. | A | P0.20, P0.13 | The same invalid answer is rejected by the TypeScript validator and by the backend. Rewording a field changes no price, proven by a test. |
| P0.22 | **Policy configuration.** Cancellation, rescheduling, refund, overtime and replacement policies as versioned configuration, with an evaluation API (for example "what does cancelling this occurrence now cost?"). Design §5.1, §10.7. | A | P0.20 | The policy result for a cancellation 23 hours and 25 hours before a visit matches the configured rule, using values from D7 or illustrative values. |
| P0.23 | **Pricing engine** [critical]. The fixed rule types (base, per unit, minimum, tiered, surcharge, discount, rounding, tax) evaluated in a defined order over pricing dimensions; immutable price snapshots with lines; market rounding; price test cases that block publishing on an unexpected change; a price preview API for Admin. Design §5.2, §5.6, §10.6. | A | P0.21 | Every rule type has tests, including 0-decimal UGX. A snapshot reproduces exactly from its stored versions. Publishing a pricing version that breaks a test case is refused without approval. |
| P0.24 | **Pay rules engine** [critical]. The pay book: rule types for hourly rate, shift rate, per job, commission percentage, allowances, holiday multipliers and the late-cancellation share, versioned, evaluated per assignment and recorded with the version used. Design §10.8, §7.5. | A | P0.20; D1 for defaults | Changing a customer discount never changes provider pay, proven by a test. Each earning records the pay-rule version. |
| P0.25 | **Agreements and scheduling** [critical]. Agreement, schedule and occurrence records (Design §4.3, §15.7); rolling generation of occurrences; locking rules; change requests (reschedule, skip, pause, extension, scope change, replacement) with their state machines; holiday awareness; time zone of the service location. | B | P0.11, P0.13, P0.22 (interface) | A 4-week plan generates the right occurrences across an Ethiopian holiday. Changing a plan regenerates only unlocked future occurrences. A skip request is approved, applied and visible in the history. |
| P0.26 | **Billing: invoices and credit notes** [critical]. Billing schedules on agreements, invoice generation, invoice state machine, credit notes, allocation of one payment across several invoices, configurable per-market numbering (finalised by D6), due dates, grace periods and reminder timers. Design §10.11, §6.3. | B | P0.25, P0.10, P0.23 (snapshot type) | An invoice is never edited after issue; a credit note reduces it. Numbering has no gaps under concurrent issuing, proven by a test. A reminder timer fires before the due date and is cancelled when the invoice is paid. |
| P0.27 | **Ledger** [critical]. Double-entry ledger with the chart of accounts (customer receipts, platform revenue, provider payables, tips, refunds, gateway fees, taxes withheld), posting rules as code, immutable entries, earnings states (pending, available, in payout, paid, reversed) and balance queries. Design §10.8. | B | P0.05 | Every posting balances, or the transaction fails. Entries can't be updated or deleted. A provider's available balance equals the sum of their entries. |
| P0.28 | **Payment core and fake gateway** [critical]. The gateway adapter interface (Design §10.2), payment intents against invoices, attempts with idempotency keys, one-success-per-intent rule, webhook handling through the inbox, server-side verify, the fake gateway adapter for development and tests, and a library of recorded webhook scenarios (success, failure, duplicate, out of order, late). | B | P0.26, P0.10, P0.27 | Every recorded scenario replays in CI with the correct final state. Two concurrent successful attempts on one intent never both succeed. A client-side redirect alone never marks a payment successful. |
| P0.29 | **Phase 0 integration test.** The Phase 0 exit criteria as an automated test suite, plus an Admin screen for editing and publishing a cleaning service and its price with test cases. | — | P0.20 to P0.28 | All Phase 0 exit criteria pass in CI. |

---

## 5. Phase 1: Launch, the complete product (Addis Ababa)

**Scope** (Design §17, stage 1): everything in the design document for the Ethiopia market, at one launch. Two owner decisions of 2026-12-24 set this: "For launch, I need complete products of both website and app" (the customer app and push in the launch), and "There is no middle launch. I need the complete system" (what this plan used to put in Phases 1b and 2 is now in Phase 1).

- **Services:** all seven categories, including childcare and elderly assistance with enhanced safeguarding.
- **Models:** one-time visits, recurring plans and placements.
- **Prices:** quote, estimate and binding instant price.
- **Customers:** website, payment-link checkout and customer app; self-service changes; preferred provider; overtime approval; tips; promotions, referrals and credits; gifting and diaspora; business accounts.
- **Providers:** the provider app with onboarding, training academy, job offers, visit day, extensions, SOS and earnings.
- **Markets:** any country by configuration (Design §13.5): a market is set up and taken live in Admin, and no code names a country (workstream Y). Ethiopia is the first market.
- **Operations:** the complete Admin console, with assignment configurable as manual or automatic per market and service (Design §8.2), and supply planning.
- **Payments:** Chapa and ArifPay with routing and failover.
- **Channels:** SMS, push, WhatsApp and Telegram.
- **Languages:** Amharic, English and Afaan Oromo.

Task IDs keep the `P1.` prefix. Workstreams A to W were planned first; N, P, Q, S, T, V and X, and the new rows in A, C, D, G, K and L, hold what used to be Phases 1b and 2. Workstream Y holds the owner decision of 2026-12-30 that the product is not specific to any country.

### 5.1 Workstreams

Each workstream follows the contract-first pattern (Section 1.4): its `-C` contract task merges first, then backend, Admin, website and provider-app tasks can run in parallel. "UI" tasks build against the mock server until the backend task merges.

**A. Requests and offers** (Design §6.2, §5.3)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.A0-C | Contract: requests, offers and offer versions, acceptance | P0.29 | Contract approved and merged |
| P1.A1 | Backend: request intake (self-service and on behalf of a customer), review and clarification states, offer builder with price snapshot, offer versions and revisions, expiry timers, acceptance that creates the agreement and its first invoice | P1.A0-C, D7 | A revised offer supersedes the old one, and only the latest can be accepted. An expired offer can't be paid. Acceptance creates exactly one agreement. |
| P1.A2 | Admin UI: request queue with SLA timers, request review, offer builder with price preview | P1.A0-C | An operator turns a request into a sent offer, entirely in Admin, against the mock server |
| P1.A3 | Website UI: service pages, dynamic request form (shared form schema), request status with the quote SLA, offer view and acceptance | P1.A0-C, P1.W1 | A customer completes the cleaning form in Amharic on a low-end phone profile, and sees and accepts an offer |
| P1.A4-C | Contract: binding instant price, capacity check for a slot, checkout hold, instant booking | P1.A0-C, P1.C0-C, D11 | Contract approved and merged |
| P1.A4 | Backend: binding instant price (Design §5.3, §8.6): offer it only for slots with confirmed eligible capacity in the zone, a time-limited capacity hold during checkout, booking confirmed after verified payment, assignment in the service's mode, automatic refund as the safety net with its rate recorded [critical] | P1.A4-C, P1.C1, P1.D1, D11 | Two customers in checkout for the last free slot: one gets the hold, the other is told the slot is gone before paying. A booking whose assignment fails is refunded once, and the refund rate metric counts it. |
| P1.A5 | Website and customer-app UI: instant price while configuring, slot picker showing only slots with capacity, the checkout hold countdown, instant confirmation | P1.A4-C, P1.A3, P1.M2 | Every state of the instant-price flow in the Figma frames has a screen on both clients, against the mock server |

**B. Providers** (Design §7.2, §7.3)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.B0-C | Contract: provider records, documents, skills, coverage, availability | P0.29 | Contract approved and merged |
| P1.B1 | Backend: provider profiles, a simplified recruitment pipeline (stages recorded with who and when), documents with expiry, skills and certification level, coverage zones and home location, the availability calendar (weekly pattern, exceptions, leave) [critical: personal data] | P1.B0-C, P0.16 | A provider missing a mandatory check for a service is not eligible for it. Document expiry creates a timer 30 days ahead. |
| P1.B2 | Admin UI: provider list and record, pipeline board, document review, availability editor | P1.B0-C | Provider success staff can take an applicant to active in Admin |

**C. Assignment and capacity** (Design §8.1, §8.2, §8.6)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.C0-C | Contract: candidate search, holds, assignments, provider responses | P1.B0-C | Contract approved and merged |
| P1.SL | Scheduling: store the service-location snapshot (map pin, coverage zone, time zone, address details) on the agreement when it is created, and publish it to assignment and fulfilment; added because the assignment contract (P1.C0-C) needs it [critical] | P0.25 | An agreement created with a snapshot returns it unchanged; one created before has none and candidate search answers `service_location_unknown` |
| P1.C1 | Backend: eligibility rules and ranked candidate search (PostGIS distance and coverage via jOOQ, availability, workload, continuity, language), holds with a database exclusion constraint, manual assignment with override reasons, team jobs with roles, offer-to-provider with response-window timers, reassignment | P1.C0-C, P1.B1, P0.25, P1.SL | Two concurrent assignments of one provider to overlapping times: one fails, proven by a test against PostgreSQL. Search answers in under 1 second (p95) on a seeded dataset of the launch city's size. |
| P1.C2 | Admin UI: assignment queue, candidate list and map, comparison, assign and override, response tracking | P1.C0-C, D4 | An operator assigns a team of two to a deep clean and sees both responses |
| P1.C3-C | Contract: assignment settings (mode per market and per service, candidates tried before hand-over, hand-over time before the visit, response window) and automatic runs (status, steps, pause, take over) | P1.C0-C | Contract approved and merged |
| P1.C3 | Backend: **configurable automatic assignment** (Design §8.2). The mode and its limits are versioned configuration (P0.20), per market with a per-service override, changed by a market manager and audited; a new service starts manual. In automatic mode, a durable-timer-driven run offers the job to the top recommended eligible candidate, moves to the next on a decline or expired window, and hands the job to the queue with an alert after the configured number of candidates or at the hand-over time. It never overrides. Staff can pause it or take it over. Team jobs are filled one role at a time, lead first. Every step is in the assignment history with the system as actor. Enhanced-tier services stay manual whatever is configured, until D12 [critical: safety] | P1.C3-C, P1.C1 | In automatic mode, golden journey J4 runs with no staff action. After the configured number of candidates, the job is handed over with one alert. A take-over stops the run before its next offer, proven by a test that races the two. An enhanced-tier service configured as automatic is still offered only by staff. |
| P1.C4 | Admin UI: assignment settings screen (market default, per-service overrides, limits with illustrative values), automatic runs in the assignment queue with their steps, pause and take over | P1.C3-C, P1.C2 | A market manager switches deep cleaning to automatic, and an operator takes over a running job, against the mock server |
| P1.C5 | Backend and Admin: supply planning (Design §8.6): demand against provider capacity and utilisation by zone, service and week, from the one availability source | P1.C1, P1.B1 | A seeded week shows the right utilisation per zone, matching paid hours ÷ available hours |

**D. Payments** (Design §10)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.D0-C | Contract: checkout, payment methods for a market, payment status, payment links | P0.29 | Contract approved and merged |
| P1.D1 | Backend: payment links (signed, expiring, single invoice), method list from market configuration, retry and change of method without duplicate charges [critical] | P1.D0-C, P0.28 | A payment link can't be reused for another invoice or after expiry. A retry after a failed attempt charges once. |
| P1.D2 | Chapa adapter: create payment, verify, signed webhooks, refunds where supported, settlement report fetch; certified against the Chapa sandbox [critical] | P0.28, H.2 sandbox keys | All recorded scenarios pass against the fake gateway. The sandbox certification checklist passes, including a deliberately duplicated webhook. |
| P1.D3 | Website UI: lightweight payment-link checkout, mobile-money "approve on your phone" waiting state, pending, success, failed and expired states; minimal JavaScript on the checkout path | P1.D0-C, P1.W1 | The checkout page is fast on a throttled low-end mobile profile, and every payment state from Design §10.5 has a screen |
| P1.D4 | Backend and Admin: daily reconciliation per gateway with the exception queue; manual refund workflow with maker-checker [critical] | P1.D2 | A seeded settlement report with one missing, one unmatched and one mismatched transaction produces exactly three exceptions |
| P1.D5 | ArifPay adapter: create payment, verify, signed webhooks, refunds where supported, settlement report fetch; certified against the ArifPay sandbox [critical] | P0.28, H.12 sandbox keys | All recorded scenarios pass against the fake gateway; the sandbox certification checklist passes |
| P1.D6 | Backend: gateway routing per method and market, and failover when a gateway is down, without a second charge [critical] | P1.D2, P1.D5 | With Chapa failing health checks, a new checkout is routed to ArifPay, and an attempt already started on Chapa is never charged twice |

**E. Fulfilment** (Design §6.5, §6.7)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.E0-C | Contract: occurrence progression, check-in, completion, ratings | P0.29 | Contract approved and merged |
| P1.E1 | Backend: occurrence state machine, check-in code and GPS fallback, no-show detection timer with alert, completion, ratings and feedback, late-cancellation fee and provider share through policy and pay rules | P1.E0-C, P0.25, P0.24 | A wrong check-in code is rejected and rate-limited. A late check-in raises an alert 15 minutes after the window starts. A late cancellation produces both the customer fee invoice and the provider's share. |
| P1.E2 | Admin UI: live operations board (today's visits, check-in status, late and no-show alerts) | P1.E0-C | The board updates without a page reload when a provider checks in |

**F. Earnings and payouts** (Design §10.8)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.F1 | Backend: earnings from completed assignments through the pay rules into the ledger, earnings states and dispute window, provider pay statements [critical] | P0.24, P0.27, P1.E1, D1 | A completed visit moves the provider's earning from pending to available after the configured window |
| P1.F2 | Backend and Admin: payout batches with maker-checker, payout through Chapa transfers or a bank file, payout reconciliation [critical] | P1.F1; owner task H.2 payout access for real transfers (fake gateway until then) | A batch can't be paid without a second approver. A failed transfer returns the amount to available. |

**G. Communications and cases** (Design §8.4, §6.7, §12.3)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.G1 | Backend and Admin: contact panel and communication log on every record, follow-up tasks with due dates, timelines combining status, payment, assignment and contact events | P0.11, P0.14 | Every record in Admin shows one timeline, and a logged call with "follow-up tomorrow" creates a task |
| P1.G2 | Real SMS adapter for the provider chosen in H.3, with per-market budget alerts; Amharic and English templates for OTP, offers, payment links, reminders, visit-day and job offers | P0.14, H.3 | OTP and payment-link SMS arrive on a real Ethiopian number in staging |
| P1.G3 | Backend and Admin: cases (complaints, incidents, safety) with severity, owner and SLA; basic provider SOS that alerts the live board with location | P0.11, P1.E1 | An SOS appears on the live board within seconds and can't be dismissed without a recorded outcome |
| P1.G4 | WhatsApp channel adapter behind the communications module, approved templates in Amharic, English and Afaan Oromo, payment links and recipient notifications by WhatsApp | P0.14, H.11 | A payment link sent by WhatsApp in staging opens the right checkout; a template without approval is never sent |
| P1.G5 | Telegram channel adapter, templates and payment links by Telegram | P0.14, H.13 | A visit reminder and a payment link arrive by Telegram in staging |
| P1.G6 | In-app messaging tied to a request, booking, assignment or visit, in both customer clients, the provider app and the Admin contact panel (Design §8.4) | P1.G1, P1.M0, P1.K1 | A customer's message appears on the record's timeline in Admin, and the provider never sees the customer's phone number |

**R. Recurring plans** (Design §4.1, §6.3)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.R1 | Backend: recurring plan lifecycle on the agreement model; cycle invoices with reminders, grace period and pause-on-unpaid; preferred and blocked providers; ops-recorded change requests (skip, reschedule, pause) | P0.25, P0.26, P1.C1 | Over a simulated 8 weeks, a 4-week plan issues two invoices, sends the reminders, pauses visits when one stays unpaid past grace, and resumes on payment |
| P1.R2 | Admin UI: plan view with its visits, invoices and change requests; overdue follow-up queue | P1.R1 | An operator skips a visit for a customer and the customer gets the confirmation SMS |

**N. Customer self-service** (Design §4.3, §6.3, §6.4)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.N0-C | Contract: customer-initiated change requests (reschedule, skip, pause, resume) with their policy result, and preferred and "don't send again" marks | P0.25, P1.W0-C | Contract approved and merged |
| P1.N1 | Backend: change requests from customers within policy, with the fee or refund the policy gives, re-assignment where the time changes, and the marks feeding ranking | P1.N0-C, P1.R1, P0.22 | A reschedule inside the policy window shows its fee before it is confirmed; a skip on a plan changes only that occurrence and its invoice |
| P1.N2 | Website and customer-app UI: reschedule, skip, pause and resume; mark a provider preferred or "don't send again" | P1.N0-C, P1.M4, P1.W1 | A customer skips a visit on each client and sees the policy result first, against the mock server |

**P. Placements** (Design §4.2)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.P0-C | Contract: placement requests, shortlist, meet-and-greet, trial, monthly billing, attendance and leave, replacement, notice and final settlement | P1.A0-C, P1.C0-C | Contract approved and merged |
| P1.P1 | Backend: placements on the agreement model, the shortlist the customer chooses from, meet-and-greet and trial records, monthly cycle invoices, attendance and leave, the replacement guarantee with its timer, notice period and final settlement [critical] | P1.P0-C, P1.R1, P1.C1, D1 | A placement replaced after the provider leaves credits the customer pro rata for the gap, by the configured policy |
| P1.P2 | Admin UI: placement pipeline, shortlist builder, meet-and-greet scheduling, attendance, replacement and settlement | P1.P0-C | An operator takes a placement from request to trial, entirely in Admin |
| P1.P3 | Website and customer-app UI: choose between shortlisted candidates, meet-and-greet and trial, monthly payments, attendance | P1.P0-C, P1.M4, P1.W1 | A customer picks one of three shortlisted candidates on each client, against the mock server |

**S. Enhanced safeguarding** (Design §3.2, §12.4)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.S0-C | Contract: enhanced-tier requirements, meet-and-greet records, first-visit supervisor reviews, access log of sensitive household details | P1.B0-C | Contract approved and merged |
| P1.S1 | Backend: enhanced-tier eligibility (police clearance, health check where configured, the safeguarding training module), the meet-and-greet record the assignment contract waits for, supervisor review of the first visits, sensitive details shown only to the assigned provider and authorised staff with every access logged, safeguarding-officer approvals [critical: safety, personal data] | P1.S0-C, P1.B1, P1.C1, P1.T1, H.14 | A provider without the safeguarding module or a recorded meet-and-greet can't be assigned to a childcare visit, and every read of a child's details writes an access log entry |
| P1.S2 | Admin UI: safeguarding queue, meet-and-greet and first-visit reviews, access log | P1.S0-C | The safeguarding officer approves a first-visit review in Admin |

**T. Training academy** (Design §7.4)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.T0-C | Contract: training modules, downloads, quizzes, trainer sign-off, certification levels | P1.B0-C | Contract approved and merged |
| P1.T1 | Backend: modules by category in local languages, quizzes, practical sign-off recorded by a trainer, certification levels feeding eligibility and pay | P1.T0-C, P1.B1, P0.16 | Passing a level raises the provider's certification for that skill, and the pay rules use it on the next assignment |
| P1.T2 | Provider app: training modules downloadable for offline use, quizzes, progress | P1.T0-C, P1.K1 | A provider downloads a module on Wi-Fi and completes its quiz offline; the result syncs later |
| P1.T3 | Admin UI: module library, trainer sign-off, certification records | P1.T0-C | A trainer records a practical sign-off in Admin |

**V. Visit extras** (Design §6.6, §6.7)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.V0-C | Contract: extension requests and approval, tips, service-guarantee claims | P1.E0-C | Contract approved and merged |
| P1.V1 | Backend: extension request as a change request with its added invoice; tips as a separate ledger entry, 100% to the provider; service-guarantee claims by policy (D15) [critical] | P1.V0-C, P1.E1, P0.26, P0.27 | An approved one-hour extension creates exactly one added invoice; a tip reaches the provider's earnings in full, with any gateway fee shown as configured |
| P1.V2 | Customer UIs (website and app) and provider app: request an extension, approve it with the cost shown, tip after rating | P1.V0-C, P1.M4, P1.K2 | A provider requests +1 hour and the customer approves it in the app, against the mock server |

**Q. Promotions, referrals and credits** (Design §6.8, §10.9)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.Q0-C | Contract: promo codes, referrals, service credits | P1.A0-C | Contract approved and merged |
| P1.Q1 | Backend (`promotions`): promo codes with eligibility rules, referrals that credit both sides after the first paid booking, platform-funded credits with expiry that never become cash and never lower provider pay [critical] | P1.Q0-C, P0.23, P0.27, D13 for real values | A promo code past its usage limit is refused; a referral credit is granted once, after the referred customer's first paid booking; provider pay is unchanged by a discount, proven by a test |
| P1.Q2 | Admin UI and customer UIs: promotion setup, codes at checkout, referral sharing, credit balance | P1.Q0-C, P1.M3, P1.D3 | A customer applies a code at checkout on each client and sees the discount line, against the mock server |

**X. Gifting, diaspora and business accounts** (Design §6.9, §6.10)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.X0-C | Contract: booking for someone else (recipient), family updates, business accounts (sites, users, roles, approvals, consolidated invoices) | P1.A0-C, P1.W0-C | Contract approved and merged |
| P1.X1 | Backend: payer and recipient on an agreement, recipient notifications without an account, the "family updates" visit summary | P1.X0-C, P0.14 | The recipient gets visit SMS without an account, and the payer gets the receipt |
| P1.X2 | International cards and any supported international methods, with prices in the market currency and an indicative conversion where allowed [critical] | P1.D2, D14 | A card payment from abroad pays an ETB invoice once, with the conversion shown as indicative |
| P1.X3 | Backend: business accounts with sites, users with roles (requester, approver, finance), spending approvals, a consolidated monthly invoice with the business's tax number, and bank transfer against an invoice where configured [critical] | P1.X0-C, P0.26 | A request over the approval limit waits for the approver; a month's visits produce one consolidated invoice |
| P1.X4 | Website, customer-app and Admin UI for gifting and business accounts | P1.X0-C, P1.M4, P1.W1 | A payer books a visit for their parents on each client, and a business approver approves a request, against the mock server |

**Y. Any market by configuration** (Design §13.1, §13.4, §13.5; owner decision of 2026-12-30)

Market configuration already exists as data (P0.05, P0.13), and Ethiopia and Uganda are seed migrations. This workstream makes a new country something staff set up and take live in Admin, without a code change or a migration, and keeps country-specific code out of the product.

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.Y0-C | Contract: market set-up for Admin: markets with currency, languages, time zone and calendar display; cities, coverage zones (GeoJSON), address schema, phone formats, ID types, holidays and business hours, taxes and invoice numbering, legal-document versions, payment methods with gateway routing (credentials named by their secret, never sent), payout channels, messaging senders; the Market Pack checklist with each item's status; go-live | P0.29, P0.13 | Contract approved and merged |
| P1.Y1 | Backend: market set-up through the API on versioned configuration (P0.20) with the audit log; a market stays in draft until go-live; automatic checks for the checklist items the system can verify (Design §13.5) and staff-recorded evidence for the rest; customers cannot book or pay in a market that is not live; go-live requested by a super admin and approved only by the owner's account, never by the requester (D16). Move the remaining country literals into market configuration (the Ethiopian calendar display list in communications), and add an architecture test that fails the build on country, currency, phone-prefix or time-zone literals in production code outside seed migrations [critical] | P1.Y0-C, P0.13, P0.20, P0.28 | A test creates a new market only through the API, with the fake gateway and fake SMS, takes it live, and books and pays a visit in its currency with no code change or migration. Go-live is refused while any automatic check fails. A hardcoded `"ETB"` in production code fails the build. |
| P1.Y2 | Admin UI: market list and status, set-up by Market Pack section, coverage zones drawn on the map, payment methods and routing, translation status per language, go-live review and approval; designed in the Figma Admin frames first if they are missing | P1.Y0-C | A super admin sets up a new market against the mock server, sees every unmet checklist item, and takes it live once they pass |
| P1.Y3 | Clients carry no market (Design §13.5): the website, customer app and provider app take the market from the signed-in account, from the phone number's country code at first sign-in, or, for a website visitor, from a guess (location, then browser language) that the visitor confirms; never from the build (a default only in development). The user chooses when booking for another country and can switch market in the profile, which rebuilds the catalogue and checkout; the provider app does not switch. Currency, number, date and phone formats and the languages come from the market. | P1.Y0-C, P1.Y4, P1.W1, P1.M1, P1.K1 | On each client, switching between two seeded markets changes the catalogue, the currency and the payment methods without a new build. A first sign-in with another market's phone code opens that market. A release build has no market built in. |
| P1.Y4 | Cell-ready (Design §15.9): the market directory (live markets with their names, languages, phone codes and cell address) published from market configuration as a signed static file, updated when a market goes live; every client resolves its market's cell through the directory and keeps its last copy; no backend address in a release build; each cell's own domain for API, webhooks and payment links set by configuration; staff records per cell from the shared staff identity provider. Launch runs one cell; the tool that moves a market between cells is Phase 3. | P1.Y0-C, P1.Y1 | With two test cells in CI, each serving one market, a client resolves the right cell for each market, a payment webhook reaches the right cell, and moving a market's directory entry sends new sessions to the other cell without a client release. With the directory unreachable, clients keep working from their last copy. |

**W. Customer website foundation** (Design §6.1)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.W0-C | Contract: the customer account (profile, language, saved addresses with map pin, sub-city, woreda and landmark), my requests, orders, agreements and upcoming visits, receipts, notification preferences and push-device registration. Shared by the website (W1) and the customer app (M1 to M5). | P0.12 | Contract approved and merged |
| P1.W1 | Replace the starter page: brand shell (D3), Amharic and English with a language switcher and Ethiopic font, OTP sign-in, customer account with saved addresses (map pin, sub-city, woreda, landmark), my requests and orders, receipts | P0.07, P0.12, D3, P1.W0-C | WCAG 2.2 AA checks pass on the main pages. An Amharic page renders without broken Ethiopic glyphs. |

**M. Customer mobile app** (Design §6, §2.1; in the launch by the owner decision of 2026-12-24)

The customer app (`home-mobile/`, Expo) gives customers the same journeys as the website at launch, built from the approved Figma "Customer mobile" frames on the shared packages (api-client, design-tokens, i18n, forms). Self-service reschedule, skip and pause are workstream N, on both clients.

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.M0 | App foundation: replace the Expo starter with the brand shell (D3), design tokens, Figtree and Menbere fonts, Amharic and English with a language switcher, navigation per the Figma frames, the typed API client with the market, secure session storage, loading, empty, error and offline states | P0.07, P0.15 | The app runs on a low-end Android emulator; an Amharic screen renders without broken Ethiopic glyphs; lint, typecheck and tests pass in CI |
| P1.M1 | Sign-in and account: phone OTP sign-in with rotating refresh tokens, profile and language, saved addresses with map pin, sub-city, woreda and landmark | P1.M0, P1.W0-C, P0.12 | A customer signs in, adds an address and signs out on a throttled network; a stolen refresh token is refused after rotation |
| P1.M2 | Services and requests: service pages, the dynamic request form from the shared form schema, request status with the quote SLA, offer view with versions and revisions, acceptance | P1.M1, P1.A0-C | A customer completes the cleaning form in Amharic, then sees and accepts an offer, against the mock server |
| P1.M3 | In-app checkout: payment methods for the market, the hosted payment page in an in-app browser, the mobile-money "approve on your phone" waiting state, pending, success, failed and expired, retry and change of method with the earlier-payment acknowledgement [critical] | P1.M2, P1.D0-C | Every payment state from Design §10.5 has a screen; a retry after a failed attempt never starts a second charge without the customer's acknowledgement |
| P1.M4 | Orders, visits and plans: my orders and agreements, upcoming visits with the visit-day status, recurring plan view with its invoices, receipts, rating and feedback after a visit, contact and support | P1.M1, P1.E0-C, P1.W0-C | A customer follows a visit from booking to rating, and opens a receipt, against the mock server |
| P1.M5 | Push notifications: device registration, an Expo push adapter behind the communications module (fake adapter in CI), Amharic and English templates for offers, payment, visit-day and rating events, deep links into the app | P0.14, P1.M0, P1.W0-C | A test event sends one push per registered device, and its deep link opens the right screen |
| P1.M6 | Store readiness: app name and bundle IDs (D3), icons and splash from the Figma file, EAS build profiles and signed release builds in CI, store listings and privacy and data-safety declarations in Amharic and English, minimum app version check (with P1.L2), crash reporting (with P1.L3) | P1.M1 to M5, D3, owner task H.6 | A signed release build installs from internal testing on Android and iOS; the store checklist is complete except items owned by the owner track |

**K. Provider app** (Design §7)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.K1 | Sign-in, job offers with pay shown and accept or decline within the window, upcoming jobs, offline-cached job details | P0.09, P1.C0-C | A job offer can be accepted on a slow network. Job details stay readable offline. |
| P1.K2 | Visit day: en route, check-in code entry, start, complete; SOS button | P1.K1, P1.E0-C, P1.G3 | A provider completes a whole visit on a low-end Android emulator with network throttling |
| P1.K3 | Earnings: pending, available and paid amounts, pay statements, payout history | P1.K1, P1.F1 | Amounts match the ledger for a seeded provider |
| P1.K4 | Onboarding in the app: application, document upload with expiry, recruitment stage status, availability and leave requests | P1.K1, P1.B0-C | An applicant uploads their documents on a throttled network and sees their stage change when staff approve them |

**L. Operations and launch hardening** (Design §15.6, §16)

| ID | Task | Depends on | Done when |
|---|---|---|---|
| P1.L1 | Infrastructure as code for staging and production on the provider from D2: database with PostGIS and automated backups, Redis, object storage, secrets manager, TLS, separate configuration per environment | D2, H.5 | Staging is created from code. A restore from backup is rehearsed and documented. |
| P1.L2 | Deployment pipeline: build, migrate, deploy to staging on merge, deploy to production on approval; minimum app version check for mobile clients | P1.L1, P0.03 | A merged change reaches staging without manual steps |
| P1.L3 | Observability: error tracking, metrics, dashboards and alerts for API errors, webhook backlog, overdue timers and payment failure rate; uptime check | P1.L1 | A forced webhook-processing failure raises an alert |
| P1.L4 | Security review of identity, payments, payouts, promotions, safeguarding and personal-data access; dependency and secret scanning in CI | All Phase 1 workstreams merged | No open critical or high findings |
| P1.L5 | Analytics events for the Design §18 metrics (offer viewed, payment started, payment succeeded, check-in, automatic-assignment hand-overs, and so on) | P0.29 | Every Design §18 metric can be computed from staging data |
| P1.L6 | Ethiopia Market Pack seed: all seven categories with their forms (cooking with fasting and non-fasting menus, laundry, home organisation, childcare and elderly assistance with their sensitive fields), illustrative then real prices (D8) and pay rules (D1), policies (D7), templates, zones, holidays | D1, D7, D8 | The Market Pack checklist in Design §13.4 is complete in staging, except the items owned by the owner track |
| P1.L7 | Afaan Oromo (Latin script): the language in the market configuration, every message namespace and notification template translated and marked `needs-review`, the language switcher on every client | P0.07, P0.14 | `npm run i18n:check` passes with Afaan Oromo, and every client renders the main journeys in it |

### 5.2 Milestones

| Milestone | What it proves | Entry | Exit |
|---|---|---|---|
| **M1. Ops loop on fakes** | An operator can run a job end to end in Admin, with the fake gateway and fake SMS | Tasks P1.A1, A2, B1, B2, C1, C2, D1, E1, E2, F1, F2 and G1 merged | Golden journey J1 passes in CI against fakes, with the provider's response recorded by the operator in Admin instead of the app |
| **M2. Customers and providers in the loop** | The website, payment-link checkout, customer app and provider app work against the real backend | M1; tasks P1.W1, A3, D3, M1 to M5, K1, K2, K3, R1, R2 and G3 merged | Golden journeys J1 to J7 pass end to end in CI against fakes, using the real website, customer app and provider app |
| **M3. Automatic assignment and self-service** | Assignment runs in either mode, and customers change their own bookings | M2; tasks P1.C3, C4, C5, N1, N2, A4, A5, K4 and G6 merged | Golden journeys J8, J9 and J12 pass in CI against fakes |
| **M4. The complete product on fakes** | Every launch feature works end to end | M3; workstreams P, Q, S, T, V, X and Y, and tasks P1.D5, D6, G4, G5 and L7 merged | Golden journeys J1 to J17 pass in CI against fakes |
| **M5. Staging with real integrations** | Chapa and ArifPay sandboxes, real SMS, WhatsApp and Telegram, staging infrastructure, monitoring, security review | M4; decisions D2 and D4; owner tasks H.2 and H.12 (sandbox keys), H.3, H.5, H.11 and H.13; tasks P1.D2, D4, G2 and L1 to L5 merged | Golden journeys J1 to J17 pass in staging; reconciliation runs nightly for both gateways with no unexplained exceptions |
| **M6. Launch: first real paid visits** | The business works with real money and real people, in every launch category | M5; owner tasks H.1, H.2 and H.12 (live keys and payout access), H.7 to H.10 and H.14 to H.16 done; decisions D1, D7, D8, D11, D13 and D15 made; task P1.L6 complete | Real customers pay real invoices through Chapa and ArifPay, real providers complete visits in each launch category, and providers are paid out and reconciled |

Throughout this plan, "D1" to "D16" are owner decisions (Section 3.1), "H.1" to "H.16" are owner tasks (Section 3.2), and "J1" to "J17" are golden journeys (Section 5.3). Agent tasks always carry their workstream letter and number, for example P1.D1.

### 5.3 Golden journeys (the Phase 1 end-to-end suite)

| ID | Journey |
|---|---|
| J1 | A customer phones. An operator creates the request on their behalf, builds an offer, assigns a provider who accepts in the app, and sends a payment link by SMS. The customer pays. The provider checks in with the code and completes the visit. The customer rates it, the earning becomes available, a payout batch is approved and paid, and reconciliation matches. |
| J2 | A customer submits a cleaning request on the website in Amharic, receives an offer within the quote SLA, accepts it and pays. |
| J3 | A 4-week recurring plan: cycle invoice, reminder, payment, the next cycle's invoice; one visit skipped through an ops change request. |
| J4 | The first provider declines, the response window of the second expires, the third accepts; the holds on the first two are released. |
| J5 | A mobile-money payment fails, the customer retries with another method, and exactly one payment succeeds. A duplicated webhook changes nothing. |
| J6 | A customer cancels inside the late-cancellation window: a fee invoice is issued, the provider receives their configured share, and the timeline shows every step. |
| J7 | A customer signs in on the customer app in Amharic, submits a cleaning request, receives the offer as a push notification, accepts and pays in the app, follows the visit and rates it. |
| J8 | J4 with the service in automatic mode: the backend offers the job three times with no staff action. Then a job whose candidates all decline is handed over to the queue with one alert, and an operator assigns it by hand. |
| J9 | A customer reschedules a plan visit inside the policy window in the app, sees the fee first, confirms, and the visit is re-assigned. |
| J10 | A live-out housekeeper placement: shortlist of three, meet-and-greet, trial, first monthly invoice paid, the provider leaves, and a replacement is found within the guarantee with a pro-rata credit for the gap. |
| J11 | A childcare visit: only providers with the enhanced-tier checks and a meet-and-greet are assignable, the details of the child are shown only to the assigned provider, and the supervisor reviews the first visit. |
| J12 | A binding instant price: the customer picks a slot with capacity, pays within the hold, and the booking is assigned after payment; when assignment fails, the refund is automatic. |
| J13 | A provider requests a one-hour extension, the customer approves and pays the added invoice in the app, rates the visit and tips; the tip reaches the provider in full. |
| J14 | A diaspora payer books an elderly-assistance visit for a parent with an international card; the parent gets SMS updates without an account, and the payer gets the family-update summary. |
| J15 | A business account: a requester books a cleaning visit for one of its sites, the approver approves it, and the month ends with one consolidated invoice paid by bank transfer. |
| J16 | A referred customer completes a first paid booking in Afaan Oromo; both customers get their credit once; Chapa fails health checks and the referrer's next checkout routes to ArifPay. |
| J17 | A super admin sets up a second market entirely in Admin, with the fake gateway and fake SMS. Go-live is refused until its Market Pack checklist passes. Then a customer in that market books and pays a visit in its currency and language on the website and the app, and nothing changes for customers in Ethiopia. |

### 5.4 Parallel plan for Phase 1

```
Agent tasks only, without the "P1." prefix. Items in the same row can run in
parallel; arrows are dependencies; contracts merge before their row below.

 Contracts     A0-C  B0-C → C0-C  D0-C  E0-C  W0-C
                │     │      │     │     │
 Backend       A1    B1  →  C1    D1    E1 → F1 → F2      R1 (after C1)   G1  G3
               SL (scheduling snapshot) → C1
                                  D2 (needs owner task H.2) → D4
 Admin UI      A2    B2     C2          E2                R2
 Website       W1 → A3, D3
 Customer app  M0 → M1 → M2 → M3, M4;  M5 with the backend;  M6 at the end
 Provider app  K1 → K2, K3, K4
 Hardening     L1 → L2, L3 (after D2)   L5, L7 any time   L4, L6 at the end

 Second wave (contracts can start as soon as their parents merge):
 Contracts     C3-C  N0-C  A4-C  P0-C  S0-C  T0-C  V0-C  Q0-C  X0-C  Y0-C
 Backend       C3 (after C1)  C5   N1 (after R1)  A4 (D11)  P1 (D1)  T1 → S1
               V1  Q1  X1, X3  X2 (D14)  D5 (H.12) → D6  G4 (H.11)  G5 (H.13)  G6  Y1 → Y4
 Admin UI      C4  P2  S2  T3  Q2 (Admin part)  X4 (Admin part)  Y2
 Clients       A5  N2  P3  V2  Q2  X4  T2 (provider app)  Y3
```

With 3 to 4 implementers, a good order is: all first-wave `-C` contracts first, then backends A1, B1, D1 and E1 with the Admin, website and customer-app UIs against mocks, then C1, R1, the customer app and the provider app. Start the second-wave contracts while those run, then C3 and C4 (automatic assignment), N, T before S, P, V, Q and X, then payouts, integrations and hardening. Start Y0-C, Y4 and Y3 early, because every later client screen should take the market and its cell from the account and the directory rather than the build. The owner decisions D1, D11, D13, D14, D15 and D16 gate only the tasks that name them, so build the rest first.

---

## 6. Later phases (milestone level)

Each later phase starts with a **re-planning task**: the orchestrator reviews what the previous phase taught (metrics, support tickets, operator feedback, open questions) and writes the detailed task tables for the phase in this document, which the owner approves.

| Phase | Milestones | Entry criteria |
|---|---|---|
| **2. Further markets** (repeated for each country) | The country's Market Pack set up in Admin (workstream Y), adapters for any gateway, payout channel or messaging provider not yet supported, translations for any new language, and local legal, tax and data-protection configuration. Uganda is the first planned: UGX, an aggregator adapter for MTN and Airtel Money, mobile-money payouts (Design §10.4, §13.3). | M6 reached; unit economics positive per visit in the launch market (Design §18); for each country, a local legal entity and gateway contract in progress, and its Market Pack signed off before go-live (D16) |
| **3. Scale** | More cities in existing markets; binding prices for more services; direct telco integrations; Tigrinya; analytics warehouse; the tool that moves a market to its own cell, used when a data-residency law, size or risk requires it (Design §15.9) | Per market |

---

## 7. Risks

| Risk | Effect | Mitigation |
|---|---|---|
| Agents invent business rules where the design is silent | Wrong prices, illegal terms, unsafe behaviour, all looking plausible | Rule 3 (stop and ask); [critical] marking; owner reads critical pull requests line by line |
| Inconsistent patterns across modules built by different agents | A codebase that is hard for the next agent to understand | Reference module first (P0.05); module boundary test; patterns change only in their own task |
| Tests that pass without testing anything | False confidence, especially in money code | Rule 5; reviewer checks that each criterion has a failing-first test; optional mutation testing on pricing, billing and ledger |
| Parallel merge conflicts | Lost work and broken `main` | Path ownership, per-module contracts and migrations (Section 1.3); short-lived branches; 3 to 4 parallel agents at first |
| Outdated framework knowledge | Code that uses removed APIs | Rule 7; versioned docs; CI builds every app |
| Owner review becomes the bottleneck | Pull requests queue up, branches go stale | Small tasks; agent review before owner review; owner reads critical pull requests closely and skims the rest |
| External dependencies arrive late (Chapa live keys, SMS sender ID, legal entity) | Software ready but launch blocked | Owner track starts on day one; fake adapters keep the build moving |
| Amharic text produced by AI is wrong or unnatural | Customers and providers mistrust the product | `needs-review` marking; H.10 native-speaker review before launch |
| Building the platform without people to run it | Launch blocked at M4 | H.8 and H.9 treated as critical path |

---

## 8. Maintaining this plan

- The orchestrator updates task status on the board, not in this document.
- This document changes when tasks are added, split, merged or re-ordered, or when a phase is re-planned. Each change is its own small pull request.
- A task that turns out to be bigger than a few agent sessions is split before work continues.
- When the design document changes, the orchestrator checks which tasks it affects and updates them in the same pull request or the next one.
