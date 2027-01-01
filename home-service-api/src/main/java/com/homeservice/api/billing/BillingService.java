package com.homeservice.api.billing;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.billing.persistence.BillingScheduleEntity;
import com.homeservice.api.billing.persistence.BillingScheduleRepository;
import com.homeservice.api.billing.persistence.InvoiceEntity;
import com.homeservice.api.billing.persistence.InvoiceRepository;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.AgreementEvent;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementNotFoundException;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.HolidayRule;
import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.scheduling.agreement.ScheduleView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The billing module's published API for billing schedules (Design §4.3, §15.7): an agreement's
 * billing schedule generates its invoices, one per period.
 * <p>
 * <b>Starting billing</b> is the booking module's step after creating the agreement
 * ({@link #startBilling}, Plan P1.A1: "acceptance that creates the agreement and its first
 * invoice"), in the same transaction, so the agreement and its first invoice commit together. It
 * opens the schedule and issues period 0 at once: the one-time order, a plan's first cycle, a
 * placement's first month (Design §10.1: the customer pays when accepting).
 * <ul>
 * <li>One-time order: one invoice with one line for its occurrence at the agreed price, due before
 * the visit; the occurrence is locked as invoiced ({@link LockReason#INVOICED}).</li>
 * <li>Recurring plan: one invoice per cycle of {@code home-service.billing.plan-cycle}, charging the
 * schedule's visits in the cycle at the agreed price per visit ({@code BillingPeriods}), due before
 * the cycle's first visit. The cycle's occurrences already generated are locked as invoiced (Design
 * §15.7), so a plan change does not regenerate them; those beyond the generation horizon are not
 * (follow-up with scheduling). These locks are optimistic: {@link AgreementService#lock} changes
 * versioned occurrences, flushed when the transaction commits, so a schedule change committed
 * meanwhile makes the issue fail with an optimistic-lock conflict and roll back, and the timer or
 * the event that issued it runs it again.</li>
 * <li>Placement: one invoice per month from its start, of the agreed monthly fee, due before the
 * month's first shift.</li>
 * </ul>
 * Each later period is issued by a timer {@code home-service.billing.issue-lead-time} before it
 * starts, until the schedule has no more periods or the agreement ended. A later period is issued
 * only once the agreement is confirmed: while it still awaits its first payment, the schedule waits.
 * When the agreement is confirmed ({@code AWAITING_PAYMENT} to {@code ACTIVE} or {@code TRIAL}, by
 * billing, staff, the system or a gateway alike), billing catches up after that commits
 * ({@code BillingCatchUp}): it issues the periods whose time has come and schedules the next one's
 * timer.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 15): what a first
 * payment confirmed late bills for the periods that came and went while the agreement waited for it
 * is a business rule the design does not settle. The options: bill only from the current period
 * onward; shift the agreement's start (the schedule's anchor) to the confirmation; or refuse a
 * confirmation that comes too late. Built as a placeholder: the catch-up never issues a period that
 * ended before it ran (it is skipped, and its visits are not invoiced or locked); it issues the
 * current period, in full, and the later ones. If the current period has already started, its
 * invoice is due as {@code BillingPeriods.dueAt} says: when it is issued, since its service has
 * started.
 * <p>
 * When the agreement's first invoice is paid, billing confirms the first payment on the agreement
 * (its {@code CONFIRM_PAYMENT}, or {@code START_TRIAL} for a placement), as the agreement's
 * transition table expects ({@code AgreementActivation}).
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 3): changes after a
 * period is invoiced (a skipped or rescheduled visit, a pause, a scope change, a placement ending
 * mid-month) are not reflected in issued invoices; credit notes or additional invoices correct them
 * by the policies (P1.R1). Whether a placement's last month is pro-rated is not decided (built: a
 * whole month).
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 14): what happens
 * to a cancelled agreement's open invoices (void them, credit them, or keep them owed, for example
 * for a late-cancellation fee) is a business rule the design does not settle. Built: the schedule
 * issues nothing more, and invoices already issued stay owed, with their reminders, due date and
 * grace period.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's {@link MarketScope} and never enters one.
 */
@Service
public class BillingService {

	/** Timer action: issue the next period of a billing schedule. */
	static final String ISSUE_PERIOD_ACTION = "billing.schedule.issue";

	/** Timer payload key: the period to issue. */
	static final String PERIOD = "period";

	private static final Actor BILLING = Actor.system("billing-schedule");

