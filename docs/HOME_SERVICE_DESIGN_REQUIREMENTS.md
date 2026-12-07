# home-service — Product and UI/UX Design Requirements

**Document purpose:** Design brief for Claude to produce the UX flows, screen designs and interactive prototype for future implementation of home-service.

**Product type:** Independent, multi-platform managed home-services product with a customer-facing mobile app, customer website, dedicated home-service Admin console and a separate home-service backend.

**Initial launch market:** Ethiopia. The product must be designed for expansion to additional countries.

---

## 1. Product Overview

home-service is a managed home-services platform. Customers select and configure a domestic service, submit a request, receive a confirmed price and provider arrangement from home-service, and pay inside the application. home-service assigns registered service providers, oversees fulfilment and manages provider earnings and payouts.

This is **not an open directory marketplace**. Customers do not independently search a directory of providers and negotiate with them. home-service controls the service catalogue, pricing rules, customer offers, provider assignment and service-management process.

### Product principles

- The customer buys a service from home-service, not directly from an individual provider.
- home-service controls service definitions, service options, package inclusions and pricing rules.
- Services can be one-time or recurring, depending on their configuration.
- The customer submits a request before paying. home-service confirms the requirements, price and provider availability, then asks the customer to pay online through the app or website.
- A booking is confirmed only after successful payment verification.
- home-service assigns and manages providers and monitors service fulfilment.
- Providers receive earnings through home-service's provider settlement process.
- Customers can pay securely online through the home-service mobile app or customer website using payment methods enabled for their market.
- Recurring plans support advance payment reminders before each payment cycle is due, as well as due, overdue and payment-failure notifications.
- The operations team may contact customers and providers through in-app communication and by phone. Every operational contact and its outcome must be logged against the relevant request, booking, provider assignment or visit.
- The Admin console must support operational status tracking from request submission through provider assignment, customer acceptance, payment, service delivery and completion. Status history must identify who or what changed a status and when.
- Service categories and their normal options must be manageable through administration, without requiring code changes for routine catalogue changes.
- The design must support future countries, currencies, languages and local operating rules.

## 2. Product and Platform Structure

home-service is a standalone product. It must have independent applications, backend, database, administration, integrations and deployment boundaries, and must not depend on another product.

### 2.1 Applications and frontends

- **Customer mobile application:** React Native with Expo and TypeScript.
- **Customer website:** Next.js. It must provide the relevant customer-facing home-service journeys on the web, with responsive layouts and behaviour appropriate to desktop and mobile browsers.
- **Admin console:** Next.js, as a dedicated administration application for home-service. It communicates only with the independent home-service backend and is not part of another product's Admin console.
- **Provider experience:** A provider-facing workflow is required for onboarding, assignments, job details, availability and fulfilment updates. The exact packaging (provider role within the mobile app, a dedicated provider app, or a web portal) is not yet locked. Design the workflows so they can be delivered through the chosen provider interface without depending on any other product backend.

### 2.2 Independent backend and data ownership

- **Backend:** Spring Boot, exposing REST APIs for the mobile app, customer website and home-service Admin console.
- **Database:** PostgreSQL with PostGIS enabled for geographic queries, service coverage areas, distance calculations and location-aware provider assignment.
- home-service must have its **own backend, database, authentication/session handling, API deployment, configuration, secrets and operational environment**. Do not connect home-service business logic to another product backend or database.
- home-service must have its own repository and independently deployable backend and frontend applications. Keep deployment and runtime boundaries independent.
- Do not assume that home-service shares identity records, customer tables, provider records, payment workflows, notification services, messaging services, storage configuration or Admin permissions with another product. Integrate directly with third-party services where required, using home-service's own configuration and credentials.
- A future single sign-on or cross-product account experience may be considered separately. It must not create a runtime dependency on another product backend or compromise home-service's independent data ownership.
- The home-service Admin console is the administration surface for home-service. Do not place home-service operations in another product's Admin console.

### 2.3 Backend architecture direction

