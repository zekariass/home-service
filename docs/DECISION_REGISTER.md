# Home-service decision register

As of 2026-12-31.

## How to read this register

This register lists the business decisions the system was waiting on. **On 2026-12-31 the owner decided D1 to D16 and accepted the Recommended answer to every contract question below**, so each Recommended column is now the rule. The owner also asked for a simple system: build the simplest thing that meets these rules. Agents never guess these answers (AGENTS.md rule 3). They build the feature behind a placeholder marked `OPEN-QUESTION` in the code and labelled ILLUSTRATIVE, and nothing that depends on the answer goes live until you decide.

**There are two kinds of decision:**

- **Plan decisions (D1 to D15).** Large choices listed in the implementation plan (Plan §3). They shape the whole product, such as how providers are employed or where the system is hosted.
- **Contract questions (Q1, Q2 and so on, per area).** Smaller rules found while writing each module’s API contract, such as how long a promotion hold lasts. Each area numbers its own questions, so “Promotions Q4” and “Training Q4” are different questions.

**What each part of an entry means:**

| Part | What it tells you |
| --- | --- |
| ID | The short name agents use in code and pull requests, for example D6 or Promotions Q4. Quote it when you answer. |
| What it means | The question in plain words, and why the system needs an answer. |
| Options | The realistic choices (plan decisions only). For a contract question, the alternative is usually to keep the placeholder or to pick the recommendation. |
| Recommended | What the agents suggest and why, in one or two lines. It is a suggestion only: it becomes a rule only when you accept it. |
| What waits on it | What can’t go live, or what stays a placeholder, until you answer. |
| What the system does today | The placeholder already built, which is what happens if you never answer (contract questions only). It is always the cautious choice, and its values are labelled ILLUSTRATIVE. |

**How to answer.** Reply with the entry's ID and one of:

- “accept”, to take the recommendation;
- your own choice, in a few words;
- “later”, to leave the placeholder in place.

Answers can also be given in a Claude Code session, for example “accept all recommendations in Promotions except Q4”. Each answer is then recorded in the design or plan through a docs pull request, and the agents replace the placeholders.

**Urgency.** D1, D2, D3, D6, D7 and D8 come first: the launch cannot go live without them. Most contract questions can wait until their feature is close to release.


## Decisions taken on 2026-12-31

