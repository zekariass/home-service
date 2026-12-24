# Phase 0 exit criteria: where each is checked

Plan §4 ends Phase 0 with five exit criteria, and task P0.29 makes them an automated suite ("All Phase 0 exit criteria pass in CI"). This page maps each criterion to the test or CI job that checks it, and says what is still missing.

The exit-criteria tests are in `home-service-api/src/test/java/com/homeservice/api/phase0/`. They are ordinary `@IntegrationTest` classes, so the CI `api` job runs them with every other test (`./mvnw verify`). To run only them:

```sh
cd home-service-api
./mvnw test -Dtest='*ExitCriterionIntegrationTest'
```

They use only the modules' published services and the real HTTP endpoints. They never write another module's tables to set up a state. The SQL in the tests is test-only, and each use is noted in `Phase0Fixtures`:

- **Read-only lookups** the published APIs don't offer yet: `ledger_transactions` (the IDs of a payment's transactions) and `shared_webhook_inbox` (how many times an event was stored).
- **The waits for the asynchronous steps** (`Phase0Fixtures.awaitQuiet`), which read `event_publication`, `payment_attempts`, `invoices` and `shared_webhook_inbox`. The publication rule is H-1a's `billing.ListenerCompletion`.
- **The clean-up** after each test. It deletes from `shared_timer`, `payment_attempts`, `payment_intent_invoices`, `payment_intents`, `change_requests`, `occurrences`, `schedules` and `agreements`, and it also **updates** billing's `billing_schedules` (ends each schedule) rather than deleting it. The clean-up of `CleaningServicePublishingExitCriterionIntegrationTest` deletes its `services` row.

Every price, rate and amount in them is illustrative (Design §5.2).

| # | Exit criterion (Plan §4) | Checked by | Status |
|---|---|---|---|
| 1 | `docker compose up` plus one command starts the API, Admin, website and provider app locally against PostgreSQL with PostGIS and Redis. | Manual (see below) | **Partly met.** Not automated. |
| 2 | CI runs on every pull request: API build and tests (Testcontainers), module boundary test, contract check, and lint, typecheck and build for every frontend. | `.github/workflows/ci.yml` | **Met.** Every frontend on `main` has its job, the provider app's included (P0.09, #48). |
| 3 | An operator can sign in to Admin, edit and publish a versioned cleaning service with a form and a price, and see the price test cases pass. | `CleaningServicePublishingExitCriterionIntegrationTest` (backend) | **Backend met.** Sign-in is blocked by D5; the Admin screen waits for P0.29b and P0.29c. |
| 4 | An agreement created in a test generates occurrences and an invoice, and posts balanced ledger entries. | `AgreementInvoiceLedgerExitCriterionIntegrationTest` | **Met, with a fulfilment stand-in for the earning and no invoice posting.** The test records the earning the way fulfilment will (P1.E1), and an issued invoice has no ledger posting (open question, section 4). |
| 5 | A payment through the fake gateway, including its webhook, moves an invoice to paid exactly once, even when the webhook is delivered twice. | `WebhookPaysInvoiceOnceExitCriterionIntegrationTest` | Met. |

## 1. Local start

What exists:

- `docker compose up -d --wait` (`npm run infra:up`) starts PostgreSQL with PostGIS (`postgis/postgis`), Redis, Mailpit and the S3-compatible object storage.
- `npm run dev:api` starts those services and then the API with the `local` profile.
- `npm run admin` starts Admin on port 3001, and `npm run web` starts the website.
- `npm run mobile` starts the customer app's Expo dev server.
- `npm run provider` starts the provider app's Expo dev server (P0.09).

What is missing:

- **One command.** Starting everything takes four commands in four terminals: `dev:api`, `admin`, `web` and `provider`. A root script that starts them together (and stops them together) is a follow-up of P0.29.
- **Automation.** Nothing in CI starts the stack. A smoke job that runs `docker compose up`, the one command and a health check of each app would make this criterion automated too.

## 2. CI on every pull request

The workflow runs on every pull request and every push to `main`:

| Part of the criterion | Job and step |
|---|---|
| API build and tests with Testcontainers | `api`: `./mvnw -B -ntp verify` |
| Module boundary test | `api`: `ModularityTests` (Spring Modulith), with `ClockUsageTests`, `MoneyBoundaryTests` and `NativeQueryScopingTests` |
| Contract check | `api`: `ApiContractIntegrationTest` and `ContractLayoutTests`; `contract`: lint, breaking-change check against the base, generated client up to date, mock server |
| Website lint, typecheck, build | `website` |
| Admin lint, typecheck, test, build | `admin` |
| Customer app lint, typecheck, build | `mobile` |
| Provider app lint, typecheck, test, build (Android export) | `provider` |
| Shared packages | `packages` |
| Migrations | `migrations` |

## 3. Publishing a cleaning service and its price