- Start with a **modular monolith** in Spring Boot, organised around clear business modules. Do not introduce microservices for the initial release without a demonstrated operational need.
- Use REST APIs and explicit request/response DTOs. Do not expose persistence entities directly through API responses.
- Use Flyway for version-controlled database migrations. Production schema changes must not rely on automatic Hibernate schema generation.
- Use Spring Data JPA / Hibernate for ordinary domain persistence, with JDBC for specialised SQL workloads, including PostGIS queries, complex reporting and carefully selected bulk operations. Detailed guidance appears in the engineering architecture section.
- Keep database transactions and business rules in the backend. Frontends must not calculate authoritative prices, commissions, provider earnings or booking eligibility.


## 3. Initial Service Catalogue

The following seven categories define the initial catalogue. The catalogue must be data-driven and extensible so administrators can add, edit, deactivate or localise categories and services in future.

| Main service | Initial service options / examples |
|---|---|
| House cleaning | One-time deep cleaning, regular cleaning, half-day and full-day |
| Household assistance | Part-time, full-time, daily and recurring |
| Cooking | One-time cooking, daily cooking and weekly schedules |
| Laundry and ironing | Standalone service or inclusion in cleaning packages |
| Home organisation | Folding clothes, organising rooms and general tidying |
| Childcare | Babysitting, part-time and full-time nanny services |
| Elderly assistance | Companionship and non-medical household assistance |

**Explicit exclusion from initial scope:** Plumbing and electrical services are not part of the initial home-service catalogue.

The examples above are initial catalogue concepts, not fixed UI enums. The Admin console must allow administrators to add further services and configure their options.

## 4. Configurable Service and Pricing Model

The customer experience must not rely on a single fixed package structure. Each service has its own configurable questions, options, scheduling rules, inclusions and price calculation.

### 4.1 Configurable service setup

The Admin design must allow authorised administrators to configure, as appropriate for each service:

- Service name, description, category, imagery and availability by country/market/city.
- Service variants or service types (for example, deep cleaning and regular cleaning).
- Customer form fields and questions.
- Selectable options, required fields, optional fields and conditional questions.
- Service duration options, such as half-day, full-day or a number of hours.
- One-time and recurring availability.
- Allowed weekdays, visit frequency and service-cycle duration.
- Property and household attributes relevant to the service.
- Service inclusions and exclusions.
- Add-ons and additional charges.
- Pricing model and configurable pricing rules.
- Cancellation, rescheduling and refund policies.
- Provider skills, qualifications and verification requirements.

Routine catalogue changes should be possible through Admin configuration. The design should not suggest that arbitrary new business logic can always be created without engineering; new fulfilment workflows may still require implementation.

### 4.2 Pricing models to support

The pricing configuration should be able to support:

- Fixed price.
- Hourly price.
- Half-day / full-day price.
- Daily price.
- Per-visit price.
- Package price.
- Recurring price (for example, weekly or four-week service cycles).
- Variable or calculated price based on selected dimensions.
- Additional options / add-on charges.
- Request-and-confirm / quotation-style pricing when an exact price cannot be confirmed immediately.

Do not hardcode prices in the designs. Use realistic placeholder values and clearly mark them as sample data.

### 4.3 Example: cleaning configuration

A cleaning request may ask for:

- Property type.
- Number of bedrooms, total rooms and bathrooms.
- Cleaning type (one-time deep cleaning or regular cleaning).
- Half-day, full-day or configured visit duration.
- One-time or recurring service.
- Selected weekdays (for example, Monday, Wednesday and Friday).
- Number of visits per week.
- Number of hours per visit, where applicable.
- Service-cycle duration (for example, four weeks or another configured term).
- Household size, where relevant.
- Inclusions such as laundry, ironing, dishwashing and home organisation.
- Whether cleaning materials are provided by the customer or included, where supported by the service rules.

The final price can depend on the selected property size, visit duration, days per week, schedule, cycle and inclusions. The customer must see a clear breakdown and know what is excluded.

### 4.4 Service-specific forms

Do not force every service into the cleaning form. Cooking, household assistance, laundry, childcare and elderly assistance need their own configurable questions. For example:

- Cooking: number of people, meals, hours, days, frequency and ingredient responsibility.
- Household assistance: duties, hours per shift, days per week and duration.
- Laundry: volume or item count, ironing requirements and collection/delivery options if offered.
- Childcare: child count and ages, hours, days and care requirements. Sensitive information must be collected only when necessary and handled appropriately.
- Elderly assistance: requested non-medical tasks, schedule and support requirements. Do not present the service as clinical or medical care.