	/** Who holds and releases a plan's visits for an unpaid cycle. */
	private static final Actor UNPAID_HOLD = Actor.system("billing-unpaid-hold");

	private final BillingScheduleRepository schedules;

	private final InvoiceRepository invoices;

	private final InvoiceService invoiceService;

	private final AgreementService agreements;

	private final MarketService markets;

	private final BusinessCalendarService calendar;

	private final CurrencyDefinitions currencies;

	private final Timers timers;

	private final BillingProperties properties;

	private final Clock clock;

	private final ApplicationEventPublisher events;

	BillingService(BillingScheduleRepository schedules, InvoiceRepository invoices, InvoiceService invoiceService,
			AgreementService agreements, MarketService markets, BusinessCalendarService calendar,
			CurrencyDefinitions currencies, Timers timers, BillingProperties properties, Clock clock,
			ApplicationEventPublisher events) {
		this.schedules = schedules;
		this.invoices = invoices;
		this.invoiceService = invoiceService;
		this.agreements = agreements;
		this.markets = markets;
		this.calendar = calendar;
		this.currencies = currencies;
		this.timers = timers;
		this.properties = properties;
		this.clock = clock;
		this.events = events;
	}

	/**
	 * Opens the agreement's billing schedule and issues its first invoice. Idempotent per
	 * agreement: for an agreement already billed, its schedule is returned unchanged.
	 * @param source the channel the agreement came from, for example {@code customer-app}
	 * @throws AgreementNotFoundException if the market has no such agreement
	 * @throws BillingRefusedException if the agreement has ended, or its price is not in the
	 * market's currency
	 * @throws InvoiceNumberingNotConfiguredException if the market has no invoice number series
	 */
	@Transactional
	public BillingScheduleView startBilling(UUID agreementId, String source) {
		MarketScope.require();
		Optional<BillingScheduleEntity> existing = this.schedules.findByAgreementId(agreementId);
		if (existing.isPresent()) {
			return BillingViews.schedule(existing.get());
		}
		AgreementView agreement = this.agreements.get(agreementId);
		if (agreement.status().isTerminal()) {
			throw new BillingRefusedException(BillingRefusedException.Reason.AGREEMENT_ENDED,
					"Agreement " + agreementId + " has ended");
		}
		String currency = agreement.agreedPrice().currency();
		if (!currency.equals(this.markets.currentMarket().defaultCurrency().code())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CURRENCY_NOT_MARKET_CURRENCY,
					"The agreement's price is not in the market's currency");
		}
		BillingCadence cadence = BillingCadence.of(agreement.kind());
		BillingScheduleEntity schedule = this.schedules.save(new BillingScheduleEntity(agreement.id(),
				agreement.kind(), agreement.payerCustomerId(), cadence,
				(cadence == BillingCadence.CYCLE) ? this.properties.planCycleDays() : null,
				agreement.schedule().rule().startsOn(), agreement.timeZone(), agreement.agreedPrice(),
				this.currencies.require(currency)));
		issueDuePeriods(schedule, agreement, source, false, null);
		return BillingViews.schedule(schedule);
	}

	/** An agreement's billing schedule, if billing has started. */
	@Transactional(readOnly = true)
	public Optional<BillingScheduleView> findSchedule(UUID agreementId) {
		MarketScope.require();
		return this.schedules.findByAgreementId(agreementId).map(BillingViews::schedule);
	}

	/**
	 * The issue timer of a period fired: issues it, and any later one already due, unless the timer
	 * is stale (the schedule moved on or ended).
	 */
	@Transactional
	void issuePeriod(UUID scheduleId, int period) {
		Optional<BillingScheduleEntity> found = this.schedules.lockById(scheduleId);
		if (found.isEmpty() || found.get().getEndedAt() != null || found.get().getNextPeriod() != period) {
			return;
		}
		BillingScheduleEntity schedule = found.get();
		AgreementView agreement;
		try {
			agreement = this.agreements.get(schedule.getAgreementId());
		}
		catch (AgreementNotFoundException gone) {
			schedule.end(period, now());
			return;
		}
		issueDuePeriods(schedule, agreement, "system", false, null);
	}

	/**
	 * Confirms the agreement's first payment when its first invoice (period 0) is paid. Does nothing
	 * for any other invoice, or for an agreement that is no longer awaiting payment.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 10): built on
	 * the first invoice paid in full; whether a part payment, or a later invoice, may confirm it is
	 * not decided.
	 */
	@Transactional
	void confirmFirstPayment(UUID invoiceId) {
		Optional<InvoiceEntity> invoice = this.invoices.findById(invoiceId);
		if (invoice.isEmpty() || invoice.get().getKind() != InvoiceKind.PERIOD
				|| !Integer.valueOf(0).equals(invoice.get().getPeriodNumber())
				|| invoice.get().getStatus() != InvoiceStatus.PAID) {
			return;
		}
		AgreementView agreement;
		try {
			agreement = this.agreements.get(invoice.get().getAgreementId());
		}
		catch (AgreementNotFoundException gone) {
			return;
		}
		if (agreement.status() != AgreementStatus.AWAITING_PAYMENT) {
			return;
		}
		AgreementEvent event = (agreement.kind() == AgreementKind.PLACEMENT) ? AgreementEvent.START_TRIAL
				: AgreementEvent.CONFIRM_PAYMENT;
		// The later periods follow from the agreement's status change (catchUpAfterConfirmation).
		this.agreements.transition(agreement.id(), event, Actor.system("billing"), "system",
				"invoice " + invoice.get().getNumber() + " paid");
	}

	/**
	 * The agreement was confirmed (its first payment, or a trial started), by whatever path: issues
	 * the later periods whose time has come while it waited, except those that ended before now
	 * (open question 15), and schedules the next one's timer. Idempotent: run again, it issues
	 * nothing more and finds the same timer.
	 */
	@Transactional
	void catchUpAfterConfirmation(UUID agreementId) {
		Optional<BillingScheduleEntity> found = this.schedules.findByAgreementId(agreementId)
			.flatMap(schedule -> this.schedules.lockById(schedule.id()));
		if (found.isEmpty() || found.get().getEndedAt() != null) {
			return;
		}
		AgreementView agreement;
		try {
			agreement = this.agreements.get(agreementId);
		}
		catch (AgreementNotFoundException gone) {
			return;
		}
		if (agreement.status() == AgreementStatus.AWAITING_PAYMENT) {
			return;
		}
		issueDuePeriods(found.get(), agreement, "system", true, null);
	}

	/**
	 * Holds or releases a recurring plan's visits after one of its invoices became overdue or stopped
	 * being overdue (Design §6.3; Plan P1.R1; {@code UnpaidPlanHolds}): the plan's visits are on hold
	 * from the first day of its earliest cycle invoice that is overdue, and not at all when none is
	 * ({@link AgreementService#setUnpaidHold}). Only cycle invoices after the first count: an overdue
	 * additional charge (an extension, a late-cancellation fee) holds nothing, and the first invoice
	 * (period 0) is the first payment, which confirms the agreement ({@link #confirmFirstPayment})
	 * rather than holding its visits. Does nothing for an agreement that is not a recurring plan, or
	 * has no billing schedule.
	 * <p>
	 * Decided from the invoices as they are now, not from the event that caused it, so events handled
	 * in any order, and again, end in the same hold. <b>Lock order</b>: the plan's billing schedule
	 * first (pessimistic write), which serialises every decision for one plan, as the issue timer
	 * ({@link #issuePeriod}) and {@link #catchUpAfterConfirmation} take it first too; then the
	 * invoices are read, as committed by then; then scheduling changes the agreement and its
	 * occurrences under their optimistic versions, like every other scheduling change. If a
	 * concurrent change of the agreement wins, this transaction fails at commit, the listener
	 * ({@code UnpaidPlanHolds}) is retried, and it decides again from the invoices.
	 * <p>
	 * An invoice written off or voided by credit stops holding the plan's visits, like a paid one
	 * (decided by the owner, 2027-01-01, PR #128 open question 3).
	 * <p>
	 * While the plan is on hold, no new cycle is invoiced ({@link #issueDuePeriods}); when the hold
	 * is released, the cycles catch up as after a confirmation: the current one is invoiced, one that
	 * ended meanwhile is not (decided by the owner, 2027-01-01, PR #128 open question 6). The current
	 * cycle is invoiced only for its visits still ahead of the release, at the per-visit price, and
	 * is due by the first of them; with none left, it is not invoiced.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/128): part-cycle catch-up bills
	 * remaining visits at the per-visit price — derived from owner decisions 2 and 6 (2027-01-01).
	 * <p>
	 * Whenever the plan is not on hold afterwards, the paid visits a hold took away are published
	 * for service credit ({@link #creditHeldVisits}), in this transaction; promotions grants the
	 * credit after it commits, taking none of billing's locks.
	 */
	@Transactional
	void holdUnpaidVisits(UUID agreementId) {
		Optional<BillingScheduleEntity> found = this.schedules.findByAgreementId(agreementId)
			.flatMap(schedule -> this.schedules.lockById(schedule.id()));
		if (found.isEmpty() || found.get().getCadence() != BillingCadence.CYCLE) {
			return;
		}
		LocalDate from = this.invoices.findEarliestLaterPeriodStart(agreementId, InvoiceKind.PERIOD,
				InvoiceStatus.OVERDUE);
		AgreementView agreement;
		LocalDate before;
		try {
			before = this.agreements.get(agreementId).unpaidHoldFrom();
			agreement = this.agreements.setUnpaidHold(agreementId, from, UNPAID_HOLD, "system");
		}
		catch (AgreementNotFoundException gone) {
			// Nothing left to hold.
			return;
		}
		if (before != null && agreement.unpaidHoldFrom() == null && found.get().getEndedAt() == null
				&& agreement.status() != AgreementStatus.AWAITING_PAYMENT) {
			// Released: the cycles not invoiced while on hold catch up (the current one is invoiced for
			// the visits it has left, one that ended meanwhile is not).
			issueDuePeriods(found.get(), agreement, "system", true, now());
		}
		creditHeldVisits(found.get(), agreement);
	}

	/**
	 * Service credit for the paid visits a plan's unpaid hold took away (decided by the owner,
	 * 2027-01-01, PR #128 open question 2: "when the hold ends, the customer gets service credit, at
	 * the plan's per-visit price, for each paid visit whose date passed during the hold"; Plan
	 * P1.R1-3). Only once the plan is not on hold. A visit counts when:
	 * <ul>
	 * <li>the hold skipped it and never restored it: it is SKIPPED and still marked held. Once the
	 * plan is not on hold, such a visit can never come back (a release restores every held visit
	 * after the lock window; those left had started or were inside the window);</li>
	 * <li>its cycle invoice (the period invoice whose dates include the visit's local date) is PAID,
	 * not voided or written off, and not still owed (a later payment publishes it then);</li>
	 * <li>and that invoice charged it: it was issued before the hold skipped the visit. An invoice
	 * issued later, at the catch-up after an earlier release, left out the visits that release kept
	 * held, and the dates before it ({@link #issue}), so it paid for none of them.</li>
	 * </ul>
	 * In practice these are the visits of the overdue cycle itself whose time passed while it was
	 * on hold, or that were inside the lock window when it was paid: that invoice was issued before
	 * the hold began and charged every visit of its cycle. A cycle invoiced only after a release
	 * never charged its held visits, and one never invoiced has no paid invoice.
	 * <p>
	 * Published every time this runs with such visits, also again for visits credited before: the
	 * credit's idempotency key is the visit, so each is credited once.
	 */
	private void creditHeldVisits(BillingScheduleEntity schedule, AgreementView agreement) {
		if (agreement.unpaidHoldFrom() != null) {
			return;
		}
		List<InvoiceEntity> paid = this.invoices.findByAgreementIdOrderByCreatedAtAscIdAsc(agreement.id())
			.stream()
			.filter(invoice -> invoice.getKind() == InvoiceKind.PERIOD && invoice.getStatus() == InvoiceStatus.PAID
					&& schedule.id().equals(invoice.getBillingScheduleId()))
			.toList();
		if (paid.isEmpty()) {
			return;
		}
		ZoneId zone = schedule.getTimeZone();
		List<UUID> credited = this.agreements.occurrences(agreement.id())
			.stream()
			.filter(visit -> visit.status() == OccurrenceStatus.SKIPPED && visit.heldUnpaid())
			.filter(visit -> paid.stream().anyMatch(invoice -> charged(invoice, visit, zone)))
			.map(OccurrenceView::id)
			.toList();
		if (!credited.isEmpty()) {
			this.events.publishEvent(new HeldVisitsCreditDue(UuidV7.next(), MarketScope.require(), agreement.id(),
					schedule.getPayerCustomerId(), credited));
		}
	}

	/**
	 * Whether a cycle invoice charged a held visit: the visit's local date is in its period, and it
	 * was issued before the hold skipped the visit.
	 */
	static boolean charged(InvoiceEntity invoice, OccurrenceView visit, ZoneId zone) {
		LocalDate date = visit.startsAt().atZone(zone).toLocalDate();
		LocalDate startsOn = invoice.getPeriodStartsOn();
		LocalDate endsOn = invoice.getPeriodEndsOn();
		Instant issuedAt = invoice.getIssuedAt();
		Instant heldAt = visit.heldUnpaidAt();
		return startsOn != null && endsOn != null && issuedAt != null && heldAt != null && !date.isBefore(startsOn)
				&& date.isBefore(endsOn) && issuedAt.isBefore(heldAt);
	}

	/**
	 * Issues the schedule's next period if its time has come (period 0 always has), and so on until
	 * one lies ahead, which gets an issue timer. Ends the schedule when the agreement has ended or
	 * the schedule rule has no more periods.
	 * @param catchingUp whether the agreement was just confirmed, or its unpaid hold released:
	 * periods that have ended are then skipped, not issued (open question 15)
	 * @param visitsAfter when the unpaid hold was released: a cycle invoices only its visits starting
	 * after it (the visits before it were held, and the customer does not pay for them); otherwise
	 * {@code null}, every visit of the cycle
	 */
	private void issueDuePeriods(BillingScheduleEntity schedule, AgreementView agreement, String source,
			boolean catchingUp, @Nullable Instant visitsAfter) {
		Instant now = now();
		ZoneId zone = schedule.getTimeZone();
		while (true) {
			int number = schedule.getNextPeriod();
			if (agreement.status().isTerminal() || (schedule.getCadence() == BillingCadence.SINGLE && number > 0)) {
				schedule.end(number, now);
				return;
			}
			BillingPeriods.Period period = BillingPeriods.period(schedule.getCadence(), schedule.getAnchorDate(),
					schedule.getCycleDays(), number);
			ScheduleRule rule = ruleFor(agreement, BillingPeriods.startOf(period, zone));
			if (BillingPeriods.afterSchedule(rule, period)) {
				schedule.end(number, now);
				return;
			}
			if (number > 0) {
				Instant issueAt = BillingPeriods.issueAt(period, zone, this.properties.issueLeadTime());
				// Not before the agreement is confirmed: catchUpAfterConfirmation issues it then.
				if (issueAt.isAfter(now) || agreement.status() == AgreementStatus.AWAITING_PAYMENT) {
					waitFor(schedule, number, issueAt);
					return;
				}
				// Decided by the owner, 2027-01-01 (PR #128, open question 6): no new cycle invoice while
				// the plan's visits are on hold for an unpaid cycle; releasing the hold catches up
				// (holdUnpaidVisits), as a confirmation does.
				if (agreement.unpaidHoldFrom() != null) {
					return;
				}
				// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 15):
				// placeholder, a period that ended while the agreement awaited its first payment is
				// not billed.
				if (catchingUp && !BillingPeriods.endOf(period, zone).isAfter(now)) {
					schedule.waitForPeriod(number + 1, now);
					continue;
				}
			}
			issue(schedule, agreement, period, rule, source, visitsAfter);
			schedule.waitForPeriod(number + 1, now);
		}
	}

	/** The next period lies ahead: remember when, and schedule its timer from that stored time. */
	private void waitFor(BillingScheduleEntity schedule, int number, Instant issueAt) {
		schedule.waitForPeriod(number, issueAt);
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(BillingRecords.BILLING_SCHEDULE, schedule.id()), ISSUE_PERIOD_ACTION, issueAt)
			.withPayload(Map.of(PERIOD, Integer.toString(number)))
			.withIdempotencyKey(ISSUE_PERIOD_ACTION + ":" + schedule.id() + ":" + number));
	}

	/**
	 * Issues one period's invoice, unless it already has one or charges nothing.
	 * @param visitsAfter a cycle charges only the visits starting after this, if given
	 */
	private void issue(BillingScheduleEntity schedule, AgreementView agreement, BillingPeriods.Period period,
			ScheduleRule rule, String source, @Nullable Instant visitsAfter) {
		if (this.invoices.findByBillingScheduleIdAndPeriodNumber(schedule.id(), period.number()).isPresent()) {
			return;
		}
		ZoneId zone = schedule.getTimeZone();
		InvoiceEntity.SchedulePeriod invoicedPeriod = new InvoiceEntity.SchedulePeriod(schedule.id(), period.number(),
				period.startsOn(), period.endsOn());
		NewInvoiceLine line;
		Instant serviceStart;
		List<UUID> occurrencesToLock = List.of();
		switch (schedule.getCadence()) {
			case SINGLE -> {
				OccurrenceView occurrence = onlyOccurrence(agreement);
				line = new NewInvoiceLine(InvoiceItem.VISIT, 1, schedule.getUnitPrice(), occurrence.id(), null);
				serviceStart = occurrence.startsAt();
				occurrencesToLock = List.of(occurrence.id());
			}
			case CYCLE -> {
				List<OccurrenceView> generated = this.agreements.occurrences(agreement.id());
				Set<LocalDate> notCharged = new HashSet<>(skippedHolidays(agreement, period));
				// A visit the unpaid hold skipped and did not restore (it started inside the lock window
				// when the hold was released) is not charged: the hold took it away.
				generated.stream()
					.filter(OccurrenceView::heldUnpaid)
					.forEach(occurrence -> notCharged.add(occurrence.startsAt().atZone(zone).toLocalDate()));
				// On release, only the visits ahead: the hold took the others away.
				List<LocalDate> visits = BillingPeriods.slotDates(rule, period, notCharged)
					.stream()
					.filter(date -> visitsAfter == null
							|| BillingPeriods.slotStart(date, rule.startTime(), zone).isAfter(visitsAfter))
					.toList();
				if (visits.isEmpty()) {
					return;
				}
				line = new NewInvoiceLine(InvoiceItem.VISIT, visits.size(), schedule.getUnitPrice(), null, null);
				serviceStart = BillingPeriods.slotStart(visits.getFirst(), rule.startTime(), zone);
				occurrencesToLock = generatedVisits(generated, Set.copyOf(visits), zone);
			}
			case MONTH -> {
				List<LocalDate> shifts = BillingPeriods.slotDates(rule, period, Set.of());
				line = new NewInvoiceLine(InvoiceItem.MONTHLY_FEE, 1, schedule.getUnitPrice(), null, null);
				serviceStart = shifts.isEmpty() ? BillingPeriods.startOf(period, zone)
						: BillingPeriods.slotStart(shifts.getFirst(), rule.startTime(), zone);
			}
			default -> throw new IllegalStateException("Unknown cadence " + schedule.getCadence());
		}
		// The locks first, and issuing (which takes the market's invoice number) last. The locks are
		// optimistic (versioned occurrences, flushed at commit): a concurrent schedule change makes
		// this transaction fail and roll back, and its timer or event runs it again.
		for (UUID occurrenceId : occurrencesToLock) {
			this.agreements.lock(occurrenceId, LockReason.INVOICED);
		}
		InvoiceEntity draft = this.invoiceService.draft(agreement.id(), schedule.getPayerCustomerId(), invoicedPeriod,
				List.of(line), BILLING, source);
		this.invoiceService.issueDraft(draft, serviceStart, BILLING, source);
	}

	/** The open occurrences already generated on the billed dates of a plan's cycle. */
	private static List<UUID> generatedVisits(List<OccurrenceView> generated, Set<LocalDate> billedDates,
			ZoneId zone) {
		return generated.stream()
			.filter(occurrence -> occurrence.status().isOpen())
			.filter(occurrence -> billedDates.contains(occurrence.startsAt().atZone(zone).toLocalDate()))
			.map(OccurrenceView::id)
			.toList();
	}

	/** The schedule version in effect when the period starts. */
	private static ScheduleRule ruleFor(AgreementView agreement, Instant periodStart) {
		ScheduleView next = agreement.nextSchedule();
		if (next != null && next.effectiveFrom() != null && !periodStart.isBefore(next.effectiveFrom())) {
			return next.rule();
		}
		return agreement.schedule().rule();
	}

	/** The one-time order's occurrence: the open one, or the first if none is open. */
	private OccurrenceView onlyOccurrence(AgreementView agreement) {
		List<OccurrenceView> occurrences = this.agreements.occurrences(agreement.id());
		return occurrences.stream()
			.filter(occurrence -> occurrence.status().isOpen())
			.findFirst()
			.orElseGet(() -> occurrences.stream()
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("A one-time order has an occurrence")));
	}

	/** The public holidays in the period, for an agreement that skips them; otherwise none. */
	private Set<LocalDate> skippedHolidays(AgreementView agreement, BillingPeriods.Period period) {
		if (agreement.holidayRule() != HolidayRule.SKIP) {
			return Set.of();
		}
		Set<LocalDate> holidays = new HashSet<>();
		for (int year = period.startsOn().getYear(); year <= period.endsOn().getYear(); year++) {
			holidays.addAll(this.calendar.publicHolidaysIn(year).keySet());
		}
		return holidays;
	}

	private Instant now() {
		return BillingPeriods.micros(this.clock.instant());
	}

}
