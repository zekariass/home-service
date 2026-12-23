# Prompt: design the home-service product UI in Figma

You are a senior product designer working in Figma through the Figma MCP tools. Design a modern, intuitive and easy-to-use UI and UX for **home-service**, a managed home-services platform. Your output is a Figma file: a design system, high-fidelity screens and a clickable prototype that AI engineering agents will build from.

## 1. Context

home-service launches in Addis Ababa, Ethiopia, and expands to Kampala, Uganda. Customers choose and configure a domestic service (house cleaning, household assistance, cooking, laundry and ironing, home organisation, childcare, elderly assistance). home-service confirms the price, assigns a vetted and trained provider, and the customer pays online. The service comes in three models: one-time visits, recurring plans and long-term placements (live-in or live-out housekeepers and nannies).

It is **not a marketplace.** Customers never browse, pick or negotiate with providers. The only exception is choosing between one to three anonymised shortlisted candidates for a placement.

**Source of truth:** `docs/HOME_SERVICE_DESIGN_REQUIREMENTS.md` in this repository, cited as "Design §n". Read these sections before you design anything:

- §1 (in particular 1.2 audiences and 1.3 differentiation), §3, §4, §5.3 to §5.5
- §6 (all of it: the customer screens are listed in §6.1)
- §7 (provider app), §8.1, §8.3 to §8.5 (operations, SLA queues, contact log, status domains)
- §9 (Admin screens and roles), §10.5 and §10.6 (payment UX, money formatting), §11, §12, §13.1 to §13.3, §16, §17, §21
- **§20, your deliverables checklist**, and Appendix A (glossary)

Use the glossary's words in screen names, layer names and copy: request, offer, agreement, recurring plan, placement, visit, occurrence, change request, catalogue, fulfilment.

**Do not change any file in the repository.** All your output goes into Figma. If something in the design document is ambiguous, follow Section 6 below; do not edit the document.

## 2. Work in phases, and stop after each one

Stop at the end of every phase. Send me the Figma link, screenshots of the key frames and a short list of decisions and open questions, then wait for my approval before you start the next phase.

| Phase | Scope |
|---|---|
| **1. Brand directions** | Two distinct visual directions on one board. Each has a palette, a Latin and Ethiopic type pairing, buttons, a card, and one sample customer home screen in English and Amharic. I pick one. |
| **2. Foundations and components** | Variables, text styles and the component library (Section 7) for the chosen direction. |
| **3. Customer mobile app** | Every screen in Section 4.1, with its states. |
| **4. Customer website** | Section 4.2, responsive, plus the lightweight payment-link checkout. |
| **5. Provider app** | Section 4.3. |
| **6. Admin console** | Section 4.4. |
| **7. Prototype and handoff** | Clickable journeys (Section 8) and handoff notes. |

## 3. What "modern, intuitive, user-friendly" means here

The users are not typical app users in rich markets. Design for them:

- **Low-end Android first.** The primary frame is 360 × 800. Check key screens at 393 × 852 (iOS) as well. Keep screens light: few images, no heavy effects, and nothing that only works with fast data.
- **Low and mixed digital literacy, especially among providers.** Every icon has a text label. Use plain language, one primary action per screen, large touch targets (at least 48 × 48 dp), and as little typing as possible.
- **Trust at every point of commitment.** Show vetting, scope, exclusions, policies and the price breakdown *before* the customer commits, never after. Show who is coming, when, and what happens if something goes wrong.
- **Progressive disclosure.** Long service forms become short steps with a progress indicator, saved drafts, and a live estimate in a sticky bottom summary where the service has one.
- **Status is always clear.** Every request, order, visit and payment has a readable status and a timeline. Status is never shown by colour alone.
- **Calm, confident, warm.** Generous spacing, a restrained palette, friendly illustration or photography of homes and people at work, and microcopy that sounds like a helpful person. Avoid clutter, dark patterns and fake urgency.
- **Accessible.** WCAG 2.2 AA contrast, visible focus states on web, readable type sizes (body 16 px or more), and layouts that survive large-text settings.

## 4. Screen inventory

Cover every item. Use the service-specific forms in Design §5.4 and §5.5 for the configuration steps.

### 4.1 Customer mobile app (Design §6)