## 5. Customer App — Required Experience

Design the customer experience for the home-service mobile app and responsive customer website.

### 5.1 Main areas / screens

At minimum, consider:

1. Welcome, sign-in, registration and account recovery using home-service's independent identity and authentication system. Do not assume shared accounts or sessions with another product.
2. Home screen with service categories, featured services and active orders.
3. Service category and service detail pages.
4. Dynamic service configuration/request form.
5. Address and service-location selection.
6. Date, time and recurring schedule selection.
7. Request review and submission.
8. Request status / home-service confirmation progress.
9. Final offer screen showing confirmed service scope, provider arrangement, schedule, inclusions, exclusions, price and terms.
10. In-app checkout and payment-method selection.
11. Payment result and booking confirmation.
12. Order details and scheduled visits.
13. Reschedule / cancellation request flow.
14. Service progress and completion confirmation.
15. Ratings, feedback, complaints and support.
16. Order history and receipts.
17. Profile, addresses, preferences, language and country/market settings.
18. Payment history, upcoming recurring payment dates, payment reminders, invoices/receipts where applicable, and payment retry/update flow.
19. Communication history or contact timeline for relevant service requests and bookings, showing in-app messages and any phone contact recorded by the operations team.

### 5.2 Customer booking journey

The core flow is:

1. Customer browses and selects a service.
2. Customer completes the service-specific configuration form.
3. Customer chooses one-time or recurring schedule where permitted.
4. Customer supplies the service address and required details.
5. Customer reviews the request and submits it. **No payment is taken at this initial request stage.**
6. home-service reviews the requirements, checks availability and identifies a suitable provider.
7. home-service sends a final offer with confirmed price, schedule, service inclusions/exclusions and provider arrangement.
8. Customer accepts the offer and pays inside the app.
9. Backend payment verification succeeds and the order becomes confirmed.
10. Provider fulfils the service; the customer can track relevant status and scheduled visits.
11. Customer confirms completion or raises an issue, according to the service workflow.

Show clear expiry or response deadlines for offers where configured. The provisional provider allocation should not remain blocked indefinitely if the customer does not pay. Admin must be able to configure the payment window and reassignment rules.

The customer-facing status must reflect the authoritative backend state. If the operations team contacts the customer by phone, staff must record the contact outcome and update any resulting request/offer details in the Admin console. A phone conversation alone must not silently change an accepted offer, price or booking state: revised commercial terms must be shown to the customer and accepted through the recorded app/web acceptance flow before payment.

### 5.3 One-time and recurring orders

- One-time bookings represent an individual service engagement or visit.
- Recurring orders represent an agreed service plan/cycle and generate individual scheduled visits.
- A recurring plan may specify days per week, visits per week, hours/duration per visit, cycle length and inclusions.
- The same provider should be preferred for recurring visits when practical and available, but the system must support reassignment.
- Customers should be able to request a change, skip, reschedule or cancel an individual visit when allowed by the applicable policy.
- Clearly distinguish the recurring service order from its individual scheduled visits.
- Four-week cycles are a useful example, not a universal hardcoded duration.
- Do not silently auto-renew. Any automatic renewal must be an explicit, market- and service-configurable customer agreement.
- Send configurable reminders before the next recurring cycle payment is due. The reminder must show the plan, amount, currency, due date and a direct route to the secure online payment screen.
- Support reminder delivery through available customer notification channels (for example, push notification, email or SMS where enabled for the market and customer preferences). Record reminder delivery/attempt status where the channel supports it.
- Notify customers when a payment becomes due, remains overdue, fails or is successfully completed. Provide a clear retry or payment-update path for failed payments.
- Reminders do not authorise an automatic charge. Any recurring auto-payment must be a separate, explicit opt-in and supported by the selected payment gateway and local rules. Without that consent, the customer actively makes each cycle payment online.

## 6. Provider Experience and Operations

home-service manages a registered provider network. Providers are not publicly selected and contracted directly by customers through a provider directory.

Design the provider-facing experience to support:

- Registration / onboarding and profile details.
- Identity and document submission.
- Service skills and supported service categories.
- Service coverage areas and location.
- Availability and working schedule.
- New assignment notification.
- Assignment details: service, date/time, duration, customer location, task scope and relevant instructions.
- Accept / decline within a configured response window.
- Reassignment when declined, expired or unavailable.
- Confirmed upcoming jobs and recurring visit schedule.
- Job status updates (for example, accepted, travelling if applicable, arrived, started, completed).
- Attendance/check-in and completion evidence where appropriate.
- Customer feedback and incident reporting.
- Earnings history, pending/available earnings and payout requests/status.

Assignment should consider service skills, verification status, geographic coverage, availability, workload and performance. The initial design should show a rule-based assignment workflow; AI-based assignment is not required.

### 6.1 Operations-led provider search and manual assignment

The operations team and authorised Admin users must be able to actively search the registered provider network and manually assign a provider to a customer request or job. This is a core operational capability, not an optional future feature.

The Admin console must provide a provider search/results experience (list view and, where useful, map view) with filters for:

- Distance from the customer's service address, using a configurable radius or distance range and nearest-first sorting.
- Service category and the provider's specific skills/service capabilities.
- Availability for the requested date, time and expected duration, including schedule conflicts and already assigned work.
- Service coverage area and whether the customer's address is inside the provider's supported area.
- Provider verification/approval status and any required qualifications.
- Current workload and relevant performance/continuity information.

Each candidate result should show enough information for an operator to make a safe decision, including provider name/profile, relevant categories or skills, approximate distance from the job, availability indication, verification status, current workload and any relevant assignment constraints. Do not show providers as assignable when mandatory requirements fail; explain the reason where practical.

Authorised staff must be able to:

- Open the customer request and view its service requirements, location, requested schedule and any special instructions.
- Search and filter eligible providers using the criteria above.
- Select a provider and create an assignment, or assign a provider manually where an operational override is justified.
- Record the assignment reason/override reason when bypassing a normal recommendation or constraint. Do not allow an override to bypass non-negotiable safety, qualification or legal requirements.
- Notify the provider through the app and, where needed, contact them by phone to confirm availability and acceptance.
- Record whether the provider accepted, declined, did not respond, or confirmed by phone; include who recorded it and when.
- Reassign the job if the provider declines, becomes unavailable or fails to respond within the configured window.

Use PostGIS for nearby-provider filtering, coverage checks and distance calculations. The backend must perform the authoritative eligibility and assignment checks; the Admin UI must not determine eligibility solely from client-side calculations.

### 6.2 Phone and in-app communications with customers and providers

The platform operations team may communicate with both customers and providers through:

- In-app messaging/communication associated with a request, booking, assignment or scheduled visit.
- Direct phone calls using the customer's or provider's stored contact number, where permitted and appropriate.

The Admin console must provide an easily accessible contact panel from the relevant customer request, booking, provider profile, assignment or visit. Staff must be able to record a phone contact even when the call takes place outside the application.

Each communication log entry should capture, as applicable:

- Related request, booking/order, recurring plan, provider assignment or individual visit.
- Customer/provider/contact participant and phone number or in-app conversation reference.
- Channel (in-app or phone), inbound/outbound direction and contact date/time.
- Staff member responsible for the contact.
- Outcome, such as reached, no answer, busy, call back requested, provider accepted, provider declined, customer needs clarification or issue escalated.
- Concise operational notes and any agreed next action/follow-up date.
- Any resulting status or detail change, with a link to the corresponding status-history event.

Phone contact must not be treated as automatically successful or as proof that a customer accepted a price or paid. Staff must explicitly record the outcome. Material changes to service scope, price, schedule or terms must be reflected in a revised offer and presented to the customer for recorded acceptance through the app or website. Payment is still made online through the platform.

Do not assume calls are recorded. If call recording is ever introduced, it requires a separate legal, privacy, consent and retention assessment for each market.

### 6.3 Accurate operational status tracking and audit history

The Admin console must provide a chronological timeline for every request/order and recurring plan, with linked assignment, payment, communication and visit events. Each event must show the event/status, timestamp, actor (customer, provider, staff member, system or payment gateway), source/channel and reason or note where appropriate.

Keep these status domains separate rather than compressing everything into one status field:

- **Request:** draft, submitted, under review, clarification required, ready for provider search, awaiting provider, offer preparation, offer sent, withdrawn, rejected or expired.
- **Provider assignment:** candidate identified, offered to provider, awaiting provider response, accepted, declined, expired, cancelled or reassignment required.
- **Offer:** draft, sent, accepted, rejected, expired, withdrawn or superseded by a revised offer.
- **Payment:** pending, processing, successful, failed, expired, partially refunded, refunded or disputed (as applicable).
- **Booking/order:** awaiting payment, confirmed, scheduled, in progress, completed, cancelled or under issue review.
- **Individual visit:** scheduled, provider confirmed, en route (where used), arrived, started, completed, missed, skipped, reschedule requested, rescheduled or cancelled.
- **Communication:** contact attempted, reached, no answer, follow-up required, resolved or escalated. These are communication outcomes, not booking statuses.

The precise allowed values and transitions should be implemented as controlled state machines and can be refined during engineering. Every state transition must be validated by the backend and appended to an immutable or tamper-evident history. Do not silently overwrite prior statuses. Record the previous and new state, timestamp, initiating actor/source, and reason where appropriate.

When staff learn new information by phone, they must log the call and then make the relevant controlled update. When providers or customers update status in the app, the same authoritative backend state and timeline must be reflected in the Admin console and other interfaces. Do not infer a status from a phone call, message being sent, notification delivery or payment redirect alone.

For childcare and elderly assistance, design enhanced verification and safeguarding checkpoints. Childcare and elderly assistance are not ordinary low-risk cleaning categories.

## 7. Payments, Earnings and Payouts

**All customer payments must be initiated and completed through home-service secure online checkout in the mobile app or customer website.** Customers should not be asked to pay providers directly for home-service orders.

### 7.1 Payment sequence

- Customer submits a request without payment.
- home-service confirms requirements, schedule, price and provider availability.
- Customer accepts the final offer and pays online through the app or website.
- The backend verifies the payment (including gateway confirmation/webhook) before the booking is confirmed.
- Service is delivered.
- Provider earnings are recorded and become eligible for settlement under the configured policy.

### 7.2 Financial features to design

- Secure online checkout from both the React Native/Expo mobile app and the Next.js customer website.
- Market-configurable payment gateway integration and supported online payment methods; show payment method availability by country/market.
- Customer payment history and upcoming recurring-cycle payment schedule.
- Configurable recurring payment reminders, due/overdue notices, payment-success notices and payment-failure/retry notifications.
- A secure hosted/tokenised gateway flow where supported. Do not store raw card details or payment credentials in the home-service database.
- Supported country-specific payment methods.
- Payment status and transaction receipt.
- Payment failure, retry and expiry states.
- Refunds and reversals.
- Configurable platform commission / margin.
- Provider earnings ledger.
- Separate pending, available and paid earnings states.
- Provider payout request and payout status.
- Admin approval/processing and reconciliation views.
- Cancellation, partial refund and dispute handling.

Do not imply that a displayed provider ledger balance is necessarily a safeguarded wallet or that every payment gateway supports marketplace fund holding/splitting. Actual payment custody and payout arrangements are subject to provider capability and local regulatory review.

For recurring services, the default concept is advance payment for an agreed service cycle (for example, four weeks), with renewals presented to the customer. Automatic renewal must be explicitly consented to and configurable.

### 7.3 Recurring payment reminders and collection

- Each recurring plan must have a clear billing/payment schedule linked to its service cycle, including next due date, amount, currency and payment status.
- The notification scheduler must send configurable reminders ahead of the due date and configurable due/overdue/failure notifications. Admins should be able to configure reminder timing and available channels by market.
- Each reminder should deep-link the customer to the relevant plan and secure online checkout, with the amount and due date visible before payment.
- If the customer does not use automatic payment, the customer must actively complete the online payment for the next cycle. Do not imply that a reminder itself creates a payment or extends service automatically.
- If an opted-in automatic payment is supported, notify the customer of the upcoming charge and its result, provide a clear way to manage/cancel the mandate where required, and handle failed charges without falsely marking the next cycle as paid.
- Record reminder scheduling, dispatch attempts and payment outcomes for support and audit. Avoid sending duplicate reminders for the same due event unless an explicit retry policy calls for it.

## 8. Dedicated home-service Admin Console

