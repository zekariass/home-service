# home-service: Product, UX and Platform Design Requirements

| | |
|---|---|
| **Document purpose** | A design and engineering brief for the UX flows, screen designs, interactive prototype and platform architecture of home-service. |
| **Version** | 2.5 (December 2026). Replaces v2.4. |
| **Status** | Draft for product review. Section 19 lists the open decisions. |
| **Product type** | An independent, multi-platform, **managed** home-services platform. It has a customer mobile app, a customer website, a provider app, its own Admin console and its own backend. |
| **Launch market** | Ethiopia, starting in Addis Ababa. |
| **Further markets** | Any country, set up and taken live in Admin through its Market Pack (Sections 13.4 and 13.5), with its own currency, languages, payment methods and rules. The product is not built for particular countries. Uganda, starting in Kampala, is the first one planned and serves as the worked example in this document. |

### What changed in v2.5

v2.5 records an owner decision of 2026-12-31: four services that v2.4 listed as candidate later categories ship at the launch. They are event cooking and catering, post-event cleaning, office cleaning for business accounts, and car washing at home (Sections 3.1, 5.5 and 17). They are catalogue configuration on the existing agreement model, so they add no new workflow. Team jobs (Section 4.3) and business accounts (Section 6.10) are already part of the launch. New open decision 20 lists the rules they need before going live (Section 19).

### What changed in v2.4

v2.4 records an owner decision of 2026-12-31 on open decision 19: only the owner approves a market going live, after a super admin requests it (Sections 9.2, 13.5 and 19).

### What changed in v2.3

v2.3 records an owner decision of 2026-12-30: "I will not be specific to countries. I should be able to deploy in any countries I want with their payment methods and country settings."

- **Any country by configuration.** New Section 13.5 says what adding a market takes, and that no product code is specific to a country. Admin sets up a market and takes it live through its Market Pack checklist (Sections 9.1 and 13.4).
- **How a client finds its market.** The account's market, the phone number's country code at first sign-in, or a guess for a website visitor that the visitor confirms; the user chooses only when booking for another country or moving (Section 13.5).
- **Cell-ready from day one.** One code base, one website and one app per audience for every country. The backend runs as one cell at launch and can be split into more cells per country when the law, size or risk requires it; clients find their cell through a market directory (Section 15.9).
- **The roadmap is no longer tied to named countries.** Stage 2 is "Further markets", repeated for each country, with Uganda as the first planned example (Section 17). Sections 10.4 and 13.3 are kept as that example.
- **New open decision 19:** who signs off a Market Pack and takes a market live (Section 19).

### What changed in v2.2

v2.2 records two owner decisions of 2026-12-24.

- **One complete launch.** There is no intermediate launch. Everything in this document ships together at the Ethiopia launch, including what v2.1 put in Phases 1b and 2 (Section 17). Uganda and further markets follow it.
- **Assignment mode is configurable.** Each market and each service is set to manual or automatic assignment (Section 8.2). Admin gets assignment settings and shows automatic runs in the assignment queue (Sections 8.3 and 9.1), and a new open decision covers automatic assignment for the enhanced-safeguarding tier (Section 19).

### What changed in v2.1

v2.1 is a design review of v2.0. It keeps the feature set and makes the foundations sturdier, so the platform holds up over years, not just at launch.

- Added the long-term business risks the design must answer: customers and providers leaving the platform to deal directly, and provider retention (Sections 1.4 and 7.5).
- Unified one-time visits, recurring plans and placements under **one agreement model** (agreement, schedule, occurrences, billing schedule, invoices, assignments), so visit-day, billing and assignment features are built once (Sections 4.3 and 15.7).
- Added team jobs: several providers on one visit, each with a role and their own pay (Sections 4.3 and 8.1).
- Added **invoices and credit notes** between agreements and payments (Section 10.11).
- Separated customer pricing (the price book) from provider pay (the pay book) (Section 10.8).
- Added **versioned configuration** for forms, pricing, pay and policies, with pricing dimensions, fixed rule types and price test cases (Section 5.6).
- Added capacity, time-limited holds and supply planning, and changed the recommended default for binding prices to capacity-checked holds (Sections 5.3 and 8.6).
- Rewrote the status domains so that each state machine covers one concern, with change requests and cases as their own records (Section 8.5).
- Added engineering foundations: a transactional outbox and durable timers, market isolation and globally unique IDs, split staff and customer identity, a testing strategy, and the current state of the repository (Sections 15.8 to 15.12).
- Split Phase 1 into an ops-assisted launch and a self-service phase (Section 17). Added unit-economics, utilisation and leakage metrics (Section 18) and new open decisions on cash and hire-direct terms (Section 19).

### What changed in v2.0

- Added market positioning against the Ethiopian managed-staff reference product (Etalem by GoodayOn) and the features that set home-service apart (Section 1.3).
- Added a third service model, **long-term placement** (live-in or live-out housekeepers and nannies paid monthly), alongside one-time visits and recurring plans (Section 4).
- Rewrote payments around a **gateway-neutral payment layer**. Ethiopia launches with Chapa and ArifPay. Uganda adds MTN MoMo and Airtel Money through an aggregator. The section also covers mobile-money prompt flows, payment links, currency precision and reconciliation for each gateway (Section 10).
- Added the details each market needs: the Ethiopian calendar and local clock, Amharic and other Ethiopic-script languages, addresses without postcodes, national ID types, holidays and fasting periods, and VAT and withholding settings (Section 13).
- Added a **Market Pack** checklist, so that launching a country is a configuration and compliance exercise (Section 13.4).
- Added richer customer features: instant estimates, a preferred provider, live visit tracking, a check-in code, overtime approval, tips, referrals, gifting and diaspora payments, and business accounts (Section 6).
- Added a provider recruitment pipeline, a training academy, an SOS button for provider safety, and a recommendation on how to package the provider app (Section 7).
- Added notification channels that suit the region: SMS, WhatsApp, Telegram and a call centre (Section 11).
- Added non-functional requirements for low-bandwidth networks and low-end Android phones (Section 16), plus a phased roadmap (Section 17) and success metrics (Section 18).
- Aligned the technical stack with the code that already exists in the repository (Section 15).

---

## 1. Product Overview

home-service is a **managed** home-services platform. The customer chooses and configures a domestic service and submits a request. home-service confirms the price and arranges a provider, and the customer pays inside the app or website. home-service recruits, vets, trains and assigns the providers, oversees the work, and manages provider earnings and payouts.

This is **not an open directory marketplace**. Customers do not browse a directory of providers or negotiate with them. home-service controls the service catalogue, pricing rules, offers, provider assignment and service quality. The customer's contract is with home-service, not with an individual provider.

### 1.1 Product principles

- The customer buys a service from home-service, not directly from a provider.
- home-service controls service definitions, options, package inclusions and pricing rules.
- Services can be one-time visits, recurring plans or long-term placements, depending on how each service is configured.
- The customer submits a request before paying. home-service confirms the requirements, price and provider, then asks the customer to pay online. Where a service is set up for it, the customer sees a **binding instant price** and can go straight to payment (Section 5.3).
- A booking is confirmed only after the payment is verified on the backend.
- home-service assigns and manages providers and monitors the work.
- Providers are paid through home-service's settlement process.
- Customers pay securely online, using the methods that work in their market, such as mobile money, bank wallets and cards.
- Recurring plans and placements send reminders before each payment is due, and notices when a payment is due, overdue, has failed or has succeeded.
- The operations team may contact customers and providers in the app, by phone, by SMS and through supported messaging channels. Every contact and its outcome is logged against the relevant record.
- Every status change is tracked, together with who or what made it and when.
- Service categories and their normal options are managed through the Admin console, with no code change needed.
- Countries, currencies, languages, calendars, payment methods and local rules are configuration, not code.

### 1.2 Who it is for

| Segment | Needs | Design implications |
|---|---|---|
| Urban households (working parents, busy professionals) | Reliable, vetted help on a regular schedule | Recurring plans, a preferred provider, a reschedule or skip that takes very little effort |
| Families wanting a full-time housekeeper or nanny | Trusted long-term staff, with replacement if things go wrong | The placement model, an interview before the placement, a trial period, replacement guarantees |
| Expatriates and embassy staff | English-language service, predictable prices, card payments | English UI, international cards, formal invoices |
| Diaspora buying for family at home | Pay from abroad for services delivered to parents or relatives | "Book for someone else", international cards, notifications to both payer and recipient, elderly-assistance packages |
| Businesses (offices, guesthouses, short-let hosts) | Repeated cleaning across several sites, monthly invoicing | Business accounts, several sites, VAT invoices, consolidated billing |
| Providers (housekeepers, cleaners, cooks, nannies, carers) | Steady work, fair and visible earnings, personal safety | A simple low-data app in Amharic, mobile-money payouts, an SOS button, training |
| Operations staff | Fast triage, the right provider for each job, a clear audit trail | Queue-based Admin, provider search by distance, contact logging, SLA timers |

### 1.3 Market reference and differentiation