`CleaningServicePublishingExitCriterionIntegrationTest`, through `CatalogueAdministration`, `ServiceForms`, `PricingAdministration`, `PricingService` and `AuditLog`:

- An operator creates a cleaning service in the seeded Ethiopia market, with variants, and publishes its customer form (version 1).
- They draft the price book with three price test cases and run them. Each case shows its expected and computed total, and all three pass.
- The maker sends it for approval and cannot approve it themselves. A second operator runs the test cases, and approving with that run's fingerprint publishes version 1 (Design §5.6, §9.2). An approval with the fingerprint of another run is refused.
- The submission, the approval and the form's publication are in the audit log, with who acted and the test run reviewed. The market's audit chain verifies.
- A customer's answers are priced with version 1, and the price snapshot names that version.
- Version 2 changes the price. Its own test cases pass, and the checker sees each price of version 1's test cases that changed, with the expected and the new price. Once it is approved, new quotes use version 2, both versions stay in the history, and the snapshot still reproduces version 1's price.
- A version whose own test case fails cannot be sent for approval.

Not covered:

- **Signing in to Admin.** This is blocked by decision D5 (the identity provider). Admin has only a development sign-in placeholder.
- **The Admin screen.** The staff API it needs is P0.29b, a contract-first pull request. The screen itself, P0.29c, follows once that contract is merged.
- **Versioning the service record.** The design versions a service's form and its price book (Design §5.6), and those are what the test publishes. The service record itself has no versions.

## 4. Agreement, occurrences, invoice, ledger

`AgreementInvoiceLedgerExitCriterionIntegrationTest`. Both tests create the agreement through `AgreementService.createFromAcceptedOffer`, as the booking module will (Plan P1.A1), and start billing with `BillingService.startBilling`. They cover two agreement kinds:

- **One-time order.** One visit is generated at 09:00 local time. Its invoice is issued with a number, for the agreed price, with one visit line, and the visit is locked as invoiced. Paying the invoice through the fake gateway marks it paid. Billing then confirms the agreement (it becomes `ACTIVE`), and the ledger gets one `payment-received` transaction that balances: it debits `CUSTOMER_RECEIPTS` and credits `PLATFORM_REVENUE` with the invoice total. The provider's pay for the visit is then worked out by the pay rules (a pay book published through maker-checker approval) and recorded as an earning by a stand-in for fulfilment, the way fulfilment will record it (P1.E1). Its `earning-accrued` transaction balances too: it debits `PLATFORM_REVENUE` with the gross ETB 280.00 and credits the provider's `PROVIDER_PAYABLES_PENDING` with the net pay. The net is the gross, because the market's withholding is the ledger's placeholder (none). A withheld amount would be a third line, crediting `TAXES_WITHHELD`, and the test expects it if there is one. Finally, the ledger's ETB trial balance for the market is zero.
- **Recurring plan.** Nine visits are generated (Monday, Wednesday and Friday for three weeks). The first cycle's invoice is issued for nine visits at the agreed price each, and every generated visit is locked as invoiced. Payment confirms the agreement, the payment's transaction balances with the same two entries for the cycle's total, and the trial balance is zero.

An issued invoice has no ledger posting. The ledger has no receivable account, and how revenue is treated is an open question (P0.26 and P0.27). The flow's ledger entries are therefore the payment and the earning.

## 5. Webhook delivered twice

`WebhookPaysInvoiceOnceExitCriterionIntegrationTest`. The invoice is a one-time order's first invoice. The payer raises a payment intent and starts an attempt with the fake gateway, and the gateway then signs webhooks that are posted to the real endpoint, `POST /api/v1/payments/webhooks/fake/ET`:

- **Twice and out of order.** The success event is delivered, then an older "pending" event, then the success event again under the same event ID.
- **Twice at once.** The same success event is delivered by two concurrent requests.

Every delivery gets a 2xx answer, and the inbox stores each event once. In both cases the result is that of a single delivery: the attempt succeeded, the intent is allocated, the invoice has exactly one transition to `PAID`, there is one allocation and one balanced `payment-received` transaction (debit `CUSTOMER_RECEIPTS`, credit `PLATFORM_REVENUE`), and the agreement has exactly one transition to `ACTIVE`. The transitions are counted only after every listener about the payment, the invoice and the agreement has finished, so a late duplicate would show.

## Gaps in published APIs (follow-ups)

- The ledger publishes no lookup of transactions by business reference. The tests look up the IDs of a payment's transactions in `ledger_transactions` (read-only), then read the transactions through `LedgerService.getTransaction`.
- The webhook inbox has no published read API. The tests count stored events in `shared_webhook_inbox` (read-only) to show that a duplicate was absorbed.
- The fake gateway, `billing.payment.gateway.fake`, is internal to billing. The tests use its development hooks (`complete`, `webhookBody`, `webhook`) to play the outside gateway, as the billing module's own tests do.