home-service has its **own dedicated Admin console**, implemented as a Next.js web application and connected to the independent home-service backend. It is not shared with another product. The console manages customers, providers, the service catalogue, bookings, operations, communications and financial workflows.

Design relevant screens for:

- Country / market / city configuration.
- Service categories and service catalogue.
- Dynamic customer forms and service options.
- Pricing models, rules and price breakdowns.
- Packages, inclusions and add-ons.
- Service availability by market.
- Customer requests and final offers.
- Orders, recurring plans and scheduled visits.
- Provider onboarding and verification.
- Provider skills, service areas and availability.
- Assignment queue, manual assignment and reassignment.
- Provider search by customer/job distance, service category/skills, service-area eligibility and date/time availability, with nearest-first ordering and list/map results.
- Provider candidate comparison, manual assignment, assignment override reason, provider acceptance tracking and reassignment controls.
- Customer and provider contact tools for in-app communication and phone calls, with a linked communication log and follow-up reminders.
- Request/order/assignment/offer/payment/visit status timelines showing actor, source, timestamp, reason and full history.
- Recurring plan billing schedules, upcoming payment due dates, reminder configuration, reminder dispatch status, overdue accounts and failed-payment follow-up.
- Job status and completion monitoring.
- Complaints, incidents, cancellations and refunds.
- Payments and transaction reconciliation.
- Provider earnings, commissions and payouts.
- Reporting and operational metrics.
- Role-based access and audit history for sensitive administrative actions.

## 9. Backend Engineering Architecture Requirements

This section records the agreed technical direction so that product design and engineering handoff remain aligned. It is an architecture requirement, not a request to implement the backend as part of the design task.

### 9.1 Technology stack

| Layer | Selected technology / direction |
|---|---|
| Customer mobile | React Native + Expo + TypeScript |
| Customer website | Next.js |
| home-service Admin | Next.js, as a separate Home administration application |
| Backend | Spring Boot, Java |
| API style | REST |
| Primary database | PostgreSQL |
| Geospatial capability | PostGIS |
| ORM and persistence | Spring Data JPA + Hibernate for standard persistence |
| Direct SQL access | Spring JDBC (`NamedParameterJdbcTemplate` / `JdbcTemplate`) for specialised queries and operations |
| Database migrations | Flyway |
| Architecture | Modular monolith initially |

### 9.2 Suggested Spring Boot modules

Organise the backend into cohesive modules with clear ownership and limited coupling. The exact package structure may evolve, but the domain responsibilities should be represented:

- **Identity and access:** registration, login, token/session lifecycle, roles and permissions.
- **Customer:** customer profile, contact details and service addresses.
- **Provider:** onboarding, provider profile, documents, skills, verification state, coverage and availability.
- **Service catalogue:** categories, services, variants, options, dynamic form definitions, inclusions and exclusions.
- **Pricing:** pricing models, rules, quote calculation, add-ons, fees and price snapshots.
- **Scheduling:** service windows, recurring plans, individual visits, rescheduling and skipped visits.
- **Booking and orders:** customer requests, review, final offers, offer expiry, acceptance and confirmed orders.
- **Provider assignment:** candidate selection using distance, service category/skills, availability, coverage and workload; manual assignment, accept/decline, expiry and reassignment.
- **Fulfilment:** job progression, attendance, completion, evidence and service exceptions.
- **Payments:** online payment intent/attempt, gateway integration for mobile and web checkout, verification, refunds, recurring-cycle payment collection and reconciliation.
- **Financial ledger and payouts:** provider earnings, platform margin/commission, adjustments, settlement eligibility and payout processing.
- **Reviews and support:** ratings, complaints, incidents and dispute workflows.
- **Notifications and communications:** transactional notifications, recurring payment reminders, in-app communication, phone-contact logging, communication outcomes and follow-up tasks for customers and providers.
- **Administration and audit:** admin operations, provider search and manual assignment tools, controlled status transitions, permissions, configuration history, communication logs and audit events.
- **Market configuration:** countries, cities, currencies, time zones, local policies, service availability and payment configuration.

These are logical modules within the initial modular monolith, not separate microservices.

### 9.3 JPA and JDBC data-access strategy

Use a hybrid approach rather than choosing only one persistence technology:

**Spring Data JPA / Hibernate should be the default for:**