The closest local reference is **Etalem**, the managed home-staff service of GoodayOn in Addis Ababa ([gooday.io/etalem](https://gooday.io/etalem)). As published in December 2026, it offers cooking, cleaning, babysitting and catering. Requests are quote-based through a multi-step form, with a reply promised within two business hours. Follow-up happens by WhatsApp, SMS or call centre. The provider vetting process is published, and the service promises to replace a provider who can't attend.

These are reference observations, not specifications. home-service must have its own brand and must not copy another product's name, wording or visual identity. home-service should match these baseline expectations of the Ethiopian market:

- Recruitment, vetting and training done by the platform, with the vetting steps visible to customers.
- Quote turnaround within a stated, configurable time.
- Contact over WhatsApp, SMS or phone for customers who prefer it.
- A replacement when a provider can't attend.
- Intake that understands local homes (apartment, villa, G+1/G+2 buildings), fasting and non-fasting cooking, and local or international cuisine.

**Where home-service sets itself apart:**

| Area | home-service capability |
|---|---|
| Price transparency | Instant estimates or binding prices where configured, an itemised breakdown, and exclusions shown before anyone commits |
| Payment | Full in-app checkout with local methods (telebirr, CBE Birr and other bank wallets, cards and bank transfer through Chapa or ArifPay), receipts, and payment links for customers helped by the call centre |
| Visibility | A live status for every visit, provider arrival check-in, completion evidence, and a full timeline of the order |
| Continuity | A preferred provider for recurring plans, and the customer's preferences briefed to the provider before every visit |
| Control | Self-service reschedule, skip, pause and cancel within the policy, plus overtime extensions approved in the app |
| Safety | A check-in code at arrival, SOS for both provider and customer, extra safeguarding for childcare and elderly care, and controlled exposure of addresses and phone numbers |
| Reach | Diaspora payments, business accounts, several addresses per account, several languages |
| Expansion | Market Packs: new country, currency, language, gateway and rules by configuration |

### 1.4 Keeping the relationship on the platform

The biggest long-term risk to a managed home service is not a competitor. It is **disintermediation**: once a household trusts a provider, both sides have a reason to continue directly. The customer saves the platform's margin, and the provider may be offered more. Recurring plans and placements, which carry most of the revenue, are the most exposed. Masked phone numbers only delay this. The design has to make staying on the platform the better deal for both sides.

**Why a customer stays:**

- Cover without effort: a replacement when the provider is ill, on leave or leaves (Section 4.2), with no gap the customer has to manage.
- No employer paperwork: home-service handles pay, leave, disputes and termination.
- Recourse: a complaints, damage and safety process the customer could not get directly (Section 12).
- Continuity of quality: re-verification, training and supervisor checks keep going after the first month.
- Invoices and receipts, which business and diaspora customers need.

**Why a provider stays** (Section 7.5 has the detail):

- Reliable pay, on time, through a channel they already use.
- Steady work: when one household ends, the next job is already offered.
- A career path: certification levels that raise pay.
- Protection: the SOS button, an unsafe-household process and a grievance channel.

**Commercial and contract measures:**

- A **hire-direct option**: customers who want to employ a provider directly can do so for a published conversion fee, which depends on how long the provider has worked for them. A legitimate exit converts leakage into revenue and is easier to enforce than a ban. Terms and enforceability are confirmed per market (Section 19).
- Non-solicitation terms in the customer terms and the provider agreement, reviewed by local counsel.
- Recurring and placement prices reward commitment (Section 5.2), so the platform price stays close to the direct price for long relationships.

**Signals to watch** (reported, never used to penalise anyone automatically): a recurring plan or placement cancelled while the provider becomes unavailable for new work at the same time, and repeated cancellation reasons such as "found someone". Ops follow up with an exit survey. Section 18 tracks the leakage rate.

## 2. Platform Structure

home-service is a standalone product. It has its own applications, backend, database, administration, integrations and deployment boundaries, and it depends on no other product.

### 2.1 Applications

| Application | Technology | Repository folder |
|---|---|---|
| Customer mobile app | React Native, Expo, TypeScript | `home-mobile/` (exists) |
| Customer website | Next.js | `home-website/` (exists) |
| Admin console | Next.js, a dedicated administration app | `home-admin/` (to be created) |
| Provider app | Recommended: a dedicated Expo app (see Section 7.1) | `home-provider/` (to be created, pending decision) |
| Backend API | Spring Boot, Java | `home-service-api/` (exists) |

- The **customer website** offers the main customer journeys, including browsing, configuring, requesting, paying, managing orders and paying recurring cycles. It is responsive on desktop and mobile browsers, and it is the main surface for diaspora and business customers.
- The **Admin console** talks only to the home-service backend and is not part of any other product's admin.
- All clients use the same versioned REST API. Web and mobile can share code, such as API types, validation schemas, design tokens and translations, through shared packages in the monorepo as they appear.

### 2.2 Independent backend and data ownership

- **Backend:** Spring Boot, exposing REST APIs for every client.
- **Database:** PostgreSQL with PostGIS for coverage areas, distance calculations and location-aware provider assignment.
- home-service has its **own backend, database, authentication, deployment, configuration, secrets and operating environment**. Its business logic is not connected to any other product's backend or database.
- No identity records, customer or provider tables, payment workflows, notification services, storage configuration or admin permissions are shared with another product. Third-party services are integrated directly, using home-service's own credentials.
- A future single sign-on or cross-product account experience would be considered separately. It must not create a runtime dependency on another product or weaken home-service's ownership of its data.

### 2.3 Backend architecture direction

- Start with a **modular monolith** in Spring Boot, organised around business modules. Do not introduce microservices without a demonstrated operational need.
- Use REST with explicit request and response DTOs. Never expose persistence entities in API responses.
- Use Flyway for versioned migrations. Production schema changes never rely on Hibernate auto-generation.
- Use JPA/Hibernate for ordinary domain persistence, and jOOQ or Spring JDBC for PostGIS, reporting and bulk operations (Section 15.3).
- Business rules and transactions live in the backend. Frontends never calculate authoritative prices, commissions, earnings, booking eligibility or payment status.

## 3. Service Catalogue

### 3.1 Launch categories

The catalogue is data-driven. Administrators can add, edit, deactivate and localise categories and services in each market.

| Main service | Initial options / examples | Supported models | Risk tier |
|---|---|---|---|
| House cleaning | One-time deep clean, regular cleaning, half-day, full-day, move-in/move-out, post-construction | Visit, Recurring | Standard |
| Household assistance | Part-time, full-time, daily, live-out and live-in housekeeper | Visit, Recurring, Placement | Standard |
| Cooking | One-time cooking, daily cooking, weekly schedules, fasting and non-fasting menus, local and international cuisine | Visit, Recurring, Placement | Standard |
| Laundry and ironing | Standalone, or included in cleaning packages | Visit, Recurring | Standard |
| Home organisation | Folding clothes, organising rooms, wardrobe and kitchen organisation, general tidying | Visit | Standard |
| Childcare | Babysitting, part-time and full-time nanny | Visit, Recurring, Placement | **Enhanced safeguarding** |
| Elderly assistance | Companionship, non-medical household assistance, accompanying to appointments | Visit, Recurring, Placement | **Enhanced safeguarding** |
| Event cooking and catering | Cooking for holidays, *mahber* gatherings and family events, with serving staff where wanted; a team job sized by the number of guests | Visit | Standard |
| Post-event cleaning | Cleaning a home or venue after an event, on its own or linked to an event-catering booking | Visit | Standard |
| Office cleaning | Regular or one-time cleaning of a business account's sites (Section 6.10), often outside office hours | Visit, Recurring | Standard |
| Car washing at home | Exterior and interior washing of the customer's vehicles where they are parked at home | Visit, Recurring | Standard |

The last four were candidate later categories until v2.5. The owner decided on 2026-12-31 that they ship at the launch. Office cleaning is offered only to business accounts. The rules that event catering and car washing need before they go live are open decision 20 (Section 19).

**Excluded from the initial scope:** plumbing, electrical work and other trades. home-service does not run an unmanaged directory of tradespeople.

These examples are catalogue concepts, not fixed UI enums.

### 3.2 Risk tiers

Each service has a risk tier, and the tier drives provider requirements and workflow:

- **Standard:** identity check, references, skills assessment, training.
- **Enhanced safeguarding (childcare, elderly assistance):** everything in Standard, plus a police clearance where the market offers one, a health check where configured, a safeguarding training module, a meet-and-greet before the first assignment, a supervisor review of the first visits, and access to sensitive household details only once assigned. Section 12 has the full list.

## 4. Service Models

The platform supports three commercial models. Every service declares which ones it allows.

| Model | What the customer buys | Billing | Example |
|---|---|---|---|
| **One-time visit** | A single engagement with a defined scope and duration | Paid before the visit | Deep clean on Saturday, 4 hours |
| **Recurring plan** | A service cycle that generates individual visits | Paid in advance for each cycle (for example 4 weeks) | Cleaning Monday, Wednesday and Friday, half-day, for 4 weeks |
| **Placement** | A dedicated provider working regular hours, live-in or live-out, over a long period | Monthly, in advance; the provider is paid on a monthly schedule | A full-time live-out nanny, Monday to Saturday, 8:00 to 17:00 |

### 4.1 Recurring plans

- A recurring plan has its own record. It sets the days per week, visits per week, hours per visit, cycle length and inclusions, and it **generates individual visits**.
- The same provider is preferred for every visit when possible, and the system supports reassignment.
- Customers can change, skip, reschedule or cancel an individual visit when the policy allows it. They can also pause the plan, for example while travelling, with a configurable maximum pause.
- The plan and its visits are always clearly distinguished.
- Four-week cycles are an example, not a hardcoded duration.
- There is **no silent auto-renewal**. Any automatic renewal is an explicit customer agreement that can be configured per market and service.

### 4.2 Placements (long-term staffing)

Placements are central to Ethiopian demand for live-in and live-out housekeepers and nannies. They need their own workflow:

1. The customer describes their needs: duties, hours, live-in or live-out, days off, languages, experience, and the ages of children or details of the elderly person being cared for.
2. Operations shortlist **one to three candidates**. The customer sees anonymised candidate cards (first name, photo, experience, languages, skills, verification badges), never contact details.
3. A meet-and-greet happens, in person or by video, and its outcome is recorded.
4. The customer accepts an offer covering the monthly fee, the working terms, the trial period and the replacement terms, then pays the first month.
5. A **trial period** follows, for example 7 to 14 days. During the trial the customer can ask for a replacement without penalty.
6. Monthly billing runs with reminders. Attendance is recorded every day or week (check-in, or confirmation by the customer), and absences and leave are tracked.
7. A **replacement guarantee** applies: if the provider leaves or is removed, operations find a replacement within a configured time. The customer gets a pro-rata credit or refund for any gap in cover, according to policy.
8. Ending a placement requires the configured notice period and a final settlement.

Placements raise employment-law questions about who employs the provider, minimum terms, leave and termination. The legal model is an open decision (Section 19). It affects pay, leave, scheduling and the ledger, so it **must be decided before the launch build**, choosing one model per market at launch. Building the platform-employed, contractor and agency-placement variants all at once is not required. Instead, the design keeps the employment model behind one seam: the market's pay rules and payout policy (Section 10.8). A market can then change model later without rewriting fulfilment or billing.

### 4.3 One agreement model underneath

The three models look different to customers but share one structure in the backend. This is what keeps the system maintainable as models and services are added.

- An **agreement** is what the customer bought: a one-time order, a recurring plan or a placement. It holds the accepted offer, the price snapshot, the policies in force and the parties (payer, recipient, business account).
- A **schedule** on the agreement generates **occurrences**: visits for one-time orders and recurring plans, and shifts (attendance days) for placements. A one-time order has exactly one occurrence.
- A **billing schedule** on the agreement generates **invoices** (Section 10.11): one for a one-time order, one per cycle for a plan, one per month for a placement, plus extra invoices for things such as overtime.
- **Assignments** link a provider to an occurrence, or for placements to the agreement for a period. An occurrence can have **several assignments**, each with a role (lead or helper), for team jobs such as a villa deep clean or event cooking.
- **Change requests** (reschedule, skip, pause, extension, scope change, replacement) are records of their own, approved or declined, and then applied to the agreement or occurrence.

Visit-day features (check-in, overtime, completion, rating), billing features (reminders, retry, overdue handling) and assignment features are built once, on occurrences, invoices and assignments, and work for every model. A new model later, such as event catering, becomes a new schedule and billing configuration rather than a new workflow. Section 15.7 has the engineering detail.

## 5. Configurable Service and Pricing Model

Each service has its own questions, options, scheduling rules, inclusions and price calculation. No single fixed package structure is imposed.

### 5.1 Configurable service setup

Authorised administrators can configure, for each service and market:

- Name, description, category, imagery, translations, and availability by country, city and coverage zone.
- Variants, such as deep cleaning and regular cleaning.
- Customer form fields, required and optional fields, conditional questions, and the validation rules for each field.
- Duration options: half-day, full-day, a number of hours, or a shift pattern.
- Allowed models: one-time, recurring or placement.
- Allowed weekdays, start-time windows, minimum lead time, frequency and cycle length.
- Property and household attributes.
- Inclusions, exclusions, add-ons and extra charges.
- The pricing model and its rules.
- Policies for cancellation, rescheduling, refunds, overtime and replacement.
- Provider skills, qualifications, risk tier and verification requirements.
- Who supplies materials (customer or provider) and any charge for materials.

Routine catalogue changes are made through configuration. A genuinely new fulfilment workflow may still need engineering work.

### 5.2 Pricing models

Pricing must support:

- Fixed price.
- Hourly price, with a minimum number of hours.
- Half-day and full-day price.
- Daily price.
- Per-visit price.
- Package price.
- Recurring price per cycle, with optional discounts by frequency or length of commitment.
- Monthly placement price, with optional separation of the provider wage and the platform fee.
- Variable or calculated price based on selected dimensions, such as rooms, people or hours.
- Add-on charges.
- Surcharges for urgent or same-day work, public holidays, distance zones and out-of-hours work.
- Overtime or extra-hour rates (Section 6.6).
- Request-and-confirm (quotation) pricing where an exact price can't be confirmed straight away.
- Promotional discounts and referral credits (Section 6.8).
- Tax and fee lines (VAT, service fee, and gateway fee where it is passed on) configured per market.

Prices are never hardcoded in the designs. Use realistic placeholder values and label them as **illustrative**.

### 5.3 Instant estimate, binding price, or quote

Each service variant has a **price confirmation mode**:

| Mode | Customer sees | Next step |
|---|---|---|
| **Binding instant price** | An exact price and breakdown while configuring | Accept and pay straight away; the booking is confirmed after the payment is verified and a provider is assigned (see note below) |
| **Estimate, then confirm** | A price range or "from" price while configuring | Submit the request without paying; operations confirm a final offer |
| **Quote only** | "Price on request" with a quote SLA (for example "We'll reply within 2 business hours") | Submit the request; a final offer follows |

For binding instant prices, operations must decide whether a provider is guaranteed before payment (capacity checked in real time) or assigned after payment, with an automatic refund if nobody can be assigned. This is an open decision. The recommended default sits between the two: **offer a binding price only for time slots where the backend has confirmed eligible capacity in the zone, hold that capacity for the few minutes of checkout, and assign a named provider after payment** (Section 8.6). The automatic refund stays as a safety net for the rare case where assignment still fails, and its rate is tracked (Section 18). Refunding customers routinely after they have paid would damage trust and cost gateway fees. The backend calculates every price. Clients only display it.

### 5.4 Example: cleaning configuration

A cleaning request may ask for:

- Property type: apartment, condominium, villa, or G+1, G+2, G+3 building.
- Size: number of bedrooms, total rooms, bathrooms, floors, or approximate area.
- Cleaning type: deep clean or regular.
- Duration: half-day (for example a 7:00 to 12:00 morning window, or 13:00 to 17:00 afternoon), full-day (for example 8:00 to 17:00), or a set number of hours.
- One-time or recurring. If recurring: weekdays, visits per week, hours per visit and cycle length.
- Household size and pets.
- Inclusions: laundry, ironing, dishwashing, home organisation, windows, balcony.
- Who supplies materials.
- Access notes, such as gate, guard, key handover or floor and lift.

The final price depends on property size, duration, days per week, schedule, cycle, inclusions and surcharges. The customer always sees a clear breakdown and what is excluded.

### 5.5 Forms for each service

Not every service uses the cleaning form. Examples:

- **Cooking:** number of people, meals per day, cuisine (local Ethiopian, international, mixed), fasting or non-fasting preference, dietary restrictions, hours, days, frequency, who buys ingredients (and a market-shopping add-on where offered).
- **Household assistance:** duties, hours per shift, days per week, live-in or live-out, the provider's accommodation and meals for live-in roles, preferred languages.
- **Laundry:** volume or item count, ironing, handwash-only items, collection and delivery if offered.
- **Childcare:** number and ages of children, hours, days, care requirements, and any allergies or special needs. Collect sensitive information only when needed, show it only to the assigned provider and authorised staff, and minimise retention.
- **Elderly assistance:** non-medical tasks requested, mobility support needed, schedule, an emergency contact, and the relationship of the booker (for example a family member abroad). The service must never be presented as clinical or medical care.
- **Event cooking and catering:** the occasion (for example a holiday, a *mahber* gathering or a family event), the date and serving time, the number of guests, the menu (local Ethiopian, international, mixed), fasting or non-fasting, dietary restrictions, who buys the ingredients, the kitchen and equipment at the venue, and whether serving staff and clean-up are wanted. The number of guests is a pricing dimension and sets the size of the team (lead and helpers, Section 4.3).
- **Post-event cleaning:** the size of the home or venue, the number of guests, how soon after the event, rubbish removal, and an optional link to the event-catering booking.
- **Office cleaning:** the business account's site, floor area, rooms, desks and washrooms, the time window (often outside office hours), frequency, and the site's access and security procedure. The booking follows the business account's approvals and consolidated invoice (Section 6.10).
- **Car washing at home:** the number and type of vehicles, exterior or interior or both, where the vehicles are parked, whether water and power are available there, and who supplies materials.

### 5.6 Versioned configuration

Because so much is configuration, configuration needs the same discipline as code. Otherwise a pricing edit can silently change what an open offer means, or a form change can break old requests.

- **Everything is versioned:** forms, pricing rules, pay rules, policies and notification templates. An edit creates a draft version, publishing makes it active from a set time, and old versions stay readable for good. Every request stores the form version it was answered with. Every offer and agreement stores the pricing, pay and policy versions it used, alongside its price snapshot.
- **One form schema for every client:** form definitions use one schema format (for example JSON Schema with a UI layer) that the website, the apps and Admin all render and validate. The backend validates the answers again against the same version.
- **Pricing dimensions:** form fields that affect price map to named dimensions (for example `bedrooms`, `hours`, `people`). Pricing rules read dimensions, never raw form field IDs, so a form can be reworded, translated or reordered without breaking prices.
- **Fixed rule types, not a formula language:** pricing is built from a small set of rule types (base rate, per unit, minimum, tiered, surcharge, discount, rounding, tax) combined in a defined order. A general formula or scripting language would be hard to test, hard to explain on a price breakdown, and would grow into a second programming language that only engineers can safely change. New rule types are added by engineering when a real need appears.
- **Price test cases:** each service keeps sample configurations with expected prices. Admin re-runs them on every draft pricing version and blocks publishing on an unexpected difference, unless a maker-checker approves it.
- **Promotion between environments:** configuration can be exported from staging and imported to production as a readable diff, with approval. This replaces re-typing changes by hand in production.

## 6. Customer Experience

Design for the customer mobile app and the responsive customer website.

### 6.1 Main areas and screens

1. Welcome, choice of language and market, **phone-number sign-in with OTP** (the main method), optional email or password, social sign-in where enabled, and account recovery. Identity belongs to home-service alone.
2. Home: categories, featured services, active orders, visits due today, payments due and promotions.
3. Category and service detail: description, inclusions, exclusions, the "from" price or "price on request", the vetting process, the policy summary and FAQs.
4. A dynamic configuration form, with a progress indicator, saved drafts and a live estimate where the service has one.
5. Address and location: map pin, saved addresses, landmark description, gate and access notes.
6. Date, time and recurring schedule, showing the time-display convention clearly (Section 13.2).
7. Request review and submission, stating that **no payment is taken now** unless the price is binding.
8. Request status, with the quote SLA countdown and progress.
9. The final offer: confirmed scope, provider arrangement, schedule, inclusions, exclusions, price breakdown, terms and expiry.
10. Checkout: choice of payment method grouped by type (mobile money, bank wallet, card, bank transfer).
11. Payment result and booking confirmation.
12. Order details and scheduled visits.
13. Reschedule, skip, pause and cancellation flows, showing the policy consequences before the customer confirms.
14. Visit day: provider assigned (photo, first name, badges), en route, arrived (check-in code), started, completed.
15. Completion confirmation, rating, a tip, feedback, and "report an issue".
16. Complaints, incidents and support, including in-app chat, a call-back request and a call-centre shortcut.
17. Order history, receipts and invoices.
18. Profile: addresses, household preferences (for example "no shoes inside", how to handle a pet), language, market, notification preferences and the preferred-provider list.
19. Payments: history, upcoming cycle and placement payments, reminders, retry or change of method, and refunds.
20. Communication timeline for each request or booking, showing in-app messages and phone contacts recorded by operations.
21. Referrals, promo codes and service credits.
22. "Book for someone else": a recipient's name, phone and address, plus notifications sent to both payer and recipient.
23. Business account: sites, users, approvals and consolidated invoices.

### 6.2 Customer booking journey (quote or estimate mode)

1. The customer browses and picks a service.
2. They complete the configuration form for that service.
3. They choose one-time, recurring or placement, where permitted.
4. They give the address and other required details.
5. They review and submit. **No payment is taken at this stage.**
6. home-service reviews the requirements, checks availability and identifies a provider.
7. home-service sends a final offer with the confirmed price, schedule, inclusions and exclusions, provider arrangement and expiry.
8. The customer accepts and pays in the app or on the website.
9. The backend verifies the payment through the gateway webhook or a verify call, and the order is confirmed.
10. The provider does the work, and the customer tracks each visit.
11. The customer confirms completion or raises an issue.

**Offer expiry:** offers show a clear deadline. A provisionally allocated provider is not held indefinitely. Admin configures the payment window and the reassignment rules.

**Assisted journeys:** many customers will start with a phone call, WhatsApp or Telegram. Operations can create a request **on behalf of** a customer. The customer then receives the offer as an **SMS or WhatsApp payment link** that opens a secure checkout on the web, with no app install needed. Acceptance and payment are still recorded through the platform.

**Phone contact never silently changes commercial terms.** Staff log the call and update the request in Admin. Any change to price, scope or schedule creates a **revised offer**, which the customer must accept through the app, website or a payment link before paying.

### 6.3 Recurring plan reminders and payments

- Send configurable reminders before each cycle's payment is due. A reminder shows the plan, amount, currency, due date and a direct link to checkout.
- Deliver reminders through the channels the customer has enabled (push, SMS, WhatsApp, Telegram or email), and record delivery status where the channel reports it.
- Notify the customer when a payment is due, overdue, has failed or has succeeded. Failed payments get a clear route to retry or change method.
- A reminder never authorises a charge. Automatic payment is a separate, explicit opt-in, offered only where the gateway and local rules support it. Without that opt-in, the customer actively pays each cycle.
- When a cycle stays unpaid past the grace period, visits pause according to policy. The provider is told, and operations get a follow-up task.

### 6.4 Preferred provider and continuity

- After a good visit, the customer can mark the provider as **preferred**. Assignment favours preferred providers when they are available, and this is never a guarantee.
- The customer can also ask operations, without giving a reason, not to send a particular provider again. The request is recorded and respected in assignment, whether manual or automatic (Section 8.2).
- Before each visit, the provider is briefed on the customer's household preferences.

### 6.5 Visit-day experience

- The provider and arrival window are shown on the day before and on the morning of the visit.
- The status reads "en route" (where the provider shares location while travelling), then "arrived", then "started".
- **Check-in code:** the customer shows a 4-digit code that the provider enters on arrival, or the provider scans the customer's QR code. This confirms attendance, and the timeline stores it as evidence. Where there is no signal, the provider can check in by GPS, with ops verification as the fallback.
- Optional photos at completion (for example of finished rooms), shown only when the service is configured for it and the customer consents.
- A **replacement flow**: if the provider can't attend, the customer is told at once and shown the replacement provider or new time, according to policy.

### 6.6 Overtime and scope changes

- If more time is needed, the provider requests an extension in the app (for example +1 hour). The customer approves or declines in the app, and the added cost is shown before approval.
- An approved extension is a change request (Section 4.3) that creates an additional invoice, paid in the app. No cash is paid to the provider.
- Ops can record an extension agreed by phone, but the charge still needs the customer's confirmation through the platform.

### 6.7 Ratings, tips and complaints

- After each visit, the customer can rate overall and on configurable aspects (punctuality, quality, conduct), add written feedback, and optionally tip.
- **Tips** go 100% to the provider as a separate ledger entry. How any gateway fee on a tip is handled is shown clearly.
- "Report an issue" covers quality, damage, missing items, conduct and safety. Safety reports go straight to a priority queue.
- **Service guarantee**, configurable per service: for example, re-do the work within a set number of hours, or give a partial credit or refund. It must not be advertised until the business has configured it.

### 6.8 Promotions, referrals and credits

- Promo codes with eligibility rules (first booking, service, market, minimum spend, expiry, usage limits).
- Referrals: both the referrer and the referred customer earn configurable credit once the referred customer completes a first paid booking.
- **Service credits** can only be spent on home-service bookings and cannot be withdrawn as cash. Section 10.9 sets out their limits.
- Provider pay comes from the pay rules (Section 10.8) and is not reduced by customer discounts, promo codes or credits. The platform funds discounts.

### 6.9 Gifting and diaspora purchases

- A payer can book and pay for a service delivered to someone else, such as parents at home.
- International cards and any supported international methods appear at checkout, with prices shown in the market's currency and an indicative conversion where allowed.
- The recipient gets visit notifications by SMS or WhatsApp without needing an account. The payer gets status updates and receipts.
- Elderly-assistance packages can be bought this way, with a "family updates" option: a visit summary sent to the payer after each visit.
- Rules on currency, settlement and foreign exchange depend on the market's regulations and the gateway's capabilities (Section 19).

### 6.10 Business accounts

- Several sites, several users with roles (requester, approver, finance), spending approvals, a consolidated monthly invoice, VAT invoices with the business's tax registration number, and payment by bank transfer against an invoice where configured.

## 7. Provider Experience

home-service manages a registered, vetted provider network. Customers do not choose providers from a public directory.

### 7.1 Recommended packaging (open decision)

**Recommendation:** build a **dedicated provider app** with Expo (`home-provider/`). It shares design tokens, API types and translation infrastructure with the customer app, and it is published as a separate store listing. Reasons:

- Providers' needs are very different from customers' (jobs, check-in, earnings, SOS), and mixing the two makes both apps harder to use.
- Providers mostly use low-end Android phones on limited data, so a lean, focused app matters.
- Releases can be versioned and rolled out separately.

**Fallbacks:** providers who can't use a smartphone can be managed by ops on their behalf, with job offers sent by SMS and accepted by replying or through a call logged by ops. The design should not assume high digital literacy. Use icons, simple language, an Amharic-first UI in Ethiopia, and optional voice prompts.

### 7.2 Provider capabilities

- Registration and profile (photo, languages, experience, preferred work areas).
- Identity and document submission: national ID (for example Fayda or a kebele ID in Ethiopia, or a National ID / NIN in Uganda), police clearance, health certificate where required, and references.
- Skills, service categories and certification levels from training.
- Service coverage areas and home location, used for distance calculation and never shown to customers.
- Availability: weekly pattern, days off and leave requests.
- Job offers with service, date and time, duration, approximate area (the exact address appears only after acceptance), task scope and instructions.
- Accept or decline within a configured response window.
- Upcoming jobs, recurring visit schedule and placement schedule.
- Job status: accepted, en route (optional), arrived (check-in code), started, completed.
- Overtime extension requests (Section 6.6).
- Completion evidence where configured.
- Customer feedback, which providers see in aggregate to protect customer privacy.
- Incident reporting and the **SOS button** (Section 12.3).
- Earnings: pending, available and paid amounts, tips, adjustments, payout history and payout method (a mobile-money wallet or bank account).
- A training academy (Section 7.4).
- Support chat and a call-back request.

### 7.3 Recruitment and vetting pipeline (Admin and provider app)

Provider onboarding is a staged pipeline. Every stage is recorded, with who completed it and when:

1. Application, through the app, a field agent, a referral or a walk-in.
2. Screening call.
3. Interview and skills assessment.
4. Identity and document verification, using eKYC against a national ID system where available and permitted.
5. Reference checks.
6. Police clearance, required for enhanced-safeguarding services and configurable for others.
7. Health check, required for childcare where configured.
8. Training completion and assessment.
9. Activation for specific categories.
10. Ongoing work: document expiry tracking, re-verification, performance reviews, and suspension or offboarding with a recorded reason.

Customer-facing badges show only checks the business has actually carried out and recorded.

### 7.4 Training academy

- Training modules by category (cleaning standards, food hygiene, event catering and serving, office cleaning, car washing, childcare basics, elderly care basics, safeguarding, customer etiquette, safety).
- Video and illustration content in local languages, designed to work on low data by allowing downloads in advance.
- Quizzes and practical sign-off by a trainer, recorded in Admin.
- Certification levels (for example Level 1, 2 and 3) that can change eligibility for assignments and pay rates.

### 7.5 Fair work and provider retention

In a managed service, supply is the scarce side. Every trained provider who leaves takes recruitment, vetting and training cost with them, and often a household as well (Section 1.4). The provider experience is designed for retention, not only for task completion:

- **Pay shown up front:** a job offer shows what the provider will earn for it, including any allowances. The customer price is never shown.
- **Protection against late cancellation:** when a customer cancels or denies access late, the provider receives a configured share of their pay for that job.
- **Sensible travel:** assignment favours short journeys and keeps travel buffers between jobs, because cross-city journeys in heavy traffic are unpaid time. Transport allowances can be configured as a pay rule.
- **Predictable income:** a schedule visible at least a week ahead, recurring and placement work offered first to reliable providers, and guaranteed minimum hours where the employment model includes them (Section 19).
- **A career ladder:** certification levels raise the pay rate (Section 10.8) and unlock enhanced-tier and placement work.
- **Fast, clear payouts:** a payout schedule that never slips, and a pay statement for each period that lists every job, allowance, tip and deduction.
- **Early access to earned pay** (optional): a provider can withdraw part of pay already earned before the scheduled payout, within limits. This applies only to money already earned and needs a regulatory check per market, because anything more would be lending.
- **A voice:** a grievance channel with a response SLA, regular provider satisfaction surveys, and an exit survey when a provider leaves.

Section 18 tracks provider retention at 30, 90 and 180 days, and utilisation.

## 8. Operations

### 8.1 Operations-led provider search and manual assignment

Operators and authorised Admin users must be able to search the provider network and manually assign a provider to a request or job. This is a core capability, in every assignment mode: a service set to automatic assignment (Section 8.2) still needs it whenever the automatic run hands a job over to staff, and staff can take over any automatic run.

The provider search, as a list and a map view, filters by:

- Distance from the service address, with a configurable radius and nearest-first ordering.
- Service category, skills and certification level.
- Availability for the requested date, time and duration, including clashes and work already assigned.
- Coverage area: whether the address falls inside the provider's supported area.
- Verification status and required qualifications for the service's risk tier.
- Current workload, performance, preferred or blocked status for this customer, and continuity (whether the provider has served this customer before).
- Language match.

Each result shows the provider's name and photo, skills, approximate distance, availability, verification status, workload, rating and any constraints. Providers who fail a mandatory requirement are **not shown as assignable**, and the reason is given.

Authorised staff can:

- Open the request and see its requirements, location, schedule and instructions.
- Search and filter eligible providers.
- Assign a provider, or override a recommendation with a recorded reason. An override can never bypass safety, qualification or legal requirements.
- Notify the provider in the app, by SMS or by phone.
- Record whether the provider accepted, declined, didn't respond or confirmed by phone, with who recorded it and when.
- Reassign if the provider declines, becomes unavailable or doesn't respond within the window.
- Staff a **team job** with several providers, each with a role (lead or helper) and their own pay line. The lead checks the team in, and each provider's attendance is still recorded.

PostGIS handles distance, radius and coverage queries. The backend makes the final eligibility decision, never the Admin UI.

### 8.2 Assignment rules and assignment mode

The initial release uses rule-based recommendations, not AI. Candidates are ranked by a configurable weighted score: distance, continuity or preferred status, rating, workload balance and certification level. Admin can tune the weights per market.

**Who assigns the provider is configuration, not code.** Each market has a default assignment mode, and each service can override it. Both are versioned configuration (Section 5.6), changed by a market manager and recorded in the audit log.

| Mode | Who picks the provider | How it works |
|---|---|---|
| **Manual** | An operations agent | The backend ranks the eligible candidates and recommends the best (Section 8.1). The agent chooses one, sends the job offer, and records the response or reassigns. |
| **Automatic** | The backend | When a job needs a provider, the backend offers it to the top-ranked eligible candidate and waits for the response window. After a decline or an expired window, it offers the job to the next candidate. It stops when a provider accepts. If it reaches the configured number of candidates, or the hand-over time before the visit, it hands the job to the assignment queue with an alert for staff. |

In both modes:

- Automatic assignment uses the same eligibility checks, ranking, holds, response windows and pay shown up front as manual assignment. It offers a job only to a provider who passes every mandatory requirement, and only to a recommended candidate: it never makes an override. Only staff can override, with a recorded reason (Section 8.1).
- Staff see every automatic run in the assignment queue: who was offered the job and when, each response, and the next candidate. They can pause a run or take it over and assign by hand at any time. Every automatic step is recorded in the assignment's history with the system as the actor (Section 8.5).
- A team job is filled one role at a time, lead first, in the same way.
- The customer's preferred provider and "don't send again" requests (Section 6.4) apply in both modes.
- A binding-price booking (Section 5.3) is assigned after payment in the service's mode.
- These values are configured per market, and a service can override them: the mode, the number of candidates tried before the hand-over, the hand-over time before the visit, and the response window. Sample values are illustrative.
- A new service starts in manual mode until a market manager switches it.
- **Enhanced-safeguarding tier (childcare and elderly assistance):** whether these services may use automatic assignment is an open decision (Section 19, item 18). Until it is decided, they are manual only, and an override on them stays a maker-checker action (Section 9.2).

### 8.3 Service-level timers and queues

Admin shows work queues with timers:

| Queue | SLA example (configurable) |
|---|---|
| New requests awaiting review | First response within 30 minutes during business hours |
| Quotes due | Offer sent within 2 business hours |
| Awaiting provider response | Provider replies within 30 minutes |
| Automatic assignment handed over to staff | Alert immediately; a provider confirmed before the escalation for visits without one |
| Offers awaiting payment | Payment window, for example 24 hours |
| Visits today without a confirmed provider | Escalate 12 hours before the visit |
| Provider no-show or late check-in | Alert 15 minutes after the window starts; replacement flow |
| Overdue cycle and placement payments | Follow-up task at the due date plus the grace period |
| Complaints and incidents | Safety: immediate; quality: same business day |
| Expiring provider documents | 30 days before expiry |

Breached SLAs are highlighted and counted in reporting. Business hours and holidays follow the market's calendar.

### 8.4 Contact with customers and providers

Operations communicate through:

- In-app messaging tied to a request, booking, assignment or visit.
- Phone calls, using a click-to-call or call-centre integration where available, or calls made outside the system and logged by hand.
- SMS and WhatsApp/Telegram business messaging, where enabled, using approved templates for outbound messages.

The Admin console has a **contact panel** on every relevant record. Each communication log entry captures:

- The related request, booking, plan, placement, assignment or visit.
- The participant, and the phone number or conversation reference.
- The channel, direction (inbound or outbound) and timestamp.
- The staff member responsible.
- The outcome: reached, no answer, busy, call-back requested, provider accepted, provider declined, clarification needed or escalated.
- Notes, the next action and a follow-up date.
- Any resulting status change, linked to its timeline event.

A phone call is never treated as proof that a customer accepted a price or paid. Calls are not assumed to be recorded. Introducing call recording would need a separate legal, privacy and consent assessment for each market.

Phone numbers are masked in the provider app. Customer and provider reach each other through in-app chat or a masked call where the market supports it, so personal numbers are not exchanged.

### 8.5 Status tracking and audit history

Admin shows a chronological timeline for every request, order, plan and placement, with the related assignment, offer, payment, communication and visit events. Each event shows the status, timestamp, actor (customer, provider, staff, system or gateway), source or channel, and reason.

Status domains are kept separate, and **each state machine covers one concern**. A record's status answers only "where is this record in its own lifecycle?". Facts that belong to another record, such as an overdue invoice, an open complaint or a pending extension, live on that record and are shown as badges. This keeps each machine small, and it allows combinations a single status can't express, for example a visit that is in progress while an extension request is pending, or an active plan with an overdue invoice.

- **Request:** draft, submitted, under review, clarification required, shortlisting (placements), meet-and-greet (placements), offered, accepted, withdrawn, declined, expired. Provider-search progress comes from the assignment records, not from the request status.
- **Offer:** draft, sent, accepted, rejected, expired, withdrawn, superseded.
- **Agreement** (one-time order, recurring plan or placement, Section 4.3): awaiting payment, active, trial (placements), paused, notice period (placements), completed, cancelled.
- **Occurrence** (visit or placement shift): scheduled, provider confirmed, en route, arrived, in progress, completed, missed (provider no-show), no access (customer), skipped, rescheduled (replaced by a new, linked occurrence), cancelled.
- **Provider assignment:** candidate identified, offered to provider, awaiting response, accepted, declined, expired, cancelled, released (replaced by another provider).
- **Change request** (reschedule, skip, pause, extension, scope change, replacement): requested, approved, declined, expired, applied.
- **Invoice:** draft, issued, due, overdue, partly paid, paid, void, written off. Corrections are made with credit notes (Section 10.11).
- **Payment:** created, awaiting customer action (for example approving a mobile-money prompt), processing, verification pending, successful, failed, expired, cancelled, partially refunded, refunded, disputed.
- **Case** (complaint, incident, safety case, dispute): open, investigating, awaiting customer or provider, resolved, closed. Each case has a type, a severity and an owner.
- **Communication outcomes:** attempted, reached, no answer, follow-up required, resolved, escalated. These are not booking statuses.

Transitions follow controlled state machines enforced by the backend. Each machine is specified as a **transition table** (from state, event, guard, to state, side effects, allowed actors). The table is part of the engineering handoff, the code implements exactly that table, and tests are generated from it. Every change is added to a history that is immutable or tamper-evident, recording the previous and new state, the timestamp, the actor or source, and the reason. A status is never inferred from a phone call, a sent message, a delivered notification or a payment redirect alone.

### 8.6 Capacity, holds and supply planning

Assignment answers "who does this job?". A managed service also has to answer "do we have the people?" before it promises anything.

- **One availability source:** each provider's calendar combines their weekly pattern, exceptions such as leave and days off, committed occurrences and travel buffers. Assignment, binding prices and offer building all read this calendar, never their own copy of it.
- **Holds:** when an offer names a provider, or a customer is in binding-price checkout, the backend places a **time-limited hold** on that provider's time. The hold expires with the offer or checkout, and it becomes an assignment on acceptance and payment. Holds and assignments can't overlap for the same provider, and the database enforces this (for example a PostgreSQL exclusion constraint on provider and time range), so two operators can never double-book someone.
- **Capacity checks:** binding prices and same-day slots are offered only where eligible capacity exists in the zone (Section 5.3).
- **Recurring work forms routes:** recurring plans in the same area are grouped where possible, so a provider's week has short journeys.
- **Supply planning:** Admin shows, for each zone, service and week, the forecast demand in hours against the active provider hours available, and utilisation (paid hours divided by available hours). It flags zones where recruitment should start before demand is turned away, and zones where providers are under-used and likely to leave.

## 9. Admin Console

home-service has its **own Admin console** (Next.js), connected to its own backend.

### 9.1 Screens

- Configuration for countries, markets, cities and coverage zones, including Market Packs (Section 13.4).
- Service categories and catalogue, with translations.
- Dynamic customer forms and service options.
- Pricing models, rules, surcharges and price previews.
- Packages, inclusions and add-ons.
- Service availability by market or zone.
- Customer requests, final offers and revised offers.
- Orders, recurring plans, placements and scheduled visits.
- The recruitment pipeline, onboarding and verification.
- Provider skills, coverage areas, availability, leave and training records.
- The assignment queue, provider search (list and map), comparison, manual assignment, override reasons, acceptance tracking and reassignment, and automatic-assignment runs with pause and take-over.
- Assignment settings: the mode for the market and for each service, ranking weights, response windows, and the hand-over limits of automatic assignment (Section 8.2).
- The contact panel, communication log and follow-up tasks.
- Status timelines for every domain.
- Recurring and placement billing: schedules, due dates, reminder configuration and dispatch status, overdue accounts and follow-up of failed payments.
- Live operations board: today's visits, check-in status, late or no-show alerts and active SOS alerts.
- Supply planning: demand against provider capacity and utilisation by zone, service and week (Section 8.6).
- Complaints, incidents, safety cases, cancellations and refunds.
- Payments: transactions by gateway, webhook event log, reconciliation, and exceptions such as payments marked paid but not settled, or settled but unmatched.
- Provider earnings, commissions, adjustments and payout batches.
- Promotions, referrals and credits.
- Business accounts.
- Notification templates for each channel and language.
- Reports and operational metrics (Section 18).
- Users, roles, permissions and the audit log.

### 9.2 Admin roles (illustrative)

| Role | Main permissions |
|---|---|
| Super admin | All configuration, user management |
| Market manager | Market configuration, catalogue, pricing and assignment settings for their market |
| Operations agent | Requests, offers, contact, assignment |
| Dispatcher / supervisor | Assignment overrides, live board, escalations |
| Provider success | Recruitment pipeline, verification, training, provider records |
| Safeguarding officer | Safety incidents, safeguarding checks, enhanced-tier approvals |
| Finance | Payments, refunds, reconciliation, payouts |
| Support | Complaints, customer communication |
| Auditor (read-only) | All records, no changes |

Permissions are limited to a market. High-impact actions use **maker-checker approval**: refunds and payout batches above a threshold, pricing changes, overrides on enhanced-tier assignments, and manual changes to payment status. Taking a market live is requested by a super admin and approved only by the owner (Section 13.5); that approval belongs to the owner's account alone and is not part of any role.

## 10. Payments, Earnings and Payouts

**Every customer payment starts and ends in home-service's secure online checkout**, whether in the mobile app, on the website or through a payment link. Customers never pay providers directly, including in cash.

### 10.1 Payment sequence

1. The customer accepts an offer (or a binding price).
2. The backend issues an **invoice** for the agreement (Section 10.11) and creates a **payment intent** against it, with a fixed amount, currency, invoice reference and expiry.
3. The customer chooses a method, and the backend starts an attempt with the gateway the routing rules select.
4. The customer completes the payment: on a hosted checkout page, by approving a mobile-money prompt (USSD or app) on their phone, or with card 3-D Secure.
5. The backend confirms the result through the gateway **webhook, signature checked**, and a **server-side verify call**. A redirect or client success screen is never treated as proof.
6. The order is confirmed, receipts are sent, and the ledger records the entries.
7. The service is delivered, and provider earnings become eligible for settlement according to policy.

### 10.2 Gateway-neutral payment layer

The backend has a **payment provider abstraction**. Each gateway is an adapter that implements a common interface: create payment, verify, handle webhook, refund (where supported), payout or transfer (where supported), and fetch settlement report. Configuration for each market specifies:

- The enabled gateways and credentials, stored in a secrets manager and never in the database or code.
- The enabled payment methods and which gateway handles each one.
- **Routing and failover** rules: if gateway A is down or a method fails repeatedly, offer the same method through gateway B when it supports it.
- Minimum and maximum amounts, currency, and the customer-facing name and icon of each method.
- Whether gateway fees are absorbed or passed on, and how they are shown.

### 10.3 Ethiopia launch configuration (to be confirmed with each gateway)

| Gateway | Role | Methods to evaluate |
|---|---|---|
| **Chapa** | Main gateway for collections | telebirr, CBE Birr, Awash Birr and other bank wallets, bank transfer, local and international cards; split payments or subaccounts and transfers for payouts, to be assessed |
| **ArifPay** | Second gateway, and the M-Pesa Ethiopia route | Cards, bank and wallet methods, M-Pesa (Safaricom Ethiopia partnership), to be confirmed |
| telebirr direct | Optional later, for lower fees or a deeper integration | telebirr in-app or H5 payment |

The exact list of methods, fees, settlement times, refund support and payout APIs must be confirmed from each gateway's current documentation and contract before the build. Designs must not hardcode a list of methods. Checkout renders whatever methods the backend returns for the market.

### 10.4 Uganda configuration (example of a further market)

| Option | Methods |
|---|---|
| Aggregator (for example Flutterwave, Pesapal or DPO, chosen when the Uganda market is planned) | MTN Mobile Money, Airtel Money, Visa/Mastercard, bank |
| Direct telco APIs (later option) | MTN MoMo API, Airtel Money API |

Collections and payouts in Uganda are dominated by mobile money. Provider payouts should default to MTN or Airtel wallets.

### 10.5 Payment UX requirements

- Methods are grouped (Mobile money, Bank wallets, Cards, Bank transfer) and show local logos and names.
- **Mobile-money prompt flow:** a "Check your phone and approve the payment" screen with the amount, a countdown, "I didn't get the prompt" (resend, or switch method) and a clear timeout state. A payment pending for minutes must not show as failed until the gateway confirms it.
- A pending-payment state the customer can leave and come back to. The order shows "Payment processing", and a push or SMS arrives when it's confirmed.
- Retry with the same or a different method, without creating duplicate charges. Each intent has an idempotency key, and only one attempt can succeed for each intent.
- Payment links (SMS, WhatsApp) open a lightweight web checkout that works on low-end phones.
- Receipts show the market's required details (business name, tax registration number, VAT breakdown, receipt number), in a format confirmed with tax advisors (Section 19).

### 10.6 Money and currency rules

- Monetary values are stored as `BigDecimal` (or integer minor units), always with an ISO 4217 currency code.
- Each currency's **precision follows its configured exponent**. ETB has 2 decimals. UGX has 0 decimals in practice, and it must never be shown with cents.
- Customer-facing rounding is configurable per market (for example to the nearest 1 ETB or 100 UGX), applied in the backend and stored in the price snapshot.
- Formatting follows the locale: symbol or code, separators, and position (for example "ETB 1,250.00", "Br 1,250" or "UGX 85,000").
- Every order and payment stores an agreed **price snapshot** with lines, taxes, fees, discounts, currency and rounding. Later catalogue or price changes never alter past orders.
- Foreign-exchange amounts, where diaspora payments are supported, are stored as rate, source and timestamp, and are for display unless the gateway settles in another currency.

### 10.7 Refunds, cancellations and disputes

- Refunds follow the policy configured for each service and timing (for example free cancellation up to 24 hours before, then a percentage fee).
- Gateway refunds are used where supported. Where a method has no automated refund (common for some mobile-money methods), Admin offers a **manual refund workflow**: finance enters the refund destination, a maker-checker approves it, it is paid by transfer or payout API, and the proof is recorded.
- Supported outcomes: partial refunds, refunds of service credit (with customer consent, Section 10.9) and dispute handling.

### 10.8 Provider earnings and payouts

- Earnings are recorded as **ledger entries** that reference the order, visit, placement or payment. A double-entry ledger is recommended, with accounts for customer receipts, platform revenue, provider payables, tips, refunds, gateway fees and taxes withheld.
- Earnings states are kept separate: pending (work not yet completed or still in a dispute window), available (eligible for payout), in payout, paid and reversed.
- **Provider pay has its own rules (the pay book), separate from customer pricing (the price book).** For example: a rate per hour or shift by service, certification level, time of day and holiday, plus travel allowances and the late-cancellation share (Section 7.5). The platform margin is the difference between price and pay, and it is reported rather than configured as a percentage. Keeping the two apart stops promotions, rounding and customer surcharges from changing provider pay by accident, and lets pay rise with certification without repricing customers. A commission percentage remains available as one pay-rule type where a market's model calls for it. For placements, the provider wage and the platform fee are shown separately.
- Pay rules are versioned like pricing rules (Section 5.6), and each earning records the pay-rule version it used.
- Payouts can be scheduled (for example weekly or monthly) or requested by the provider within limits. They are batched, approved by maker-checker, and paid through a gateway payout API, mobile money or a bank file. Every batch is reconciled against gateway reports.
- Withholding tax and other deductions are configured per market where legally required (Section 19).
- A ledger balance is never presented as a safeguarded wallet. Actual custody of funds and payout arrangements depend on gateway capabilities and regulatory review.

### 10.9 Credits and stored value

Service credits from promotions, referrals or goodwill are platform-funded discounts. They can only be used for home-service bookings, cannot be withdrawn as cash, and have configurable expiry. A customer-funded wallet, or topping up an account balance, is **out of scope**, because it would amount to e-money and need a licence and regulatory approval in each market. Refunds go back to the original payment method by default.

### 10.10 Reconciliation

- Daily reconciliation for each gateway compares platform payments with gateway transactions and settlement reports.
- An exception queue lists items paid on the platform but missing from settlement, settled but with no matching platform payment, amount mismatches and duplicates.
- Every raw webhook payload is stored, unchanged, for audit, with any sensitive fields redacted.

### 10.11 Invoices and receivables

A payment intent is always raised against an **invoice**, never directly against an order. An invoice is a numbered record of what the customer owes, with lines taken from the price snapshot. It sits between agreements and payments for these reasons:

- One agreement produces many charges over time: cycles, monthly placement fees, overtime, late-cancellation fees and damage recovery. Each is an invoice, and the agreement's balance is the sum of its invoices.
- Corrections are made with **credit notes** against an issued invoice, never by editing it. Partial refunds, goodwill credits and placement gap credits (Section 4.2) all become credit notes, which gives finance and tax reporting a clean trail.
- Business accounts (Section 6.10) pay several invoices with one bank transfer, so a payment can be allocated across invoices.
- Overdue logic, reminders and grace periods (Section 6.3) work on invoices in one place, for every service model.
- Receipts and VAT reporting need sequential invoice numbers for each market. Numbering, gap rules and e-invoicing format are confirmed with a tax advisor (Section 19).

## 11. Notifications and Channels

| Channel | Use | Notes |
|---|---|---|
| Push (mobile apps) | Status updates, reminders, offers | Free; carries a deep link into the app |
| SMS | OTP, critical notices, payment links, provider job offers | Reliable on every phone; costs money per message, so templates are kept short and there is a budget per market |
| WhatsApp Business | Offers, payment links, reminders, support conversations | Only where the market supports it and the customer has opted in; outbound messages use approved templates |
| Telegram | Notifications and support, where adopted | Widely used in Ethiopia; a candidate channel, behind a feature flag. A Telegram Mini App that opens the web request form and checkout inside Telegram is a low-cost way to offer booking without an app install. |
| Email | Receipts, invoices, business accounts | Secondary channel in most markets |
| In-app inbox | Every notification, plus the history | Always available |
| Voice call (ops) | Confirmations, escalations, assisted customers | Logged in the contact panel |

- Templates are kept per channel, language and market, and versioned in Admin.
- Customers choose their channel preferences. Critical notices (security, payment failure, visit cancellation) follow a defined minimum channel policy.
- Notification dispatch is idempotent and logged with delivery status, so a reminder is never sent twice for the same event unless a retry policy calls for it.
- OTP: SMS first, then voice as a fallback, with rate limits and lockout.

## 12. Trust, Safety and Safeguarding

### 12.1 Customer-facing trust

- Provider verification badges, showing only completed and recorded checks.
- A visible vetting process on service pages.
- A clear scope and exclusions for every service.
- Cancellation, refund, replacement and guarantee policies visible before payment.
- Visit attendance (check-in) and completion status.
- Ratings and reviews after service.
- Support entry points on every order screen.

Unverified claims are never made, such as guaranteed background checks, insurance or damage cover, or medical qualifications. They appear only if the business has actually set up and verified them. If damage cover is offered, its terms and limits must be shown.

### 12.2 Privacy of personal data

- The full address and the customer's phone number are shown to a provider only once assigned. Access ends after the visit, except for recurring plans and placements.
- Phone numbers are masked in calls and chat where the market supports it.
- Childcare and elderly details are visible only to the assigned provider and authorised staff, and every access is logged.

### 12.3 Provider safety

Many providers are women working alone in private homes. The platform must:

- Offer an **SOS button** in the provider app that alerts the ops live board with location, plus optional emergency contacts, and starts a defined response procedure.
- Let a provider flag an unsafe household. Flags are reviewed by the safeguarding officer and can block future assignments there.
- Record and act on harassment and abuse reports through a protected process.
- Enforce maximum shift lengths and rest rules, configurable by market and service.

### 12.4 Enhanced safeguarding (childcare and elderly assistance)

- Extra provider checks (Section 3.2), with expiry and re-verification.
- A meet-and-greet before the first assignment or placement.
- Supervisor review, or a check-in call, during the first visits.
- Clear rules (for example no unsupervised outings unless approved, no medication administration unless the service is explicitly configured and the provider qualified).
- A visible distinction between non-medical elderly companionship and assistance, and medical care.
- Incident escalation with priority SLAs and safeguarding-officer ownership.

## 13. Multi-Country and Localisation

Ethiopia is the launch market, not a permanent architectural assumption. Everything that depends on country is configuration.

### 13.1 Configuration for each market

- Currency, precision, rounding and formatting.
- Payment gateways, methods, routing and payout channels.
- Languages, scripts and translations.
- Time zone, calendar display and time-of-day convention.
- Address schema and geographic coverage.
- Phone number format and validation.
- National ID types and verification methods.
- Service availability and options for each service.
- Provider verification requirements by risk tier.
- Taxes (VAT and others), fees and receipt or invoice requirements.
- Cancellation, refund, replacement and guarantee policies.
- Pricing, commission and payout schedules.
- Public holidays, business hours and holiday surcharges.
- Legal documents (terms, privacy notice, provider agreement) by version and language.
- Data protection settings (consent text, retention periods, data residency if required).

The app shows the **active market** wherever it affects availability, price or payment methods. A user can switch market, for example a diaspora customer, and the market change rebuilds the catalogue and checkout.

### 13.2 Ethiopia specifics

| Topic | Requirement |
|---|---|
| Languages | **Amharic** (Ethiopic script), English and Afaan Oromo (Latin script) at launch; Tigrinya (Ethiopic script) next. Fonts must render Ethiopic correctly (for example Noto Sans Ethiopic), and layouts must allow for text-length differences. |
| Calendar | Store everything in the Gregorian calendar and UTC. Offer **Ethiopian calendar display** (13 months) as a user preference, with Gregorian dates alongside on key screens such as offers, receipts and schedules. |
| Time of day | Ethiopians commonly use local time, where the 12-hour clock starts at 6:00 international time. Booking screens must state the convention clearly (for example "8:00 AM (2:00 local time)"), or show both. Mis-read times cause missed visits. |
| Addresses | No postcodes. Use a map pin as the primary input, plus city, sub-city (*kifle ketema*), woreda, an optional house number, a **landmark description** (for example "behind X building, blue gate") and building, floor and apartment. Never require a postcode. |
| Phone | +251, with mobile prefixes for Ethio Telecom and Safaricom Ethiopia. OTP over SMS. |
| Identity | Fayda national ID (eKYC where permitted), kebele ID, passport, driving licence. |
| Payments | ETB; Chapa and ArifPay (Section 10.3). |
| Tax | VAT and withholding are configured per market. Confirm rates, registration and e-invoicing or receipt rules with an Ethiopian tax advisor. |
| Holidays and seasons | Public holidays (for example Enkutatash, Meskel, Genna, Timket, Fasika, Eid al-Fitr, Eid al-Adha) are configurable for availability and surcharges. Fasting seasons affect cooking menus. |
| Housing | Apartments, condominiums, villas, compounds, G+ buildings, guards and gates are all intake options. |

### 13.3 Uganda specifics (example of a further market)

| Topic | Requirement |
|---|---|
| Languages | English at launch; Luganda and Swahili as options. |
| Calendar and time | Gregorian; EAT (UTC+3, the same as Ethiopia); international 12- or 24-hour clock. |
| Addresses | No postcodes. Map pin, district, division (in Kampala), parish or village, landmark, estate and plot number where available. |
| Phone | +256, MTN and Airtel prefixes. |
| Identity | National ID (NIN), passport; police certificate of good conduct for enhanced-tier services. |
| Payments | UGX (0 decimals); MTN MoMo and Airtel Money through an aggregator; cards (Section 10.4). |
| Tax and legal | Confirm VAT, withholding, receipting and data-protection registration requirements with Ugandan advisors. |

### 13.4 Market Pack (the checklist for a new country)

A country can go live when its Market Pack is complete in Admin and has been signed off:

1. Legal entity, licences and banking arrangements in the country.
2. Currency settings and rounding.
3. Languages and complete translations for every client and template.
4. Address schema and geocoding coverage tested in the launch city.
5. Coverage zones (PostGIS polygons) for the launch city.
6. Payment gateways contracted, adapters certified, test payments and refunds reconciled.
7. Payout channel tested end to end.
8. SMS sender ID and messaging templates approved.
9. Catalogue, forms, pricing and provider pay rules localised and reviewed, with price test cases passing.
10. Provider ID types, checks and training content localised.
11. Taxes, receipts and invoices approved by a local advisor.
12. Terms, privacy notice and provider agreement localised and legally reviewed. Data-protection registration completed where required.
13. Holidays, business hours and SLAs configured.
14. Support phone line and ops team ready.

### 13.5 Adding a market

The product is not built for particular countries. Ethiopia is the first market and Uganda the first one planned after it, but neither is a special case in the code.

- **Configuration, not code.** Everything in Section 13.1 is market configuration. A super admin creates the market in Admin, and staff complete its Market Pack there: currency and rounding, languages, time zone and calendar display, cities and coverage zones drawn on the map, address schema, phone format, ID types, holidays and business hours, taxes and invoice numbering, legal documents, payment methods with their gateway routing, payout channels, and messaging senders and templates. Changes are versioned (Section 5.6) and audited.
- **No country in the code.** Production code never names a country, currency, city, phone prefix, time zone or gateway as a special case. A rule that differs between countries is a setting that every market has. If a new country needs a rule that configuration cannot express, the configuration model is extended for every market, never special-cased for one.
- **Code only for new integrations.** A new country needs code only when it uses an outside service that no adapter supports yet: a payment gateway or payout channel (Section 10.2), an SMS or messaging provider (Section 11), an identity-verification service or a maps provider. Each adapter is written once, behind the common interface, and is then available to every market. A second country on a supported gateway needs only its settings and its own credentials in the secrets manager.
- **Translations are content.** A new language needs its translations of every client message and template, reviewed by a native speaker; it needs no code change.
- **The checklist gates go-live.** A market stays in draft until its Market Pack is complete. Admin checks what it can: every enabled language fully translated, at least one coverage zone, every enabled payment method routed to an available adapter with credentials present, a test payment and refund reconciled, a template for every critical notification in every language, taxes and invoice numbering set, holidays for the current year, and legal documents published. Staff record the rest (legal entity, licences, advisor approvals) with evidence. Customers cannot book or pay in a market that is not live. Going live needs two people: a super admin requests it, and **only the owner approves it** (owner decision of 2026-12-31, Section 19 item 19). The requester and the approver must be different people, and the approval is recorded in the audit log.
- **Clients carry no market.** A release of the website or an app is not built for one market, and the user picks a market only when the client cannot tell or the user wants another one:

  | Situation | Where the market comes from |
  |---|---|
  | Signed-in customer | The account, which belongs to one market |
  | First sign-in | The phone number's country code, matched against each live market's phone format; shown, and the user can change it |
  | Website visitor before sign-in | A guess from location, then browser language, shown clearly; the visitor confirms or changes it. A country that is not served gets a "not available yet" page. |
  | Booking for someone in another country (for example diaspora) | The user chooses where the service is needed, and the booking and its account belong to that market |
  | Moving country | The user switches market in the profile; the catalogue, prices and payment methods change (Section 13.1) |
  | Provider | The market the provider is registered, checked and paid in; the provider app does not switch |
  | Admin staff | The market switcher, limited to the markets the staff member's roles cover |

  Which phone codes belong to which market is market configuration, like everything else here. Currency, number, date and phone formats come from the market.
- **Isolation stays.** Every record belongs to one market (Section 15.9), so a new market adds data, not schema, and can later move to its own deployment if a data-residency law requires it.

## 14. Platform Architecture Handoff

```
 Customer app (Expo)   Customer web (Next.js)   Provider app (Expo)   Admin (Next.js)
          \                    |                        |                  /
           \___________________|________________________|_________________/
                                        |
                          home-service API (Spring Boot)
                       modular monolith · REST /api/v1
                                        |
        +------------------+------------+-----------+-------------------+
        |                  |                        |                   |
  PostgreSQL + PostGIS    Redis              Object storage        Integrations
  (source of truth)  (cache, rate limits,  (documents, photos;   payments: Chapa, ArifPay,
                      OTP, locks)           private, signed URLs)  UG aggregator · SMS ·
                                                                   WhatsApp/Telegram ·
                                                                   push · email · maps/geocoding
```

## 15. Backend Engineering Architecture

This section records the agreed technical direction so that design and engineering stay aligned.

### 15.1 Technology stack

| Layer | Technology |
|---|---|
| Customer mobile | React Native, Expo, TypeScript |
| Customer website | Next.js |
| Admin | Next.js, a separate application |
| Provider app | Expo (recommended) |
| Backend | Spring Boot 4, Java 25 |
| API style | REST, versioned (`/api/v1`), OpenAPI specification as the contract |
| Database | PostgreSQL with PostGIS |
| Persistence | Spring Data JPA and Hibernate for standard persistence |
| Specialised SQL | jOOQ (already in the API project) or Spring JDBC, for PostGIS, ranking, reporting and bulk operations |
| Cache and coordination | Redis, for caching, rate limiting, OTP throttling, short-lived locks and idempotency keys. It is never the source of truth. |
| Migrations | Flyway |
| Authentication | OAuth2/JWT, validated by the API as a resource server. The identity provider is owned by home-service (open decision: build in-house or self-host one). |
| Architecture | Modular monolith |

### 15.2 Backend modules

- **Identity and access:** phone OTP, sessions and tokens, roles, permissions limited to a market.
- **Customer:** profiles, addresses, household preferences, preferred and blocked providers, business accounts.
- **Provider:** recruitment pipeline, profile, documents, verification, skills, certification, coverage, availability, leave.
- **Training:** modules, assessments, certifications.
- **Service catalogue:** categories, services, variants, options, form definitions, inclusions and exclusions, risk tiers, translations.
- **Pricing:** models, rules, surcharges, promotions, tax lines, quote calculation, price snapshots.
- **Scheduling and agreements:** the agreement records of Section 4.3 (one-time orders, recurring plans and placements), their schedules, occurrences (visits and shifts) and change requests (rescheduling, skips, pauses, extensions, scope changes, replacements), service windows, holiday calendars.
- **Booking:** requests, review, offers and revisions, expiry, acceptance. Accepting an offer creates the agreement through the scheduling module's API.
- **Provider assignment:** candidate search and ranking, manual and automatic assignment, accept and decline, expiry, reassignment, replacement.
- **Fulfilment:** visit progression, check-in codes, overtime extensions, evidence, exceptions, attendance for placements.
- **Billing and payments:** billing schedules, invoices and credit notes, intents, attempts, gateway adapters, routing, webhooks, verification, refunds, recurring collection, payment links, reconciliation.
- **Ledger and payouts:** double-entry ledger, earnings states, commissions, tips, withholding, payout batches, payout reconciliation.
- **Promotions and referrals:** codes, referral tracking, service credits.
- **Reviews, support and safety:** ratings, complaints, incidents, SOS, safeguarding cases, disputes.
- **Notifications and communications:** templates, channel adapters, reminders, in-app messaging, contact logging, follow-up tasks.
- **Administration and audit:** controlled transitions, maker-checker approvals, configuration history, audit events.
- **Market configuration:** countries, cities, zones, currencies, languages, calendars, address schemas, ID types, taxes, holidays, legal documents, Market Packs.

These are logical modules inside one deployable unit, not separate microservices. Modules talk to each other through application services or domain events, not through each other's tables. **Module boundaries are checked in the build** (for example with Spring Modulith's verification tests or ArchUnit rules), so the monolith stays modular as the team and codebase grow. If a module ever needs to become a separate service, it can then be extracted along a boundary that already exists.

### 15.3 JPA and SQL data-access strategy

**JPA/Hibernate is the default for** standard CRUD, domain aggregates, relationships and transactional operations.

**jOOQ or JDBC is used selectively for** PostGIS distance, radius and containment queries, candidate ranking, reports and analytics, bulk operations, and PostgreSQL-specific features.

Rules:

- SQL lives in repository or data-access components only.
- Read-heavy endpoints return DTOs or projections, and large object graphs are avoided.
- Lazy loading with explicit fetch plans, watching for N+1 queries.
- No JPA entities outside the persistence and application boundary.
- `BigDecimal` and currency codes for money. Never floating point.
- Optimistic locking (version columns) on bookings, assignments, availability, payments and ledger-affecting records.
- When JPA and jOOQ/JDBC share a transaction: one datasource and one transaction manager, flush before any dependent SQL, and refresh or clear the persistence context where needed.
- JPA and SQL never update the same records without clear consistency rules.
- Only parameterised SQL.
- Indexes follow real query patterns, including GiST indexes for spatial columns.
- Measure before optimising or caching.

### 15.4 PostgreSQL and PostGIS

PostgreSQL is the source of truth. PostGIS covers:

- Provider home or base locations (points) and service coverage polygons.
- City and zone service boundaries for each market.
- Nearby-provider searches with configurable radii, and distance ordering.
- Geographic filtering during assignment.

Use a consistent coordinate reference system (WGS 84 / SRID 4326) and geography-aware distance calculations in metres. PostGIS supplies the geography. The rest of the assignment policy (skills, verification, availability, workload, continuity, performance) belongs to the application domain.

### 15.5 Data integrity rules

- Flyway migrations are the authoritative schema history.
- Price snapshots (lines, taxes, fees, discounts, currency, rounding) are stored on offers, orders and payments, and never change once agreed.
- Instants are stored in UTC, alongside the IANA time zone of the service location. Calendar display (Gregorian or Ethiopian) is a presentation concern.
- Recurring plans and placements are modelled separately from their visits.
- Provider earnings are double-entry ledger entries with explicit states and references.
- Payment transitions are idempotent and driven by verified gateway events. Raw gateway events are stored.
- Audit history is kept for high-impact administrative and financial actions.
- Status-transition events are stored separately from current-status fields.
- Communication events record actor, participant, related record, timestamp, outcome and follow-up.
- Manual assignment is validated on the backend, and overrides and their reasons are recorded.
- Reminder scheduling is idempotent per billing event.
- Personal data is classified (for example normal, sensitive, child or elderly data), with retention periods enforced by scheduled jobs.

### 15.6 Integrations and deployment

- Payment gateways, SMS, WhatsApp/Telegram, push, email, maps and geocoding, eKYC and storage are integrated through adapters owned by home-service, with credentials for each market and environment.
- Credentials, webhook endpoints, signing secrets and storage buckets belong to home-service and live in a secrets manager.
- Development, staging and production each have their own configuration and database. Gateway sandbox credentials are never used in production.
- APIs are versioned for compatibility, so that the apps can be released independently. Mobile clients send their version, and the API can require a minimum version.
- Observability from day one: structured logs, request correlation IDs, health checks, metrics, error tracking and audit trails. Passwords, OTPs, tokens, payment secrets and unnecessary personal data are never logged.

### 15.7 Core domain model

The agreement model in Section 4.3 is the backbone of the schema:

```
 Request ──< Offer (versions) ──1 Agreement ─────────────────────┐
  (form answers +             (price snapshot,                   │
   form version)               policy and rule versions)         │
                                   │                             │
                ┌──────────────────┼────────────────────┐        │
          Schedule            Billing schedule     Change requests
                │                  │
         Occurrence ──< Assignment >── Provider    Invoice ──< Payment intent ──< Payment attempt
         (visit/shift)  (role, pay line)              │
                │                                 Credit note
       Check-in, evidence, ratings                    │
                                               Ledger entries (double-entry)
```

`──<` means "one to many". An offer has several versions when it is revised, and one accepted version becomes the agreement.

- **Rolling generation:** schedules generate occurrences and invoices over a rolling horizon (for example 4 to 8 weeks ahead), not indefinitely. A plan change regenerates only future occurrences that are not yet locked, meaning not already assigned, notified or billed.
- **Snapshots:** an agreement keeps the offer it was created from and every rule version it used, so its price and policies can always be explained, years later.
- **Cases** (complaints, incidents, disputes) and communication log entries can point at any of these records.

### 15.8 Reliable asynchronous work and timers

This system is full of timers: offer and hold expiry, provider response windows, SLA escalations, payment reminders and grace periods, occurrence generation, document expiry, retention deletion, reconciliation runs and payout batches. Losing one means a missed visit or an unpaid provider.

- **Transactional outbox:** domain events are written in the same database transaction as the state change, and published after commit. Spring Modulith's event publication registry on PostgreSQL is one way to do this. No event is lost on a crash, and none is published for a rolled-back change.
- **Idempotent consumers:** every event and job carries an ID, and handlers record what they have processed, so a retry never sends a second SMS or posts a second ledger entry.
- **Durable, cluster-safe scheduling:** timers are stored as rows in PostgreSQL (due time, target record, action), using a database-backed scheduler such as db-scheduler, JobRunr or Quartz with a JDBC store. In-memory `@Scheduled` timers are not used for business deadlines. Timers survive restarts, run once even with several API instances, and are visible in Admin.
- **Webhook inbox:** inbound gateway and messaging webhooks are stored raw, acknowledged quickly, and processed asynchronously from an inbox table, so a slow handler never makes a gateway retry or give up.
- Redis is never the record of a queue or a timer (Section 15.1).

### 15.9 Market isolation and long-term deployment

- Every business table carries a `market_id`. Queries are scoped to a market by default in the data-access layer, and PostgreSQL row-level security can back this up for staff access.
- There are no joins or foreign keys across markets, except for platform-wide reference data.
- Internal IDs are globally unique and time-ordered (for example UUIDv7). If a future data-residency law requires it, a country's data can then move to its own deployment (a "cell") without ID collisions or schema changes.
- Customer-facing references (order, invoice and request numbers) are short, readable codes per market, separate from internal IDs, so they can be read out over the phone to the call centre.

**Cells: one product, deployed where each country needs it.** The code, the website, the customer app, the provider app and Admin are each one product for every country. Only the backend can be deployed more than once.

- **A cell** is one complete running copy of the backend: the API, its PostgreSQL database, Redis, object storage, its secrets and its background work (outbox, timers, webhook inbox). Every cell runs the same code and the same release. A cell holds one or more markets, and a market lives in exactly one cell. Cells share no database and never call each other.
- **One cell at launch.** Every market starts in the same cell. A market gets its own cell when there is a reason: a data-residency law, a local entity or regulator that requires separation, or a market large or risky enough to keep apart. Whether Ethiopia needs an in-country cell from the start is part of open decision 7 (Section 19).
- **The market directory** is the only shared piece. It is a small public list of live markets: code, names, languages, phone codes and the address of the cell that serves each one. It holds no personal data and no business records. It is published as a static, signed file on a CDN, so a cell outage does not take it down, and clients keep their last copy. Admin updates it when a market goes live or moves.
- **Clients find their cell through the directory.** The website, the apps and Admin resolve the market (Section 13.5) and then call that market's cell. No client release has a backend address built in, so a market can move without an app update. The website and Admin servers store nothing; if a country's law also covers where personal data is processed, the same website build is deployed next to that country's cell.
- **What each cell has of its own:** its domain for the API, webhooks and payment links; its gateway credentials and webhook endpoints; its scheduled work; its backups, monitoring and alerts.
- **Accounts.** A customer or provider account belongs to one market, so it lives in that market's cell. Staff sign in through the shared staff identity provider (Section 15.10), and each cell keeps its own record of the staff who work in its markets and their roles. Platform reference data (currencies, languages, platform settings) comes from the same migrations in every cell.
- **Releases.** A release is deployed cell by cell, first to one cell and then the rest, so every cell runs the same version within one rollout. The contract rules on breaking changes (Section 15.11) keep clients working while cells briefly run different versions.
- **Moving a market to another cell** copies every row that carries its `market_id` into the target cell during a short planned maintenance window. UUIDv7 IDs cannot collide, and no record links across markets. Then the directory entry switches, and the old copy is deleted after verification. Building this tool is Stage 3 work (Section 17); launch needs only the directory and clients that use it.
- **Reporting across markets** uses aggregated, non-personal figures that each cell exports, never a query across cells.

### 15.10 Identity and access

- Customers and providers sign in with phone OTP. Staff sign in through a separate identity with single sign-on and **mandatory multi-factor authentication**. A compromised customer account must never be one step from Admin.
- Recommendation for open decision 12 (Section 19): run the customer and provider identity inside the backend's identity module, using Spring Authorization Server or an equivalent, rather than operating a separate identity product at launch. Tokens are short-lived, refresh tokens rotate, and sessions are bound to a device.
- Sensitive actions (changing the payout account or phone number, large refunds) need fresh verification (Section 16).

### 15.11 Testing and quality

- Integration tests run against real PostgreSQL with PostGIS and Redis in containers (Testcontainers), not an in-memory database.
- The OpenAPI specification is the contract. TypeScript clients for the website, the apps and Admin are generated from it, and contract tests stop a breaking change from merging.
- Every gateway adapter has a fake for local development and tests, plus a library of recorded webhook payloads (success, failure, duplicate, out of order, late) that is replayed in CI.
- State-machine tests are generated from the transition tables (Section 8.5).
- Money tests cover precision and rounding for every configured currency, including 0-decimal UGX.
- A typed **analytics event catalogue** (for example `offer_viewed`, `payment_started`) exists from Phase 0, separate from audit events. Success metrics (Section 18) can only be measured if they are instrumented from the start.

### 15.12 Repository status (December 2026)

Each application in the repository is currently a framework starter template: the Spring Boot project has its dependencies and an empty configuration, and the Expo and Next.js apps contain starter screens. Before feature work begins, Phase 0 should add:

- A local environment (for example Docker Compose) with PostgreSQL plus PostGIS, and Redis.
- A first Flyway migration that enables the `postgis` and `btree_gist` extensions (the latter for the exclusion constraints in Section 8.6).
- Testcontainers, module-boundary tests and a CI pipeline that builds and tests every application.
- An OpenAPI-first API skeleton and a shared `packages/` folder for the generated API client, design tokens and translations.
- Final app names, bundle identifiers and URL schemes, replacing the starter values (for example `home-mobile` and `homemobile`) before any store registration.

The order of work, the tasks and the rules for building with parallel AI agents are in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## 16. Non-Functional Requirements

| Area | Requirement |
|---|---|
| Devices | Customer and provider apps run well on low-end Android phones (2 to 3 GB RAM). Android is the main platform in launch markets, and iOS is also supported. |
| Network | Usable on slow, unstable 3G and 4G: compressed images, paginated lists, a small app download, optimistic UI where safe, retries with backoff, form drafts saved offline, and job details cached in the provider app. |
| Web | The customer web checkout and payment-link pages load quickly on low-end phones, with minimal JavaScript on the checkout path. |
| Availability | Target 99.5% for the API at launch. Payment webhooks are queued and processed reliably even after downtime. |
| Security | OWASP ASVS-aligned practices, rate limits on OTP and login, SIM-swap aware session handling (re-verification for sensitive actions), encrypted storage of sensitive documents, signed short-lived URLs, an audit of admin access, and least-privilege roles. |
| Payments security | Hosted or tokenised gateway flows only; card data never touches home-service servers; webhook signatures verified; idempotency keys. |
| Accessibility | WCAG 2.2 AA for web, platform accessibility for mobile, readable type sizes, icon and text labels, and colour that is never the only signal. |
| Localisation | Every string is externalised, with no concatenated sentences, plural rules handled, Ethiopic fonts available, and number, date and currency formatting by locale. |
| Data protection | Comply with each market's data-protection law (for example Ethiopia's Personal Data Protection Proclamation and Uganda's Data Protection and Privacy Act, to be confirmed by counsel): consent records, data-subject requests, retention schedules, breach procedure. |
| Performance | Catalogue and home screen respond in under 300 ms (p95) at the API, and provider search responds in under 1 s (p95) in the launch city. |

## 17. Roadmap

| Stage | Scope |
|---|---|
| **0. Foundations** | Monorepo, CI, environments, identity, market configuration (Ethiopia), versioned catalogue and form engine, pricing and pay rules, agreement model, outbox and durable timers, payment layer with the Chapa adapter, Admin skeleton (Section 15.12) |
| **1. Launch: the complete product (Ethiopia, Addis Ababa)** | Everything in Sections 3 to 16 for the Ethiopia market. **Services:** all eleven launch categories (Section 3.1), including childcare and elderly assistance with enhanced safeguarding (Section 12.4), and event catering, post-event cleaning, office cleaning and car washing at home (owner decision of 2026-12-31). **Models:** one-time visits, recurring plans and placements (shortlist, meet-and-greet, trial, monthly billing, attendance, replacement guarantee). **Prices:** quote, estimate and binding instant price with capacity-checked holds (Section 5.3). **Customers:** website, payment-link checkout and customer app with the same journeys; self-service reschedule, skip and pause within policy; preferred provider; overtime approval; ratings and tips; referrals, promo codes and credits; gifting and diaspora purchases; business accounts. **Providers:** provider app with onboarding, documents, training academy, job offers, visit day, extension requests, SOS and earnings. **Markets:** market set-up and go-live in Admin, so that further countries need configuration and no code change (Section 13.5). **Operations:** the complete Admin console (Section 9), with manual and automatic assignment configurable per market and service (Section 8.2) and supply planning (Section 8.6). **Payments:** Chapa and ArifPay with routing and failover, payouts and reconciliation. **Channels:** SMS, push, WhatsApp and Telegram. **Languages:** Amharic, English and Afaan Oromo. |
| **2. Further markets (repeated for each country)** | A new country set up and taken live in Admin through its Market Pack (Sections 13.4 and 13.5), plus adapters for any gateway, payout channel or messaging provider not yet supported. Uganda (Kampala) is the first planned: Uganda Market Pack, UGX, an aggregator adapter for MTN and Airtel Money, English, mobile-money payouts, and local legal and tax configuration (Sections 10.4 and 13.3). |
| **3. Scale** | More cities in existing markets, binding instant prices for more services, direct telco integrations, Tigrinya, deeper analytics, and a market moved to its own deployment if a data-residency law requires it |

**One launch (owner decision of 2026-12-24).** The owner decided that there is no intermediate launch: "There is no middle launch. I need the complete system." v2.1 split Phase 1 into an ops-assisted launch (1a) and a self-service phase (1b), with depth and trust features in Phase 2. That split is withdrawn, and all of it ships at the Ethiopia launch.

What this changes:

- **The launch is bigger and later.** More owner decisions and external work must be finished before it (Section 19, and the owner track of the implementation plan): the employment model for placements, the binding-price model, the safeguarding procedures and officer, the ArifPay merchant account, WhatsApp and Telegram business accounts, the referral and promotion terms, and native-speaker review of Afaan Oromo as well as Amharic.
- **There is no ops-only period to learn from.** v2.1 wanted the business to learn real prices, durations, supply and cancellation patterns before automating them. Configuration keeps that option without a second launch: automatic assignment and binding prices are switched on per service, so a service can start in manual mode with quotes and estimates and move once the data supports it. The Section 18 metrics are tracked from the first day.
- **Nothing is built twice.** The agreement model (Section 4.3) already serves visits, plans and placements, so adding them at once adds configuration and screens, not new workflows.

## 18. Success Metrics

| Metric | Why it matters |
|---|---|
| Time from request to offer (median, and % within SLA) | Responsiveness, compared with local alternatives |
| Offer-to-payment conversion | Clarity of prices and checkout |
| Payment success rate by method and gateway | Gateway reliability; tells routing what to change |
| Fill rate (% of confirmed visits with a provider who checked in) | Operational reliability |
| Provider no-show rate and median replacement time | Trust |
| Customer retention: recurring plan renewal rate, 90-day repeat rate | Product–market fit |
| Rating and complaint rate per 100 visits | Quality |
| Safety incidents and response time | Safeguarding |
| Provider earnings per active provider, payout timeliness | Health of the supply side |
| Provider retention at 30, 90 and 180 days, with exit reasons | Supply is the scarce side; each lost provider costs recruitment and training (Section 7.5) |
| Provider utilisation (paid hours ÷ available hours) by zone | Under-use drives providers away; over-use means demand is about to be turned away (Section 8.6) |
| Contribution margin per visit and per agreement (price − provider pay − gateway fees − incentives − direct ops cost) | Whether growth makes or loses money; the basis for every pricing and promotion decision |
| Leakage rate: recurring plans and placements that end at the same time as their provider stops taking platform work; hire-direct conversions | Disintermediation (Section 1.4) |
| Automatic refund rate on binding prices | Whether capacity checks work (Section 5.3) |
| Automatic assignment: share of jobs filled without a hand-over, and median time to an accepted offer, by service | Whether the ranking and the configured limits work (Section 8.2) |
| Reconciliation exceptions (count and age) | Financial control |

## 19. Legal, Compliance and Open Decisions

These need business, legal or technical decisions. Designs must use configurable placeholders and flag them:

1. **Provider employment model (blocking for the launch build):** employed staff, independent contractors or an agency-placement model, especially for placements. This affects payroll, payouts, tax withholding, leave, guaranteed hours and termination. Choose one model per market at launch (Section 4.2).
2. **Licensing:** whether the business needs a licence to operate as an employment or placement agency in each market.
3. **Payment custody and payouts:** whether funds are collected into a merchant account and paid out by home-service, or split at the gateway (for example through Chapa subaccounts). This needs regulatory and gateway confirmation.
4. **Gateways:** the final list of methods, fees, settlement times, refund support and payout APIs from Chapa and ArifPay; the choice of Uganda aggregator.
5. **Diaspora payments:** foreign-currency acceptance and settlement rules, and gateway support.
6. **Tax:** VAT registration and rates, receipt and e-invoicing format, and withholding on provider payouts for each market.
7. **Data protection:** registration, consent, retention and any data-residency requirements for each market.
8. **Background checks:** which checks are available and legally permitted (police clearance, eKYC against the national ID), and who pays for them.
9. **Damage cover and guarantees:** whether insurance or a damage policy is offered, and its terms.
10. **Binding instant price (needed before the launch):** whether a provider is guaranteed before payment or assigned after payment with an automatic refund. Recommended: capacity-checked holds, then assignment after payment (Section 5.3).
11. **Provider interface packaging:** a dedicated Expo app is recommended (Section 7.1).
12. **Identity provider:** build in-house, or self-host a home-service-owned IdP. Recommended: identity inside the backend for customers and providers, and separate staff SSO with MFA (Section 15.10).
13. **Automatic renewal and recurring charges:** whether opt-in auto-payment is offered, and on which gateways.
14. **Telegram and WhatsApp:** business account availability and template approval for each market.
15. **Cash:** whether cash is accepted in any form, for example collected by ops agents and never by providers. The current rule is no cash (Section 21). That protects against leakage, fraud and provider safety risks, but it may exclude households that prefer cash. Review it with data from the first months after launch.
16. **Hire-direct terms:** whether customers may employ a provider directly for a conversion fee, how the fee is set, and whether non-solicitation terms can be enforced in each market (Section 1.4).
17. **Early access to earned pay:** whether it can be offered to providers in each market without a lending licence (Section 7.5).
18. **Automatic assignment for the enhanced-safeguarding tier:** whether childcare and elderly-assistance services may use automatic assignment, and if so with which extra checks (for example a supervisor confirming each automatic acceptance). Until decided, these services are manual only (Section 8.2).
19. **Market go-live sign-off: decided 2026-12-31.** A super admin requests go-live, and only the owner approves it; the owner cannot approve their own request. The approval belongs to the owner's account alone, so giving it to anyone else needs a new owner decision (Sections 9.2 and 13.5).
20. **Rules for the services added at launch (Section 3.1):** the food-handling requirements, and any licence or health certificate, for event catering in each market; how ingredients are paid for when a provider shops for them, given the no-cash rule (this also applies to the market-shopping add-on for cooking); and any water-use or waste-water rules for car washing at home. Until decided, these services stay unpublished in the launch catalogue, and their forms and prices are illustrative.

## 20. Design Deliverables

Produce a coherent design system and a complete, navigable prototype ready for engineering.

1. Product information architecture and navigation map for each app.
2. Customer journey maps for one-time visits, recurring plans, placements, assisted (call-centre or payment-link) journeys and diaspora gifting.
3. A customer screen inventory and high-fidelity mobile screens, plus responsive web versions of the key journeys (browse, configure, offer, checkout, order management).
4. Dynamic configuration examples for all eleven launch categories.
5. Instant-estimate, quote and final-offer screens with configurable price breakdowns.
6. Payment screens: method selection, the mobile-money prompt, card, bank transfer, pending, success, failed and retry, and expired, all on both mobile and web.
7. Order tracking, visit-day screens (en route, check-in code, completion), overtime approval, and rating with tip.
8. Recurring plan and placement management, payment schedules, reminders, and due, overdue and failed states.
9. Provider app: onboarding, documents, training, job offers, schedule, check-in, extension request, SOS and earnings.
10. Admin console: queues with SLA timers, request review, offer builder, provider search (list and map), manual assignment, automatic-assignment runs and assignment settings, live operations board, contact panel, timelines, recruitment pipeline, payments and reconciliation, payouts, Market Pack configuration.
11. Empty, loading, offline, error, unavailable-in-area, payment-failed, payment-pending, offer-expired, no-provider-available and success states.
12. Localisation samples: Amharic (Ethiopic script) and English screens; an Ethiopian calendar and local-time display; a Uganda variant in UGX with MTN and Airtel methods.
13. Reusable components, form patterns, design tokens and interaction notes.
14. A clickable prototype linking the main customer, provider and Admin journeys.
15. An implementation handoff covering screen names, component behaviour, field definitions and validation.
16. A platform architecture handoff (Section 14).
17. API and data ownership notes mapping each major workflow to its backend module.
18. Operations contact screens for in-app, phone, SMS and WhatsApp communication, with outcomes, notes and follow-ups.
19. Status timeline designs for every status domain, and the transition table for each state machine (Section 8.5).
20. Admin screens for versioned configuration: draft, compare, test cases and publish (Section 5.6), and supply planning (Section 8.6).

All sample content and prices must be labelled **illustrative**. Create an original visual identity for home-service that doesn't reuse another product's name, wording or branding. The identity should feel trustworthy, warm and local, while working across markets.

## 21. Scope Boundaries

- This brief covers product design and architecture direction. The product launches complete in Ethiopia, and further markets, starting with Uganda, follow by configuration (Sections 13.5 and 17).
- No plumbing, electrical or other trades in the initial scope, and no unmanaged provider directory.
- Customers do not pick providers from a directory or negotiate with them. They may mark a provider as preferred, and choose between shortlisted candidates only in placements.
- No payment is taken at request submission in quote or estimate mode. Payment follows the customer's acceptance of the offer.
- No cash payments to providers, and no customer-funded wallet.
- No single hardcoded form, pricing formula, schedule, currency, language, calendar or payment method.
- No use of another product's Admin console, backend or identity.

**Success criterion:** the designs show home-service as an independently operated, multi-platform, managed, multi-country home-services product. Customers configure services on mobile or web, see clear prices, pay with the methods they already use (telebirr and bank wallets in Ethiopia, MTN and Airtel Money in Uganda), and get vetted, trained providers assigned and supervised by home-service. Its own Admin console, its own Spring Boot and PostgreSQL/PostGIS backend, and configurable Market Packs make launching a new country a matter of configuration, not reconstruction.

---

## Appendix A: Glossary

| Term | Meaning |
|---|---|
| Request | A customer's submitted service requirements, before an offer |
| Offer | home-service's confirmed scope, schedule, provider arrangement and price, with an expiry |
| Order / booking | A paid, confirmed engagement |
| Agreement | The backend record of what the customer bought: a one-time order, a recurring plan or a placement (Section 4.3) |
| Occurrence | One scheduled unit of work generated by an agreement: a visit, or a placement shift |
| Visit | A single scheduled service occurrence |
| Change request | A request to reschedule, skip, pause, extend, change scope or replace a provider, approved or declined before it is applied |
| Case | A complaint, incident, safety case or dispute, with a type, severity and owner |
| Hold | A time-limited reservation of a provider's time while an offer or checkout is open |
| Invoice / credit note | A numbered record of what a customer owes, and the record that reduces it |
| Price book / pay book | The versioned rules for what customers pay, and the separate rules for what providers earn |
| Pricing dimension | A named, price-relevant value (for example bedrooms or hours) that form fields map to |
| Disintermediation | Customer and provider continuing directly, outside the platform |
| Recurring plan | A paid service cycle that generates visits |
| Placement | A long-term arrangement with a dedicated provider, billed monthly |
| Market | A country (and optionally a city) with its own configuration |
| Market Pack | The complete configuration and compliance checklist needed to launch a market |
| Risk tier | A classification of a service that drives provider verification and safeguarding requirements |
| Payment intent | The backend record of an amount to be collected for an order or cycle |
| Payment attempt | One try at paying an intent through a specific gateway and method |
| Ledger entry | An immutable financial record (double-entry) behind earnings, fees and refunds |
| Local time (Ethiopia) | The Ethiopian convention of counting the 12-hour clock from 6:00 international time |

## Appendix B: Sources consulted (December 2026)

- Etalem by GoodayOn: [gooday.io](https://gooday.io/), [gooday.io/etalem](https://gooday.io/etalem)
- Chapa developer documentation, split payments: [developer.chapa.co/docs/split-payment](https://developer.chapa.co/docs/split-payment)
- Safaricom Ethiopia M-PESA and ArifPay partnership: [safaricom.et](https://www.safaricom.et/whats-new/latest/news-and-blogs/safaricom-m-pesa-and-arifpay-sign-partnership-agreement)
- ArifPay SDK: [github.com/arifpay-net/laravel](https://github.com/arifpay-net/laravel)
- Flutterwave, Uganda mobile money: [developer.flutterwave.com/docs/uganda](https://developer.flutterwave.com/docs/uganda)

Facts about third-party products and gateways are reference points only. Confirm them with each provider before the build.