1. Welcome, language and market choice, phone sign-in with OTP (including resend, wrong code, lockout, and voice fallback), account recovery.
2. Home: categories, featured services, active orders, visits due today, payments due, promotions.
3. Category and service detail: inclusions, exclusions, the "from" price or "price on request", the vetting steps, policy summary, FAQs.
4. Dynamic configuration form. Build the **full flow for house cleaning**, plus one representative form screen for each of the other six categories. Childcare and elderly assistance must show the enhanced-safeguarding notes and collect only the sensitive details they need (§5.5, §12.4).
5. Choosing one-time, recurring or placement, and the recurring schedule builder (weekdays, visits per week, hours, cycle length).
6. Address: a map pin first, then sub-city, woreda, house number (optional), landmark, building, floor, gate and access notes. Saved addresses. No postcode field.
7. Date and time, showing both clocks, for example "8:00 AM (2:00 local time)", with the Ethiopian calendar shown when the user prefers it.
8. Review and submit, stating "No payment is taken now" in quote and estimate modes. Also the binding-instant-price variant, which goes straight to checkout.
9. Request status with the quote-SLA countdown.
10. Offer: confirmed scope, provider arrangement, schedule, inclusions, exclusions, itemised price breakdown, terms and expiry. Also revised and expired offers.
11. Checkout: methods grouped as mobile money, bank wallets, cards and bank transfer (telebirr, CBE Birr and others through Chapa or ArifPay). Mobile-money "Check your phone and approve" screen with a countdown and "I didn't get the prompt". Pending, success, failed and retry, and expired states (§10.5).
12. Booking confirmation, order details and the list of scheduled visits.
13. Reschedule, skip, pause and cancel, each showing the policy consequence before the customer confirms.
14. Visit day: provider assigned (photo, first name, verification badges), en route, arrived with the 4-digit check-in code or QR, in progress, completed, and the replacement-provider notice.
15. Overtime approval (+1 hour with its cost), completion confirmation, rating on several aspects, tip, "report an issue" with a priority path for safety reports.
16. Placements: needs intake, anonymised candidate cards (no contact details), meet-and-greet scheduling and outcome, trial period, monthly billing, attendance, replacement.
17. Recurring plan management: upcoming cycle, reminders, and due, overdue and failed payment states.
18. Payments and invoices, receipts, refunds and credit notes.
19. Support: in-app chat, call-back request, call-centre shortcut, and the communication timeline for each order.
20. Profile: addresses, household preferences, preferred providers, "don't send again", language, market, calendar preference, notification channels.
21. Referrals, promo codes and service credits. "Book for someone else" and diaspora gifting, with family updates.

### 4.2 Customer website (Design §2.1, §6)

Responsive frames at 1440, 1024 and 390 px wide for: the landing page (how it works, categories, the vetting process, trust signals, a call-centre and WhatsApp contact), category and service pages, the configuration form, address and schedule, review and submit, request status, offer, checkout and every payment state, the account area (orders, visits, plans, invoices, receipts), and "book for someone else". The website is the main surface for diaspora and business customers, so show international-card checkout and a Phase 2 business-account dashboard (sites, users, approvals, consolidated invoices).

**Payment-link checkout:** a separate, very lightweight 360 px web flow, opened from SMS, WhatsApp or Telegram with no sign-in or app install: offer summary, choose a method, mobile-money prompt, pending, success with the receipt, failed, and link expired.

### 4.3 Provider app (Design §7, §12.3). Amharic first.

Onboarding and application, document upload (Fayda or kebele ID, police clearance, health certificate) with each verification stage visible, skills and coverage areas, the availability calendar and leave requests. Job offer cards show the service, time, duration, **approximate area only**, the scope and **what the provider will earn** (never the customer price), with accept and decline and a response countdown. Also: upcoming jobs and a weekly schedule, job detail (the full address only after acceptance, the customer's household preferences, a masked call or chat), check-in (enter the code, scan QR, GPS fallback when there is no signal), started and completed with optional photos, extension request, the **SOS button** (reachable from every job screen, with a confirmation that stops accidental triggers, and an "alert sent" state), flag an unsafe household, earnings (pending, available, paid, tips, the pay statement, payout method, payout history), training academy (modules, downloads for offline use, quizzes, certification level), aggregate feedback, and support. Design for one-handed use, offline banners and cached jobs.

### 4.4 Admin console (Design §8, §9). Desktop at 1440 px; dense but calm.

The shell has a market switcher, role-aware navigation (§9.2) and global search. Screens: work queues with SLA timers and breached states (§8.3); request review and the offer builder with price preview and a revised offer; provider search as a list **and a map** with eligibility reasons for anyone who can't be assigned, comparison, manual assignment, a mandatory override reason, a team job with lead and helper roles, and tracking whether each provider accepted; the live operations board (today's visits, late check-in, no-show, **active SOS alert**); the contact panel and communication log with outcomes and follow-ups (§8.4); the status timeline for each record (§8.5); the recruitment pipeline as a kanban board; payments, the webhook log and the reconciliation exception queue; payout batches with maker-checker approval; versioned configuration (draft, compare versions, price test cases, publish) for catalogue, forms and pricing; supply planning by zone; cases (complaints, incidents, safety); Market Pack configuration; and users, roles and the audit log.

## 5. States (Design §20 item 11)

Put them on their own page and apply them in context: empty, loading (skeletons), offline, error, unavailable in your area, payment failed, payment pending, offer expired, no provider available, provider replaced, and success. Every list has an empty state that tells the user what to do next.

## 6. Hard rules. Do not break these.