- Standard create, read, update and delete operations.
- Customer, provider, service, booking and order persistence.
- Relationships and ordinary domain queries.
- Transactional business operations where entity lifecycle management is useful.

**Spring JDBC should be used selectively for:**

- PostGIS distance, radius, containment and geographic coverage queries.
- Complex provider-candidate selection and ranking queries where SQL gives better control.
- Complex reports, operational analytics and aggregate queries.
- Carefully designed bulk updates or inserts where loading and changing individual entities would be inefficient.
- Queries that need PostgreSQL-specific features that are awkward to express through standard JPA.

Implementation rules:

- Keep SQL in repository/data-access components, not scattered through controllers or business services.
- Use DTO or projection results for read-heavy endpoints; avoid loading large object graphs unnecessarily.
- Prefer lazy relationship loading and explicit fetch plans. Watch for N+1 query problems.
- Avoid exposing JPA entities outside the persistence/application boundary.
- Use `BigDecimal` for monetary values and explicit currency codes. Do not use floating-point types for money.
- Use optimistic locking (for example, a version column) where concurrent changes could cause lost updates, such as booking state, provider availability or assignment decisions.
- When JPA and JDBC participate in the same business transaction, use the same Spring-managed datasource and transaction manager. Flush pending JPA changes before JDBC reads or writes that depend on them, and refresh or clear affected persistence-context state when necessary.
- Do not let both JPA and JDBC independently update the same records without clear transaction, locking and consistency rules.
- Use parameterised SQL. Do not build SQL by concatenating user-supplied values.
- Add indexes based on real query patterns, including suitable PostGIS spatial indexes for location searches.
- Measure query plans and application performance before introducing caching or more complex optimisation.

### 9.4 PostgreSQL and PostGIS requirements

Use PostgreSQL as the source of truth for home-service operational data. Enable PostGIS for location-aware features including:

- Provider point locations and service coverage geometry.
- Nearby-provider searches and configurable search radii.
- Distance calculation and ordering.
- Service area containment and city/region service boundaries where required.
- Geographic filtering during provider assignment.

Store coordinates using an appropriate spatial type and consistent coordinate reference system. Use geography-aware distance operations where the business rule requires distances in metres over the earth's surface. Keep assignment policy (skills, verification, availability, workload, continuity and performance) in the application domain; PostGIS supplies geographic filtering and distance, not the whole assignment decision.

### 9.5 Data integrity and operational rules

- Use Flyway migrations as the authoritative, reviewable database schema history.
- Keep monetary values, currency, tax/fee details and agreed price breakdowns on the order/payment snapshots. Later edits to service catalogue or pricing configuration must not change historical orders.
- Store timestamps consistently (UTC for persisted instants) and retain the relevant IANA time zone for local service scheduling and display.
- Model recurring plans separately from their individual scheduled visits.
- Model provider earnings as ledger entries with explicit states and references to the underlying order/visit/payment. Do not present a ledger balance as a safeguarded customer or provider wallet unless a compliant wallet product is deliberately designed and approved.
- Use idempotency and reliable gateway verification/webhooks for payment state transitions. A frontend redirect or client-side success screen is not proof of payment.
- Record audit history for high-impact administrative and financial actions.
- Persist status-transition events separately from current status fields so that request, assignment, offer, payment, order and visit histories can be reconstructed.
- Record phone and in-app communication events with actor, participant, related business record, timestamp, outcome and follow-up action.
- Ensure manual provider assignment validates category/skills, mandatory verification, coverage and availability on the backend; record authorised overrides and their reasons.
- Make payment-reminder scheduling idempotent and prevent duplicate notices for the same billing event unless a configured retry is due.

### 9.6 Independent integrations and deployment

- Integrate payment gateways, push notifications, email/SMS, media storage and any messaging service directly from home-service's backend or an approved home-service-owned integration layer.
- Keep provider credentials, webhook endpoints, signing secrets, storage buckets and environment configuration owned by home-service and separate from any other product.
- Development, staging and production environments must have independent configuration and database instances.
- The backend must expose versioned or otherwise compatibility-managed APIs so that the Expo app, Next.js customer website and Next.js Admin can be deployed independently.
- Design for observability from the beginning: structured logs, request correlation, health checks, error reporting and audit trails. Do not log passwords, access tokens, payment secrets or unnecessary sensitive personal data.