| ID | Decision |
| --- | --- |
| D1 | Independent contractors paid per job (option b); pay rules stay configuration, so a market can change model later. |
| D2 | A large international cloud in the nearest region; the system stays cell-ready (Design §15.9) so a market can move to its own cell later if the law requires it. |
| D3 | The domain is qelel.com (brand Qelel); app names and bundle identifiers follow it. |
| D4 | Google Maps Platform. |
| D5 | Staff sign in with a company email address on the company domain (SSO with MFA). |
| D6 | Configurable per country: tax, VAT, invoice numbering and receipt format are market configuration, set at market set-up. |
| D7 | As recommended in the decision register: free until 24 hours before a visit, a partial fee inside 24 hours, the full price for a no-access visit, and a share of each fee to the provider; the hours and percentages are configuration. |
| D8 | Configurable: prices and pay rates are set in the price books and pay books per market. |
| D9 | Hire-direct is allowed for a conversion fee, behind an on/off switch per market. |
| D10 | No cash at launch, reviewed with data after launch. |
| D11 | Capacity-checked hold, then payment, then assignment. |
| D12 | Manual only at launch; reconsider with safeguarding data. |
| D13 | As recommended in the decision register, all configurable: one referral credit for both sides once the referred customer's first paid visit is completed, with an expiry, and one reward per phone number and per address. |
| D14 | International payments go through an international payment gateway, configured as a market payment method. |
| D15 | A free re-do when a complaint comes within 24 hours of the visit, then a credit or refund if the re-do fails; the windows are configuration. |
| D16 | Only the owner approves a market going live, after a super admin requests it, never their own request. |
| Contract questions | Every Recommended answer in the tables below, including market set-up Q18 (lock the reviewed versions of other modules' settings in the go-live approval). |

The sections below keep the explanation of each question and what the system did before the decision. Agents apply each answer in the task that owns it.

## Plan decisions D1 to D15

Fifteen plan decisions are open, and six of them (D1, D2, D3, D6, D7 and D8) stand between the system and launch. Several of them need a lawyer or a tax advisor, and those are marked. The recommendation there is only a starting point for that conversation.

### D1 Provider employment model

- **What it means:** the legal relationship between home-service and the cleaners, nannies and carers it sends out. It decides who pays tax and pension, whether providers get leave and guaranteed hours, and how termination works. The design asks for one model per market at launch (Design §4.2, §19.1).
- **Options:** (a) employed staff on payroll; (b) independent contractors paid per job; (c) an agency-placement model, where home-service places workers with households.
- **Recommended:** decide it with Ethiopian labour counsel. The working lean is (b), contractors, for the launch: per-visit pay rules and payouts are already built for it. Pay rules are configuration, so a market can later move to (a). Placements may need (c), so ask counsel about the licence that needs (design §19.2).
- **What waits on it:** pay-rule defaults, provider payouts and all placement work. It was due at the start of Wave 0.3, so it is the most overdue.

### D2 Hosting provider and region

- **What it means:** where the servers and database physically run. Ethiopia’s 2024 personal data protection law may require some personal data to stay in the country. If so, Ethiopia gets its own “cell”: its own backend and database, running the same code (Design §15.9).
- **Options:** (a) a large international cloud in the nearest region; (b) an Ethiopian data centre; (c) (a) for now, with a later move to (b) if the law requires it.
- **Recommended:** ask counsel about data residency first. If in-country hosting isn’t required, take (a). The cell design lets a market move to another cell later without a client release.
- **What waits on it:** staging and production environments (P1.L1 to L3) and the market directory (P1.Y4).

### D3 Brand name, domain and app names

- **What it means:** the public name, the website address, and the app names and store identifiers.
- **Options:** your choice of name. Check that the domain, the app-store names and the SMS sender ID are free.
- **Recommended:** decide it soon. SMS sender-ID registration and store listings take weeks, and the app identifiers are hard to change after the first release.
- **What waits on it:** store listings, the SMS sender ID and the payment-link domain.

### D4 Maps and geocoding provider

- **What it means:** the service that turns an address into a map point, and draws maps for coverage zones and provider search. Addis Ababa has many informal addresses, so coverage quality matters.
- **Options:** (a) Google Maps Platform; (b) Mapbox; (c) an OpenStreetMap-based provider.
- **Recommended:** (a) for its geocoding coverage, always alongside a dropped pin and a landmark field. Compare its cost at the expected volume first.
- **What waits on it:** address and zone tooling in production, and the map view in Admin.

### D5 Staff sign-in

- **What it means:** how office staff (operations, finance, support) sign in to Admin. The design asks for single sign-on (SSO) with multi-factor authentication (MFA), separate from customer and provider sign-in (Design §15.10).
- **Options:** (a) the work-email provider you already use (Google Workspace or Microsoft Entra); (b) a self-hosted identity provider such as Keycloak.
- **Recommended:** (a), with MFA enforced for every account. It needs no server of its own, and staff leave it when their email account is closed.
- **What waits on it:** staff login in production. Development uses a fake sign-in.

### D6 Invoice numbering, VAT and receipts

- **What it means:** whether home-service charges VAT and at what rate, how invoice numbers run, and what a legal receipt must show. Some tax rules also require registered receipt formats or e-invoicing (Design §10.11, §19.6).
- **Options:** set by tax law, not by preference.
- **Recommended:** engage a tax advisor before milestone M4. The invoicing mechanism is already configurable, so the answer becomes configuration, not code.
- **What waits on it:** live invoices and receipts.

### D7 Cancellation, refund and replacement policies

- **What it means:** what a customer pays when they cancel late, what is refunded and when, and what happens when a provider has to be replaced.
- **Options:** a time-based fee scale, a flat fee, or no fee.
- **Recommended:** a simple time-based scale as a starting point: free cancellation up to 24 hours before a visit, a partial fee inside 24 hours, and the full price for a no-access visit. Part of each fee goes to the provider. The hours and percentages are yours to set.
- **What waits on it:** the policy configuration seed data, and the late-cancellation fee being built now (P1.E1b).

### D8 Launch prices and provider pay rates

- **What it means:** what customers pay for each service, and what providers earn for it.
- **Options:** set from local market prices and your target margin.
- **Recommended:** run a short price survey of local agencies and informal rates. Set provider pay first, at a rate that attracts good providers, and add your margin on top. Every price shown today is illustrative.
- **What waits on it:** live price books and pay books.

### D9 Hire-direct terms

- **What it means:** whether a customer may hire a provider directly, outside home-service, for a one-off conversion fee, and whether non-solicitation terms in the contract can be enforced (Design §1.4).
- **Options:** (a) forbid it; (b) allow it for a conversion fee; (c) allow it freely.
- **Recommended:** (b), after counsel confirms enforceability. A fair, published route is easier to enforce than a ban.
- **What waits on it:** the customer terms text.

### D10 Cash policy

- **What it means:** whether cash is ever accepted. The current rule is no cash, to prevent leakage, fraud and risk to providers.
- **Recommended:** keep no cash at launch, and review it with real data after the first months.
- **What waits on it:** nothing before launch.

### D11 Binding instant price model

- **What it means:** for services sold at an instant price, whether a provider is guaranteed before the customer pays, or assigned after payment with an automatic refund if no one is free (Design §5.3).
- **Recommended:** the design’s own recommendation: check capacity and hold a slot, take payment, then assign.
- **What waits on it:** instant-price checkout (P1.A4 and P1.A5). Quote and estimate modes don’t wait.

### D12 Automatic assignment for childcare and elderly care

- **What it means:** whether the system may pick the provider automatically for enhanced-safeguarding services, or a person must always choose (Design §8.2).
- **Recommended:** manual only at launch, as today. Reconsider once safeguarding data exists, perhaps with a supervisor confirming each automatic choice.
- **What waits on it:** nothing. These services stay manual until you decide.

### D13 Promotion, referral and credit terms

- **What it means:** the amounts, eligibility, expiry and anti-abuse limits for discount codes, referral rewards and service credits.
- **Recommended:** a small, simple launch programme: one referral credit for both sides after the referred customer’s first paid visit, with an expiry date and one reward per phone number and per address. The amounts are yours.
- **What waits on it:** live promotions. The mechanism (P1.Q1) is built and configurable.

### D14 Diaspora payments

- **What it means:** how relatives abroad pay for services in Ethiopia: which international methods, which currency is shown, and how the money is settled (Design §6.9).
- **Recommended:** international cards through a gateway that supports them, with prices shown in the local currency plus an approximate amount in the payer’s currency. Confirm what foreign-exchange rules and the gateways allow.
- **What waits on it:** gifting payments from abroad (P1.X2).

### D15 Service guarantee terms

- **What it means:** what home-service promises when a customer is unhappy, such as a free re-do within a window, a partial credit or a refund.
- **Recommended:** a re-do at no charge when a complaint comes within 24 hours of the visit, then a credit or refund if the re-do also fails. The windows are yours to set.
- **What waits on it:** advertising the guarantee. Claims are built (V0-C), but the guarantee isn’t shown until it is configured.

### Other open items in Design §19

Design §19 has open items with no D number of their own yet. All of them need a lawyer, a gateway or a regulator:

- an employment or placement agency licence (item 2);
- payment custody: collect then pay out, or split at the gateway (item 3);
- the final gateway methods and fees (item 4);
- data-protection registration and retention (item 7);
- which background checks are allowed, and who pays for them (item 8);
- damage cover (item 9);
- automatic renewal of recurring charges (item 13);
- Telegram and WhatsApp business accounts (item 14);
- early access to earned pay (item 17).

The recommendation is to give each of these a D number when you start the legal conversations.

## Training (contract T0-C, PR #94)

Training is the provider academy: lessons, quizzes, sign-offs and certification levels, which unlock better-paid work. Fifteen questions are open. The ones that matter most are Q2 (pass marks), Q5 (what levels unlock) and Q6 (expiry), because levels affect pay and assignment.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Who may sign off a provider’s practical assessment, and whether certification-path changes need a second person to approve (maker-checker). Also how a revoked certification can be lifted. | Any staff member with the sign-off permission; no second approval. A trainer can never sign off themselves. A revoked level comes back only on a newer completion. | Trainers and training leads sign off. Path changes need a second approver, because they change pay. |
| Q2 | The quiz pass mark and how answers are scored. | 80% pass mark; every question equal; multiple-choice questions all or nothing. | Accept 80%, all or nothing. |
| Q3 | How many times a provider may retake a failed quiz, and how long they wait between tries. | Unlimited retakes, no wait. | 3 retakes, then a 24-hour wait. That stops learning the answers by trial. |
| Q4 | Whether a quiz taken offline in the app counts. | It counts; an unsubmitted attempt expires after 14 days. | Accept. Many providers have patchy data. |
| Q5 | Which certification levels exist and what each unlocks (services, pay). | Illustrative levels; each level needs the modules of the levels below it; no minimum time or rating. | Two or three levels per skill at launch, set with your operations lead. Pay per level belongs to D8. |
| Q6 | Whether certifications expire and need refresher training. | They never expire. If you set an expiry, an expired level can’t be earned again yet. | Annual refresher for childcare and elderly care, none for cleaning at launch. This also needs a retake path. |
| Q7 | How automatic training awards combine with levels staff set by hand. | An award only raises a level; an award ending only lowers it, never raises it. | Accept. It is the safe choice. |
| Q8 | Whether finishing the required modules ticks the training stage of onboarding automatically. | Never; staff tick it. | Automatic once the required modules and sign-offs are complete, to save staff time. |
| Q9 | What a provider sees after a quiz: only pass or fail, or their score too. | Pass or fail only, so the answer key can’t be worked out. | Show the topics they missed, not the score. Combine with Q3’s limit. |
| Q10 | Whether every lesson must be viewed before the quiz. | No; viewing is progress only. | Accept. |
| Q11 | Which modules a provider sees, and whether a suspended provider may keep training. | Every published module; suspended providers may train. | Accept. |
| Q12 | Which languages a module needs before it can count, and when AI-translated text may be published. | At least one market language; review before publication, not recorded. | Amharic and English for every required module, with a native speaker’s review recorded. |
| Q13 | A technical convention for repeat-safe requests (Idempotency-Key). | Uses fulfilment’s convention. | Accept. This is technical; the agents settle it. |
| Q14 | What happens to existing certifications when the path behind them changes or a module is retired. | Existing certifications stay valid. | Keep them, with a 90-day grace period to take any new required module. |
| Q15 | How long training records (answers, sign-offs, awards) are kept. | Follows the provider record’s retention, still open. | Decide with data-protection counsel (Design §19 item 7). |

## Safeguarding (contract S0-C, PR #95)

Safeguarding covers childcare and elderly-care work, the “enhanced” tier. Before a provider works for a household with children or older people, they need extra checks, a meet-and-greet and reviewed first visits. Thirteen questions are open. Q1 to Q3 matter most: until a safeguarding officer exists (Q1), nobody can be approved, so the system fails closed.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Who the safeguarding officer is, and which staff roles may approve safeguarding steps. | Nobody holds the approval permission yet, so nobody can be approved for enhanced work. | Name one safeguarding officer plus a deputy, with a role of their own that ordinary operations staff don’t hold. |
| Q2 | Which checks a childcare or elderly-care provider needs. | Police clearance, a health check, the safeguarding training module, a meet-and-greet and reviewed first visits. | Accept, if counsel confirms that police clearance and health checks can be required (Design §19 item 8). |
| Q3 | How often each check must be renewed. | Never, except when a document carries its own expiry date. | Police clearance every 12 months; a health check every 12 months; a training refresher every year (training Q6). |
| Q4 | Which training module is the safeguarding module. | A placeholder code, `safeguarding-basics`. Nobody passes it until that module is published. | Accept the code, and have the training lead write and publish the module before launch. |
| Q5 | What counts as one “household” for meet-and-greets and reviews. | The customer who receives the service, per service category. | Accept. |
| Q6 | Meet-and-greet rules: who approves the result, whether video counts, and what happens after one is revoked. | The officer approves and can never be the person who ran it. Video counts. After a revocation, only the officer may book another. | Accept, except that the first meet-and-greet for a childcare placement should be in person. |
| Q7 | How many of a provider’s first visits to a household are reviewed, and how fast. | The first 3 visits, each reviewed within 24 hours. An overdue review doesn’t block later visits. | Accept 3 and 24 hours, but block the next visit when a review is more than 48 hours overdue. |
| Q8 | What happens after a concern is raised in a review. | Nothing automatic; the officer decides. | Accept, and also hide the provider from new enhanced-tier work until the officer has acted. |
| Q9 | What happens when a provider’s check expires in the middle of a plan or placement. | Nothing is cancelled; the work is flagged, job details are withheld, and staff replace the provider. | Accept. |
| Q10 | How long the log of who viewed child or elder data is kept. | Forever. | Decide with data-protection counsel; at least as long as the records themselves. |
| Q11 | Which views count as an “access” and are logged. | Every staff or provider view of child or elder data, including downloads and job details, but not a customer viewing their own data. | Accept. |
| Q12 | Who may read the access log, and whether it is part of a person’s copy of their own data. | Only staff with the access-log permission; not included in a data copy. | Accept the permission; ask counsel about data copies. |
| Q13 | How long safeguarding staff notes are kept, and whether they can be erased. | Kept with the record. | Decide with data-protection counsel, together with booking’s staff-notes question. |

## Changes to bookings and provider marks (contract N0-C, PR #96)

This area covers customers rescheduling, skipping or pausing visits of a plan, and marking a provider as “preferred” or “don’t send again”. Fourteen questions are open. Q1 and Q2 belong with D7: they are the cancellation fee and refund rules.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | The fee windows for late changes: how close to a visit a change becomes paid, and how much it costs. | Illustrative: free until 24 hours before, 10% after that, no changes once the visit has started. | Set together with D7. The illustrative scale is a reasonable start. |
| Q2 | When a customer skips a paid visit, whether they get a refund to their payment method or a credit, and whether they may choose. | A credit note: it reduces an unpaid invoice, or is refunded to the original method on a paid one, possibly after a staff approval. | Refund to the original method by default, so no stored credit is needed. |
| Q3 | Limits on how many visits can be skipped or how often a plan can pause. | No limit on skips; each pause has a maximum length. | Accept for launch; watch usage. |
| Q4 | The longest a plan may pause. | 28 days (illustrative), with no charge. | 28 days for weekly plans; let the operations lead set it per service. |
| Q5 | Whether a provider is told that a household marked them “don’t send again”. | Never told; they simply see fewer jobs. | Accept. Telling them risks conflict with the household. |
| Q6 | Whether a mark applies to every service or only to the one it was made for. | Every service of that customer. | Accept. |
| Q7 | Whether a provider is paid when a customer reschedules or skips late. | The policy decides whether they are compensated, and the pay book sets the amount. | Yes: give the provider a share of any late fee (see D7). |
| Q8 | Whether a customer’s own change needs staff approval. | No; the system applies it at once. | Accept for changes outside the fee window. |
| Q9 | Rules for the new time when rescheduling, and whether the price can change. | The usual availability checks; same price; a public holiday is shown but not charged extra. | Accept. Add holiday pricing later if needed (D8). |
| Q10 | Whether a change fee must be paid before the change takes effect. | No; it goes on a separate invoice. | Accept. |
| Q11 | Whether resuming a paused plan costs anything, and how resumed visits are billed. | Free; billed on the plan’s normal schedule. | Accept. |
| Q12 | Which staff roles hold the new change and mark permissions. | Not yet decided. | Operations agents and leads. |
| Q13 | Which visits allow a mark. | “Preferred” only after a completed visit; “don’t send again” after any accepted assignment. | Accept. |
| O4 | Which amount a percentage fee is taken from. | The agreed price of the one visit. | Accept. |

Two older questions are reused here: only the payer may change an agreement (PR #31), and how staff verify a caller (booking, PR #72). Both are listed under “Other” below.

## Extra time, tips and the service guarantee (contract V0-C, PR #97)

This area covers a provider asking for extra time during a visit, customer tips, and guarantee claims when a visit wasn’t good enough. Sixteen questions are open. Q1 (the overtime price) and Q12 (the guarantee terms, the same as D15) matter most. Until they are set, extra time can’t be requested and no guarantee is offered.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | How extra time is priced: per hour or per step, and from which price list. | An overtime rate per step from the booking’s own price book (illustrative 300.00 per hour). No rate set means no extra time. | Accept, and set the rate with D8. |
| Q2 | How much extra time one visit can add, and whether it may run into the provider’s next job. | 60-minute steps, at most 120 minutes; refused when it would overlap the next job. | Accept. |
| Q3 | Who may ask for extra time and who approves it. | Only the lead provider asks; only the payer approves; staff may record one agreed by phone. | Accept. |
| Q4 | How long the customer has to approve before the request lapses. | 30 minutes; nothing is charged when it lapses. | Accept. |
| Q5 | What a provider earns for extra time. | Pay is recalculated for the longer visit; helpers who were present get the same. | Accept. |
| Q6 | When the customer pays for approved extra time. | It is approved at once and invoiced separately on normal payment terms. | Accept. |
| Q7 | Tip amounts and timing. | On, with presets of 50, 100 and 200; custom amounts from 10 to 1000; only after rating; within 14 days. | Accept, with presets set per market in local currency. |
| Q8 | Who pays the payment gateway’s fee on a tip. | home-service absorbs it, so the provider gets 100%. | Accept. It keeps the “100% to the provider” promise simple. |
| Q9 | How a tip is split on a team job. | Equally between the lead and the helpers who were present; any remainder goes to the lead. | Accept. |
| Q10 | How a tip appears for tax: its invoice number and any tax line. | In the normal invoice sequence, with no tax line, and never counted as revenue. | Ask the tax advisor with D6. |
| Q11 | When tips are paid out to the provider, and whether a tip can be refunded. | With the next payout; refundable only before it is paid out. | Accept. |
| Q12 | The service guarantee terms (D15). | Nothing is offered. Example terms: a 48-hour claim window, a re-do within 72 hours, or a 50% refund. | Decide with D15. The example terms are a good start. |
| Q13 | Whether a guarantee claim affects provider pay or ratings. | Unreleased pay is held while a claim is open; nothing already paid is taken back; ratings are unaffected. | Accept. Look at repeat claims in provider reviews instead. |
| Q14 | Who may claim, and how often. | The payer or the person served; one claim per visit. | Accept. |
| Q15 | Whether a successful claim gives a refund or a service credit. | The terms list the remedies; a credit only when the customer prefers it. | Refund by default; credit on request. |
| Q16 | Which staff roles may see tips and decide claims, and whether a second approver is needed. | Not yet decided. | Support leads decide claims; refunds keep billing’s existing second approval. |

## Promotions, referrals and credit (contract Q0-C, PR #98)

This area covers discount codes, “invite a friend” referral rewards and service credit, all part of D13. Twenty-one questions are open. Most can be answered as one package: the main choices are Q2 and Q3 (what a code can do), Q13 (reward amounts) and Q15 (abuse rules). No promotion goes live until D13 is decided.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles may create, approve and pause promotions. | Proposed permission codes only. | A marketing role creates; a finance lead approves. |
| Q2 | The kinds of discount and their caps. | A percentage, with an optional cap, or a fixed amount. | Accept. Always set a cap on percentage codes. |
| Q3 | Whether discounts stack. | One code per invoice; credit can be added on top, after the code. | Accept. |
| Q4 | Who a code can be limited to. | First booking, service, minimum spend and validity dates. “First booking” means no earlier invoice paid through a gateway. | Accept for launch. Add city or zone rules later if marketing needs them. |
| Q5 | Usage limits per code and per customer. | Both limits must be set; held and used codes both count. | Accept. |
| Q6 | Which charges a code can reduce. | Visits, monthly fees and extra time only; never fees, damage charges, tips or payment fees. | Accept. |
| Q7 | Whether a code or credit can pay a tip. | Never, so tips always come from the customer. | Accept. |
| Q8 | Whether a discount may make an invoice free. | No; there is always a minimum amount to pay. | Accept, with the minimum set at the smallest amount the gateway accepts. |
| Q9 | When a code is applied. | At checkout only. It is held for a short time, then used when payment starts. One use covers one invoice. | Accept. |
| Q10 | How a percentage discount is rounded. | Down to the currency’s smallest unit, which favours the business slightly. | Accept. |
| Q11 | How one discount is spread across the lines of an invoice. | In proportion, with any remainder on the last line. | Accept. This is accounting detail. |
| Q12 | What happens to a code or credit when a booking is cancelled or refunded. | A code use is never given back; credit is given back as credit, with its original expiry. | Give back a single-use code when the invoice was never paid, for example after a failed payment. |
| Q13 | Referral reward amounts and how long they last. | Set on the referral promotion; no amounts yet. | Decide with D13. |
| Q14 | When a referral counts as earned. | At the friend’s first confirmed payment; a later refund doesn’t take it back. | Earn it when the friend’s first visit is completed, not when they pay. It is harder to abuse. |
| Q15 | Rules against referral abuse. | No self-referral; one claim per account; claims only before the first paid booking; a limit per referrer; a shared-device check; staff can void a referral. | Accept, and add one reward per phone number and per address. |
| Q16 | How long a new customer has to enter a friend’s referral code. | A set number of days after signing up, once. | 7 days. |
| Q17 | Whether credit expires, and which credit is spent first. | Expiry depends on the source; soonest-expiring credit is spent first; a reminder before expiry. | 90-day expiry for referral credit. |
| Q18 | Which promotion actions need a second approver. | Every promotion; goodwill credits above a set amount. Pausing or ending takes effect at once. | Accept. |
| Q19 | What a customer sees about who used their referral code. | Counts only, no names. | Accept. |
| Q20 | Credit granted by a campaign, and codes that give credit instead of a discount. | Not supported yet. | Leave it out of launch. |
| Q21 | Who may enter a code. | Only the signed-in payer; not payment-link payers, staff or business accounts. | Accept. Staff can give goodwill credit instead. |

## Gifts, family updates and business accounts (contract X0-C, PR #101)

This area covers three things:

- booking a service for someone else, such as a parent, who may have no account (the “recipient”);
- optional updates to the payer about visits to that person;
- business accounts, where a company books for its sites and pays one monthly invoice.

Twenty-two questions are open. The business-credit questions matter most: Q5 (spending approvals) and Q8 (paying monthly on credit) carry money risk.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles manage business accounts and recipients. | None set. | Operations leads verify businesses; finance manages credit terms. |
| Q2 | The roles inside a business account (requester, approver, finance) and who manages its users. | A fourth role, account administrator; whoever applies gets every role. | Accept. |
| Q3 | How a business account is opened and checked. | The business applies itself; staff verify it before it can book. | Accept. |
| Q4 | The format of a business’s tax number, and whether it is checked. | Format check from market configuration only. | Accept. Check it against a registry later if one is available. |
| Q5 | Spending approvals: spending limits, who approves, and whether someone may approve their own request. Extra time added later currently needs no approval. | Every booking needs approval unless a limit is set; one approver; nobody approves their own request. | Accept, and close the extra-time gap: extra charges above a set amount also need approval. |
| Q6 | Who inside a business sees what, for example whether requesters see invoices. | Only finance members see invoices. | Accept. |
| Q7 | Business sites: their addresses, contacts, and what happens when one is archived. | Members can be limited to some sites; an archived site’s agreements continue. | Accept. |
| Q8 | Paying monthly on credit: the credit limit, payment terms, and blocking when overdue. | Services first, one invoice a month, 30 days to pay. | 30 days, a credit limit per business set by finance, and new bookings blocked when an invoice is 15 days overdue. |
| Q9 | The monthly business invoice as a tax document (D6). | Seller and tax lines are missing until configured. | Ask the tax advisor with D6. |
| Q10 | Manual bank transfers for business invoices: the account details, matching, and a second approver. | Off by default. | Turn it on with two-person confirmation of each match. |
| Q11 | What suspending or closing a business account blocks, and what must be settled first. | Not defined. | Suspension blocks new bookings; closing requires every invoice paid. Keep records as long as tax law requires. |
| Q12 | Personal data inside a business account: who sees members’ names, and what is kept after someone leaves. | An invitation’s data is deleted once it is used or expires; a removed member leaves only an ID in the history. | Accept. |
| Q13 | How long a business invitation lasts, and whether it is sent by SMS. | No SMS; the link is shared by the business. | 7 days, sent by SMS showing only the business name. |
| Q14 | A recipient with no account: consent and opting out of messages. | Recorded as a contact; the payer confirms the recipient agreed; only staff can stop messages. | Let the recipient stop messages themselves by replying STOP. |
| Q15 | How long a recipient’s contact details are kept. | Masked for the payer; erased 90 days after the agreement ends. | Accept. |
| Q16 | Which messages a recipient gets. | Visit messages only, never a price or the payer’s number. | Accept. |
| Q17 | Family updates to the payer: cost, consent, photos, and whether the provider’s note may mention health. | Free; the payer opts in with consent; no photos; kept 90 days. | Accept, and add a rule that notes never contain health details. |
| Q18 | Who the recipient of a business booking is. | The person who booked it. | Accept. |
| Q19 | Who pays business invoices, and whether promotions apply. | The business’s finance members; no promotions. | Accept. |
| Q20 | Whether a business may book for someone who isn’t at one of its sites. | No. | Accept. |
| Q21 | Whether the payer may change the recipient after a booking is accepted. | Yes, while the agreement runs. | Accept. |
| Q22 | Who takes over a business’s bookings when the person who made them leaves. | Nobody; the bookings continue and are invoiced, but no visit messages are sent. | Any other requester at the same site takes them over automatically. Otherwise staff reassign them. |

## Placements (contract P0-C, PR #103)

A placement is a long-term arrangement: a nanny or housekeeper works regularly for one household, paid monthly, after a shortlist, a meet-and-greet and a trial period. Twenty questions are open. Many of them depend on D1, the employment model, and on labour law (Q20). Answer D1 first: Q5, Q7 and Q10 follow from it.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles manage placements. | None set. | A placement coordinator role. |
| Q2 | The trial period: its length, its price, and the notice needed during it. | 14 days, included in the first month; no notice needed during the trial. | Accept. |
| Q3 | The replacement guarantee: how fast home-service must find a new provider, and what a customer pays for asking for one. | Within 7 days of cover ending; unlimited replacements by home-service; a customer request costs 10% after the trial. | Accept 7 days, but make customer-requested replacements free once in the first 3 months. |
| Q4 | Credit for days with no provider (a “gap”). | Credited per uncovered shift at month end and refunded to the original payment method. | Accept. |
| Q5 | Notice to end a placement, on each side. | 30 days for both sides, none during the trial; no fee. Providers are asked for 14 days. | Depends on D1 and labour law. 30 days is a reasonable default. |
| Q6 | What the final settlement includes when a placement ends. | Unused prepaid shifts refunded pro rata; unpaid invoices stay due; a second approver. | Accept. |
| Q7 | Provider leave: how much, and whether it is paid. | No entitlement set, so nothing is owed; uncovered leave isn’t a gap. | Decide with D1 and labour counsel. Offering a stand-in during leave is a strong selling point. |
| Q8 | How attendance is recorded. | Live-out providers check in; for live-in providers, the household confirms each week. Disputes are allowed until the week is final. | Accept. |
| Q9 | The monthly billing cycle, and what happens when a customer doesn’t pay. | Months run from the start date; non-payment doesn’t pause or end the placement. | Pause after 7 days unpaid, end after 30 days, with notices to both sides. |
| Q10 | How a provider is paid on a placement. | Per attended shift, once attendance is final; leave and absences earn nothing. | Decide with D1. |
| Q11 | Provider profile cards on the shortlist, and the provider’s consent to show them. | As in the contract’s privacy rules. | Accept. |
| Q12 | Whether every placement needs a meet-and-greet. | Yes, in person or by video; childcare and elderly care also need the safeguarding record. | Accept. |
| Q13 | When cover starts if the first payment comes after the start date. | When the payment arrives. | Accept. |
| Q14 | How a customer’s request to replace their provider works. | Approved at once; the current provider works until the replacement starts. | Accept. |
| Q15 | How live-in and live-out placements are told apart. | By the service variant in the catalogue. | Accept. |
| Q16 | A placement paid by one person for someone else. | The person served sees cover and attendance; the payer handles billing. | Accept. |
| Q17 | Shortlist size and deadline. | At most 3 candidates; no deadline; candidates’ time isn’t held. | 3 candidates, and the customer chooses within 5 days. |
| Q18 | How home-service itself ends a placement. | With notice, or at once for safety reasons. | Accept. |
| Q19 | Whether businesses can have placements. | Yes, on their monthly invoice. | Accept. |
| Q20 | Labour-law matters: minimum wage, leave, termination and hours. | Nothing is assumed; all of it comes from configuration. | Take these from counsel with D1. |

## Visit day and ratings (contract E0-C, PR #46)

The visit day is the provider travelling, checking in with a code or GPS, doing the work and completing it; the customer then rates the visit. Nineteen questions were raised. The most important are Q4 (check-in code limits), Q5 (how long GPS data is kept), Q8 (no-access visits, part of D7) and Q19 (gifts to someone without an account).

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles handle visit problems, and whether no-access decisions need a second person. | Their own permission; the person who confirmed a no-access can’t also review it for finance. | Accept. |
| Q2 | The exact steps of a visit day (en route, checked in, completed, missed), and how a replacement visit is recorded. | As in the contract; a visit is marked missed only by staff, after the late alert. | Accept. This is mostly technical. |
| Q3 | How the check-in code reaches a customer who doesn’t use the app. | By SMS on the visit day, never through staff. | Accept. |
| Q4 | When check-in is allowed, and the limits on wrong codes. | From 60 minutes before the start; 5 wrong tries lock for 15 minutes; 10 disable code check-in. | Accept. |
| Q5 | GPS data: how long it is kept, how precise it is, and who sees it. | Kept 14 to 30 days, about 1 m precision, never accepted automatically. | Accept, and confirm the retention with data-protection counsel. |
| Q6 | Offline check-ins that reach the server after the visit window has closed. | Refused; operations record them by hand. | Accept. |
| Q7 | When the “provider is late” alert fires. | 15 minutes after the start; never an automatic no-show. | Accept. |
| Q8 | What a customer pays when the provider can’t get in (no access). | No fee and no provider share, plus a finance alert. | Decide with D7. A fee with a provider share is common practice. |
| Q9 | Completion photos: for which services, the customer’s consent, and how long they are kept. | Off everywhere; never for childcare or elderly care. | On for cleaning, with consent per visit; delete after 30 days unless there is a complaint. |
| Q10 | What the customer’s “confirm completion” button does. | It changes no status. | Accept. |
| Q11 | Rating rules. | 1 to 5 stars with aspects, within 14 days, once, no edits; providers don’t rate customers. | Accept. |
| Q12 | Anonymity: how many ratings are needed before a provider sees an average. | At least 5, published weekly. | Accept. |
| Q13 | Removing abusive ratings, and whether reviews are public. | No public reviews; the customer isn’t told about moderation. | Accept for launch. |
| Q14 | Which module owns ratings. | Fulfilment. | Accept. This is technical; the agents settle it. |
| Q15 | Showing the customer the provider’s live location while they are on the way. | Not shown. | Not at launch: it adds privacy risk for providers. |
| Q16 | A technical convention for repeat-safe requests. | Defined in this contract. | Accept. This is technical. |
| Q17 | Check-in for a team of providers. | The lead lists the helpers who are present. | Accept. |
| Q18 | How an SOS alert and its location appear for staff. | Handled by the support work (P1.G3). | Accept. |
| Q19 | A gifted visit for someone with no account: no code, no photos, no rating. | GPS or staff check-in only. | Send the check-in code by SMS to the contact number the payer gave, and let the payer rate. |

## Provider assignment (contract C0-C, PR #50)

Assignment is how a provider is chosen for each visit, offered the job, and accepts or declines it. Twenty questions are open. The most important are Q4 (how candidates are ranked), Q7 (what happens to booked work when a provider becomes ineligible) and Q20 (protecting providers’ home locations).

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles may search, hold and assign providers. | Permission codes proposed; no roles yet. | Dispatch agents assign; dispatch leads override. |
| Q2 | The steps of an assignment, including a provider accepting by phone. | As in the contract; staff read out the pay by phone. | Accept. |
| Q3 | Team size and helper skills, and whether a bigger team costs more. | One lead by default; staff add helpers with no price change. | Price larger teams through the price book (D8). |
| Q4 | How candidates are ranked (distance, rating, continuity), and whether declining a job lowers a provider’s rank. | Illustrative weights; declines don’t lower rank. | Accept for launch; tune the weights with the operations lead after a month of data. |
| Q5 | What blocks a provider from a job, as opposed to only flagging them, and the work-hour limits. | Leave, work limits, household blocks and eligibility block; limits per day and per week. | Accept. Set the hour limits with D1. |
| Q6 | How long a provider has to answer a job offer, quiet hours, and what happens on expiry. | Illustrative values; on expiry the job goes back to staff. | 30 minutes to answer, no offers overnight. |
| Q7 | Booked work when a provider becomes ineligible, is suspended or takes leave. | Pending offers are cancelled; accepted work is flagged for staff, never dropped silently. | Accept. It is the safe choice. |
| Q8 | What a provider sees before and after accepting. | Area and time before; full details only near the visit. | Accept. |
| Q9 | Which pay rates apply to a job, and whether the pay shown is a promise. | The pay book in force at the visit start; staff are told if it changes. | The pay shown at acceptance is a promise; any change needs the provider’s consent. |
| Q10 | Checks on a provisional provider proposed with an offer. | Only recommended, unflagged providers. | Accept. |
| Q11 | Travel time between jobs, and extra time that runs into the next job. | One buffer per market; extra time is refused if it doesn’t fit. | 30 minutes in Addis Ababa, set per city. |
| Q12 | How distance and map positions are shown to staff, and search limits. | Zone level only, rounded distances, 60 searches an hour, and every search audited. | Accept. |
| Q13 | When a provider may withdraw from an accepted job, and the consequence. | Any time until the start, with no penalty. | Allowed until 24 hours before; a later withdrawal counts in the provider’s reliability record. |
| Q14 | Whether a rescheduled visit’s provider gets first refusal. | No, but they rank higher. | Accept. |
| Q15 | Assigning one provider to a whole recurring plan at once. | One assignment per visit. | Accept for launch. |
| Q16 | Blocks set by customers or for safety, and who sees why. | One block code; nobody sees the cause here. | Accept. |
| Q17 | Approval requests for assignments that have ended. | Ignored; the request stays pending. | Close them automatically. |
| Q18 | Staffing visits that are unpaid, paused or ended. | Assigned only while the agreement is active; unpaid visits escalate at once. | Accept. |
| Q19 | Who in Admin sees provider pay. | Its own permission. | Dispatch leads and finance only. |
| Q20 | How far a provider’s “search point” sits from their real home, to protect them. | 1 to 2 km away, redrawn at most twice a year. | Accept. |

## Requests and offers (contract A0-C, PR #40)

Booking is the customer’s request, then home-service’s offer (scope, time, price), then acceptance. Twenty-two questions are open. Q6 (how long a customer has to pay) and Q13 (recording which terms they accepted) matter most for launch.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles may view requests, manage them and send offers, and who sees safeguarding answers. | Proposed permission codes. | Operations agents manage requests and offers; only safeguarding staff see safeguarding answers. |
| Q2 | The exact steps a request and an offer move through. | The proposed table in the contract. | Accept. This is mostly technical. |
| Q3 | How an operator creates an account for a phone caller who has none. | Not supported; the caller must already have an account. | Let operators create one with the caller’s phone number, confirmed by a one-time code. |
| Q4 | Whether staff may type in a price by hand for unusual jobs. | No; every price comes from the price book. | Allow it with a second approver, for quote-only services. |
| Q5 | Who confirms price conditions such as “public holiday”. | The operator; holidays come from the market calendar. | Accept. |
| Q6 | How long a customer has to pay after accepting an offer. | 24 hours (illustrative). | Accept 24 hours. |
| Q7 | Response-time targets for staff. | 30 minutes to first response; 2 business hours for a quote (illustrative). | Accept. |
| Q8 | What the customer sees about a provisionally chosen provider before accepting. | Only that one is proposed. | Accept. |
| Q9 | How a recurring plan’s price is shown. | The price of one visit; billing sets the cycle. | Show both the price per visit and the monthly estimate. |
| Q10 | When the invoice number appears. | Only once the invoice is issued (D6). | Accept. |
| Q11 | What happens when the payment deadline passes with payment still pending. | The offer can no longer be paid. | Allow a payment that started before the deadline to finish. |
| Q12 | How a customer signs in from a payment link to accept an offer. | A one-time code by SMS. | Accept. |
| Q13 | Whether the version of the terms the customer accepted is recorded. | Not recorded. | Record it. It is needed if there is ever a dispute. |
| Q14 | A booking for someone with no account (a gift). | The payer is the recipient; the contact is kept for messages. | Accept. Gifts (X0-C) build on this. |
| Q15 | How many offers one request may have. | One, with versions. | Accept. |
| Q16 | Whether the customer may still accept a sent offer while staff draft a revision. | Yes; staff withdraw it if needed. | Accept. |
| Q17 | Checks on a provider proposed with an offer, and when their time is held. | Held when the offer is sent; the previous version’s hold is released. | Accept. |
| Q18 | What staff who can’t see safeguarding answers may do with them. | They can’t record or hide them, and can’t see that they exist. | Accept. It is the safe choice. |
| Q19 | A technical convention for repeat-safe create requests. | None; duplicates are harmless. | Accept. This is technical. |
| Q20 | Matching the offer type to the request type. | They must match. | Accept. |
| Q21 | Whether a safeguarding answer may change the price. | Yes; staff without permission see the amount but not the reason. | Avoid prices that depend on safeguarding answers. |
| Q22 | How much of a phone number is kept in the search audit log. | The last two digits. | Accept. |

## Checkout and payment links (contract D0-C, PR #57)

Checkout is how a customer pays an invoice, in the app or through a payment link sent by staff. You decided Q11 and Q12 on 2026-12-24: after a lost bank dispute the balance is due again, and a customer may pay again while an earlier payment is under review. Ten questions remain open. Q4 (payment methods) and Q5 (fees) need the gateway contracts (Design §19 item 4).

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles may view payments and create payment links. | Proposed permission codes. | Finance views payments; operations agents send links. |
| Q2 | Who may pay through a link, and what it shows. | Anyone holding the link, with no sign-in; no personal data shown. | Accept, but require a one-time code above a set amount. |
| Q3 | How long a payment link lasts, and how many can be open at once. | 72 hours; several per invoice. | 72 hours, one open link per invoice. |
| Q4 | Which payment methods each market offers, and their limits. | Configuration, from the gateway contracts. | telebirr and the main bank wallets first in Ethiopia, once the gateway terms are signed. |
| Q5 | Whether customers pay a fee or surcharge for a method. | No fees. | Accept. Absorb the fees in the price. |
| Q6 | Whether a customer may pay part of an invoice. | No; the whole balance. | Accept. |
| Q7 | What happens when a customer pays twice. | Marked as a duplicate; the team contacts the customer. | Refund duplicates automatically after a finance check. |
| Q8 | How long a started payment stays valid, and what happens if it succeeds after that. | 24 hours; a late success still pays the invoice. | Accept. |
| Q9 | Limits on payment attempts. | 10 per payment, 5 per link, 5 SMS prompts per number per hour. | Accept. |
| Q10 | Phone-number privacy and abuse limits on payment prompts. | At most 2 different numbers per link; only the last two digits kept. | Accept. |
| Q11 | A lost bank dispute (chargeback). | Decided 2026-12-24. Disputes of part-refunded payments are still open. | Treat a part-refunded payment like a full one. |

## Provider records and vetting (contract B0-C, PR #44)

Provider records cover recruitment stages, documents, vetting checks, skills, coverage, leave and availability. Twenty-eight questions are open. Q4 (required checks), Q18 (minimum working age) and Q27 (consent to police and health checks) are legal and safety questions. Until Q27 is answered, vetting documents must not be accepted in production.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles manage recruitment, documents and vetting. | Proposed permission codes. | Recruiters run stages; a vetting officer verifies documents. |
| Q2 | Provider statuses (applicant, active, suspended, offboarded, application closed), and whether leaving is final. | Leaving is final; a returning provider gets a new record. | Accept. |
| Q3 | Whether recruitment stages must be done in order. | Any order; a failed stage doesn’t close the application. | Accept. |
| Q4 | Which checks each risk tier needs before a provider can work. | Standard: interview, skills, identity, references, training. Enhanced: also police clearance and a health check. | Accept, if counsel confirms the health check is lawful (Design §19 item 8). |
| Q5 | Which document types each market accepts. | Identity document, police clearance, health certificate. | Accept. |
| Q6 | What happens when a document expires: warnings and a grace period. | A warning 30 days ahead; no grace period; the provider isn’t suspended automatically. | Accept. Expired checks already make the provider ineligible for new work. |
| Q7 | Certification levels per skill. | Illustrative levels 1 to 3. | See training Q5. |
| Q8 | The list of skills, and which skills each service needs. | Illustrative skills per category. | Set with the operations lead before launch. |
| Q9 | What a provider may change in their own profile. | Languages, zones and home location any time; name and experience only while applying. | Accept. |
| Q10 | Linking a record staff created to the provider’s own app account. | Only with a one-time code after staff confirm the person’s identity. | Accept. It is the safe choice. |
| Q11 | Whether ID document numbers are stored at all. | Optional; providers can enter them but never read them back. | Don’t store them unless the law requires it. |
| Q12 | Who sees a provider’s exact home location. | Only staff, through an audited read. | Accept. |
| Q13 | Leave rules (depends on D1). | Whole days, staff approve, no entitlement. | Decide with D1. |
| Q14 | Availability rules, such as maximum hours and rest. | Not enforced on the availability pattern; assignment checks them. | Accept. Set the limits with D1. |
| Q15 | How long records are kept after a provider leaves. | Illustrative retention per data class; nothing deleted. | Decide with data-protection counsel. |
| Q16 | Provider profile photos. | Customers see them; only staff replace them once the provider is active. | Accept. |
| Q17 | How a provider learns they failed a recruitment stage. | Shown as not completed; staff tell them. | Accept. |
| Q18 | Date of birth and the minimum working age. | Not collected. | Collect it and check the legal minimum age. This needs counsel. |
| Q19 | How names are structured in each market (for example a father’s and grandfather’s name). | A full name plus a first name. | Accept. |
| Q20 | Booked work of a suspended provider. | Handled by assignment (see assignment Q7). | Accept. |
| Q21 | What a search audit keeps. | The last two digits of the phone number, no name. | Accept. |
| Q22 | Electronic identity checks against the national ID (eKYC). | Not supported; manual review only. | Manual at launch; add eKYC if the national ID service allows it. |
| Q23 | Whether referees’ contact details are stored. | Not stored; only the outcome. | Accept. |
| Q24 | Whether providers can download their own documents again. | No. | Accept. |
| Q25 | Who sees whether a vetting check passed or failed (this can reveal health data). | Only staff with the vetting permission. | Accept. |
| Q26 | Booked work when a provider’s check lapses, for example an expired police clearance. | Assignment re-checks the work and flags it (#106). | Accept. |
| Q27 | Consent to processing police clearance and health checks. | No consent is captured, so vetting must not go live. | Capture written consent at application. Counsel writes the text. |
| Q28 | What a provider is told when a document is revoked. | A neutral “needs attention, contact us”, with no reason. | Accept. |

## Customer account (contract W0-C, PR #63)

The customer account covers the profile, saved addresses, notifications and receipts. Twelve questions are open. Q1 (data-protection requests) and Q7 (receipts, part of D6) are the legal ones.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Requests to delete or copy a customer’s data: what is deleted, what must be kept, and how fast. | Requests are recorded and handled by hand; nothing is deleted automatically. | Accept for launch. Set the rules with data-protection counsel. |
| Q2 | What happens to a deleted saved address. | Deleted at once; past bookings keep their own copy. | Accept. |
| Q3 | How precise a saved map pin is. | Stored as given; shown only to the customer. | Accept. |
| Q4 | Consent to marketing messages. | Off until the customer switches it on; every change recorded. | Accept, and record which consent text they saw. |
| Q5 | Which notifications can’t be switched off. | Security by SMS; payment failures and visit cancellations always by SMS; receipts always on. | Accept. |
| Q6 | Default notification settings. | Push on for everything except marketing; SMS for security, payments and visits. | Accept. |
| Q7 | Receipt content, format and numbering (D6). | A payment confirmation with a reference, no tax lines, no PDF. | Decide with D6. |
| Q8 | Receipts to an email address that hasn’t been verified. | No email until verification exists. | Accept. |
| Q9 | Switching market while signed in. | Now settled by the any-market design: the user switches in their profile (P1.Y3). | Closed by design v2.3. |
| Q10 | Default calendar and time display. | Gregorian calendar with local time. | Show both the Ethiopian and Gregorian dates in Ethiopia. |
| Q11 | Which staff may view and change customer accounts, and whether viewing an address is audited. | Proposed permissions; completed copies and deletions are audited. | Audit every staff view of an address. |
| Q12 | What the recipient of a gift sees of the booking. | Everything except the price and the offer. | Accept. |

## Market set-up (contract Y0-C, PR #109)

Market set-up is how a new country is configured in Admin and taken live, with no code change: currency, languages, cities, zones, taxes, payment methods, the Market Pack checklist and the go-live request. Seventeen questions are open. Q2 (how the system knows which account is yours), Q3 (what can’t change once a market is live) and Q6 and Q7 (tax and invoice numbering, part of D6) matter most. The pull request is still under review.

| Q | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q1 | Which staff roles may view, change, publish and approve market settings. | Proposed permission codes. | Super admins set up markets; a finance lead approves money settings. |
| Q2 | How the system recognises the owner’s account for go-live approval, and whether approval needs a fresh second-factor check. | The owner account is named in deployment configuration; a fresh check is planned. | Accept both, and require a fresh second-factor check at every approval. |
| Q3 | Which settings may never change once a market is live, for example its currency. | Not decided. | Currency and market code never change; everything else changes through a new settings version. |
| Q4 | Which changes to a live market need a second approver. | General, tax, invoice numbering, payments and payouts. | Accept. |
| Q5 | How customer prices are rounded in a new market. | No default; it must be set. | Accept. Each market sets its own rounding. |
| Q6 | Taxes per market (part of D6). | Configured per market; nothing assumed. | Decide with the tax advisor for each market. |
| Q7 | Invoice numbering per market (part of D6). | Configured per market. | Decide with D6. |
| Q8 | Which checklist items the system checks automatically, beyond the eight the design lists. | The eight design checks. | Accept for launch. |
| Q9 | How app text appears in a new language without a new app release. | Not decided. | Ship text with each release at first; add downloadable text later. |
| Q10 | Which checklist items may be marked “not applicable”, and what counts as evidence. | Only where allowed; staff record the evidence. | A licence item may be “not applicable” only with counsel’s written note. |
| Q11 | When payments switch to a backup gateway. | Not set; passing gateway fees to customers is refused. | Switch after repeated failures in a short time; set the thresholds with the gateway contracts. |
| Q12 | Whether city and zone changes on a live market take effect at once. | At once. | Accept. |
| Q13 | When customers must accept new terms, and how far ahead new legal documents are published. | Not decided. | Publish 14 days ahead; customers accept at their next booking. |
| Q14 | Suspending, closing or abandoning a market. | Not supported; live is final. | Leave it for later. Add it before a second market launches. |
| Q15 | Go-live details D16 leaves open: whether requests expire, and who may withdraw one. | Any super admin may withdraw; requests don’t expire; approval takes effect at once. | Accept. |
| Q16 | Message senders per market, and an SMS budget. | One sender per channel; no budget. | Accept, and add a monthly SMS budget alert. |
| Q17 | What works in a market before it goes live (staff testing). | Not decided. | Staff may make test bookings and payments with fake gateways; customers can’t sign in. |

## Other open items

A few more questions were raised while the backends were built, outside the contracts above. Most are tracked in issue #72.

| ID | What it means | What the system does today | Recommended |
| --- | --- | --- | --- |
| Q-A1-1 | Which cancellation policy each service variant uses (part of D7). | One policy key per variant. | Settle with D7. |
| Q-A1-2 | What happens when a policy changes between sending an offer and its acceptance. | The offer is refused; staff send a new version. | Accept. |
| Q-A1-3 | Which provider pay book an offer uses. | One illustrative pay book for every service. | Settle with D8. |
| Q-A1-5 | The minimum time between an offer expiring and the first visit. | None (0). | 12 hours, so a provider can be confirmed. |
| Q-A1b-1 | How staff confirm that a caller really is the customer before changing their booking. | Staff log the call; nothing is verified. | Send a one-time code to the customer’s phone for every change made on their behalf. |
| Q-A1b-2 | Whether a customer is told when staff change their request. | Not decided. | Yes: always send a message. |
| Q-A1b-4 | How long staff notes about a customer are kept, and whether they can be erased. | Kept with the record; they can be erased. | Decide with data-protection counsel, together with safeguarding Q13. |
| PR #31 Q4 | Whether only the payer may change an agreement, or the person served as well. | Only the payer. | Accept. The person served can ask the payer or support. |

Already decided by you, and kept here for the record:

- **Automatic-assignment contract (PR #74):** you accepted all the recommended answers.
- **Checkout Q11 and Q12 (PR #57):** decided on 2026-12-24.
- **D16 market go-live:** only the owner approves, never their own request (2026-12-31).
- **Launch scope:** one complete launch, with assignment configurable as manual or automatic.
- **Markets:** any market by configuration.

Pricing, ledger and policy modules also carry smaller placeholders in their pull requests. I’ll add each one here when its feature gets close to release.