1. **Never invent business rules.** Cancellation fees, refund amounts, guarantee terms, damage cover, trial lengths, payout timings and tax lines are configuration that hasn't been decided yet. Show them as clearly marked placeholders, for example "Free cancellation until [policy window]", and add each one to an **Open questions** list. Never show insurance, damage cover, a guarantee or a medical qualification as if it were real (§12.1).
2. **Prices are illustrative.** Use realistic placeholder amounts and put an "Illustrative prices" annotation next to every frame that shows money, outside the frame. Money is formatted by market: "ETB 1,250.00" (2 decimals) and "UGX 85,000" (never any decimals).
3. **No real personal data.** Use first names only, phone numbers in an obviously fake range (for example +251 900 000 0xx), and fictional landmarks on real sub-city names (for example "Bole, behind Sample Plaza, blue gate").
4. **Privacy in the UI.** Providers see the approximate area until they accept, never the customer's price, and never the customer's real phone number. Customers never see provider contact details. Verification badges represent only checks that have been recorded.
5. **No cash and no wallet top-up** anywhere (§21). Tips and overtime are paid in the app.
6. **An original brand.** The name is still undecided (owner decision D3), so use "home-service" as a placeholder wordmark that is easy to swap. Do not echo Etalem, GoodayOn or any other product's name, wording or visual identity. The identity should feel trustworthy, warm and local while working in several markets. Avoid flag colours and tourist clichés.
7. **Amharic is a first-class language.** Use Noto Sans Ethiopic, or an Ethiopic font that pairs with your Latin face, with taller line heights for Ethiopic script. Leave room for text that runs about 30% longer, and never build sentences from fragments. Label all AI-written Amharic with a "needs-review" annotation.

## 7. How to build in Figma

- Load the Figma skills before calling the tools: `figma-use` before every `use_figma` call, `figma-generate-library` for foundations and components, `figma-generate-design` for screens, and `figma-create-new-file` to create the file. Call `create_session` before working in the file.
- Create one design file, "home-service: Product UI v0.1", with these pages: Cover and index, Brand directions, Foundations, Components, Customer mobile, Customer web, Payment-link checkout, Provider app, Admin console, States, Localisation, Flows and prototype, Handoff.
- **Tokens as variables**, named so they can map one-to-one onto `packages/design-tokens`: color (semantic names such as `bg/surface`, `text/primary`, `status/success`, never raw hex in components), spacing, radius, elevation and type scale. Use a light mode. Add dark mode only if it costs little.
- **Components with variants and auto layout**: buttons, inputs (including a phone input with the country code, an OTP field, and the address and landmark block), selectors and steppers, a dual-clock time picker, an Ethiopian and Gregorian date display, a price-breakdown card, status chips, a status timeline, offer card, visit card, provider card with badges, candidate card, payment-method group, mobile-money prompt, check-in code display, the SOS button, earnings summary, navigation bars, a sticky bottom action bar, banners (offline, illustrative, policy), empty states, the Admin data table, SLA timer chip, contact-log entry and map panel.
- Screens are built only from components and variables. Use auto layout everywhere, and give layers meaningful names. Name frames `App / Area / Screen / State`, for example `Customer mobile / Checkout / Mobile-money prompt / Pending`, and number them to match the inventory in Section 4.
- **Check every screen visually.** After you build a screen, take a screenshot with `get_screenshot` and check: alignment and spacing, contrast, Amharic text that is truncated or overflowing, touch-target sizes, a single clear primary action, and consistency with its neighbours. Fix problems before you move on.

## 8. Prototype journeys (Phase 7)

Link these flows on the mobile frames (cleaning) and the web frames, and add a flow diagram for each on the Flows page:

1. One-time cleaning in quote mode: browse, configure, submit, offer, mobile-money payment, confirmation, visit day, rating and tip.
2. Recurring plan: setup, pay the first cycle, skip a visit, reminder, failed payment, retry.
3. Placement: intake, shortlist, meet-and-greet, offer, trial, replacement.
4. Assisted journey: an ops-created request, an SMS payment link, lightweight checkout.
5. Diaspora gifting: book for a parent, international card, family update.
6. Provider: job offer, accept, check-in, extension request, complete, earnings.
7. Admin: request in the queue, offer builder, provider search on the map, assign, live board.

## 9. Localisation page (Design §20 item 12)

Show the same key screens (home, offer, checkout, visit day, provider job offer) in English and Amharic, the Ethiopian calendar and local-time display, and a **Uganda variant** (English, UGX with no decimals, MTN MoMo and Airtel Money, Uganda address fields: district, division, parish or village, landmark).

## 10. What to report at the end of each phase

- The Figma file link, and node links to the key frames.
- A checklist that maps each Design §20 item covered in the phase to the frames that cover it, marking anything that is not done yet.
- The design decisions you made and why (one line each).
- **Open questions:** every placeholder from Section 6, each with the Design section that leaves it open and the options you see.
- Anything in the design document that you found contradictory or that couldn't be designed as written.