## 10. Multi-Country and Localisation Requirements

Ethiopia is the initial launch market, not a permanent architectural assumption. Design all country-sensitive experiences to support additional countries.

The product must accommodate country/market-specific:

- Currency and price formatting.
- Payment methods, gateways and payout arrangements.
- Languages and translations.
- Time zone and local scheduling.
- Address formats and geographic service coverage.
- Service availability and service-specific options.
- Provider identity, qualification and verification requirements.
- Tax, fees, cancellation and refund policies.
- Pricing, commissions and operational policies.

The designs should show the active market clearly where it affects service availability, prices or payment methods. Do not assume all countries use postcodes or the same address structure.

## 11. Trust, Safety and Service Quality

Design visible and operationally useful trust controls:

- Provider verification status.
- Clear service scope and exclusions.
- Customer and provider support entry points.
- Complaint and incident reporting.
- Cancellation and refund policy visibility.
- Provider attendance and service completion status.
- Reviews and ratings after service.
- Enhanced screening and safeguarding workflows for childcare and elderly assistance.
- Clear distinction between non-medical elderly companionship/assistance and medical care.

Do not make unverified claims such as guaranteed background checks, insurance coverage or medical qualifications. These should appear only if the business has actually configured and verified them.

## 12. Design Deliverables Requested from Claude

Produce a coherent design system and a complete, navigable home-service prototype suitable for later engineering implementation.

Expected deliverables:

1. Product information architecture and navigation map.
2. Customer journey maps for one-time and recurring services.
3. Customer app screen inventory and high-fidelity mobile screens.
4. Dynamic service configuration examples for each of the seven initial categories.
5. Pricing and final-offer screens showing configurable price breakdowns.
6. Payment, confirmation, order tracking and recurring visit screens.
7. Provider onboarding, assignment and job-fulfilment experience.
8. Dedicated home-service Admin console screens and key operational workflows, including provider search by distance/category/availability and manual assignment.
9. Empty, loading, error, unavailable, payment-failed, offer-expired and success states.
10. Reusable components, form patterns, design tokens and interaction notes.
11. A clickable prototype linking the primary customer, provider and Admin journeys.
12. An implementation handoff containing screen names, component behaviour, field definitions and validation notes.
13. A platform architecture handoff showing the independent Home mobile app, customer website, dedicated Admin console, Spring Boot API, PostgreSQL/PostGIS database and third-party integrations.
14. API/data ownership notes identifying which home-service backend capabilities support each major customer, provider and Admin workflow.
15. Operations contact screens and interaction notes for in-app and phone communication with customers and providers, including call outcomes, notes and follow-up tasks.
16. Status timeline designs showing request, offer, assignment, payment, order and individual visit histories with actor and timestamp.
17. Recurring payment schedule, reminder notification, due/overdue, failed-payment and secure online checkout screens for both mobile and web.

Use sample content and sample prices only; label them as illustrative. Establish a coherent visual identity for home-service. Do not reuse another product's name or imply that this product is operated under another brand.

## 13. Design Scope Boundaries and Open Decisions

- This task is to design the product for future implementation, not to implement the backend or mobile application.
- Do not add plumbing or electrical services to the initial scope.
- Do not turn home-service into an open provider directory or allow customers to negotiate directly with providers.
- Do not take payment at initial request submission; payment follows home-service confirmation and customer acceptance of the final offer.
- Do not hardcode one service form, one pricing formula or one schedule for all services.
- Do not use another product's Admin console. home-service requires its own Next.js Admin console connected to its independent backend.
- Provider interface packaging (provider role within the mobile app, dedicated provider app or web portal) remains an open product decision. Recommend an approach, but do not make it dependent on any other product backend.
- Exact pricing, provider commission, payment gateway, payout settlement timings, background-check process and market-specific legal requirements are not finalised. Use configurable placeholders and flag these for later product/business decisions.

**Success criterion:** The designs make it clear that home-service is an independently operated, multi-platform, managed, multi-country home-services product. Customers can configure services on mobile or web, receive a confirmed offer, pay online, and have the home-service operations team assign and manage service providers. Operations are managed through its own Admin console and independent Spring Boot + PostgreSQL/PostGIS backend.
