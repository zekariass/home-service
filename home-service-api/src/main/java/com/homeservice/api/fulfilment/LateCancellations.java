package com.homeservice.api.fulfilment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.billing.BillingRefusedException;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceNumberingNotConfiguredException;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.NewInvoiceLine;
import com.homeservice.api.fulfilment.persistence.LateCancellationQueries;
import com.homeservice.api.fulfilment.persistence.NoAccessReportEntity;
import com.homeservice.api.fulfilment.persistence.NoAccessReportRepository;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.ledger.LedgerIdempotencyConflictException;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.ChangeRequestKind;
import com.homeservice.api.scheduling.agreement.ChangeRequestService;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;
import com.homeservice.api.scheduling.agreement.ChangeRequestView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;
import com.homeservice.api.shared.statemachine.Actor;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * The money of a late cancellation (Plan P1.E1: "A late cancellation produces both the customer fee
 * invoice and the provider's share"; Design §7.5, §10.7; fulfilment.yaml, LATE CANCELLATION, LATE
 * SKIP AND NO ACCESS). When scheduling applies a customer's SKIP or RESCHEDULE, the change request
 * carries what its cancellation or rescheduling policy decided when it was requested (P0.22:
 * evaluated once, never again): the fee ({@link ChargeOutcome#FEE}) and whether the provider is
 * compensated. This class acts on exactly that, and decides nothing itself:
 * <ul>
 * <li>a fee becomes one ADDITIONAL invoice with one {@link InvoiceItem#LATE_CANCELLATION_FEE} line
 * for the occurrence, through billing's published {@link InvoiceService}, issued at once to the
 * agreement's payer;</li>
 * <li>a compensated provider gets the pay rules' late-cancellation share as an earning, through the
 * ledger's published {@link EarningsService}, for every assignment that was ACCEPTED
 * ({@link LateCancellationPay}).</li>
 * </ul>
 * <b>Exactly once.</b> Three layers: the listener records the event with
 * {@code ProcessedEvents.processOnce}; the late-cancellation row (UNIQUE per change request) is
 * inserted first, in the same transaction as the invoice and the earnings (an attempt, see
 * {@link #record}), so a second delivery or a second event for the same request writes nothing; and
 * each earning has the pay rules' source key ({@link PayResult#sourceKey()}), which the ledger
 * records once. A refusal by billing (a market without an invoice number series, for example) or
 * by the ledger is recorded and raised to finance once, not retried; any other failure rolls the
 * attempt back, the row included, and the event is delivered again.
 * <p>
 * <b>No access</b> (decided, D7 and Q8; P1.E1c): a visit staff confirm as NO_ACCESS is settled the
 * same way, once per occurrence ({@link #recordNoAccess}), with a fee from the market's configuration.
 * <p>
 * OPEN-QUESTION (fulfilment.yaml Q8; P1.E1b): whether the provider's share waits for the customer
 * to pay the fee is not settled. Placeholder: the earning is recorded when the change is applied,
 * PENDING with the ledger's hold like any earning, whether or not the fee is ever paid.
 * <p>
 * OPEN-QUESTION (scheduling, Follow-ups): the cancellation of a one-time order ends its agreement
 * and no policy is evaluated for it on main, so it has no fee and no share yet.
 * <p>
 * <b>Market scope.</b> Works in the caller's market (the listener's).
 */
@Component
class LateCancellations {

	private static final Logger log = LoggerFactory.getLogger(LateCancellations.class);

	/** Who issues the fee invoice and records the share. */
	static final Actor SYSTEM = Actor.system("fulfilment-late-cancellation");

	static final String SOURCE = "fulfilment";

	/**
	 * The counter of late-cancellation parts recorded unsettled (tag {@code part}: {@code fee} or
	 * {@code share}). Alert on any increase: each is a refusal finance must settle by hand.
	 */
	static final String UNSETTLED = "homeservice.fulfilment.late-cancellations.unsettled";

	/** The ledger reference type of a share: the occurrence it compensates. */
	static final String OCCURRENCE_REFERENCE = "scheduling.occurrence";

	static final String EARNING_RECORDED = "EARNING_RECORDED";

	static final String LEDGER_REFUSED = "LEDGER_REFUSED";

	/** The kind of a confirmed no-access visit's row (D7). */
	static final String NO_ACCESS = "NO_ACCESS";

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final Set<ChangeRequestKind> KINDS = EnumSet.of(ChangeRequestKind.SKIP,
			ChangeRequestKind.RESCHEDULE);

	private final ChangeRequestService changeRequests;

	private final InvoiceService invoices;

	private final EarningsService earnings;

	private final LateCancellationPay pay;

	private final LateCancellationQueries queries;

	private final CurrencyDefinitions currencies;

	private final ObjectProvider<MeterRegistry> unsettled;

	private final AgreementService agreements;

	private final VisitRepository visits;

	private final NoAccessReportRepository reports;

	private final VisitSettings settings;

	private final Clock clock;

	private final TransactionTemplate attempts;

	LateCancellations(ChangeRequestService changeRequests, InvoiceService invoices, EarningsService earnings,
			LateCancellationPay pay, LateCancellationQueries queries, CurrencyDefinitions currencies,
			ObjectProvider<MeterRegistry> meters, AgreementService agreements, VisitRepository visits,
			NoAccessReportRepository reports, VisitSettings settings, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.agreements = agreements;
		this.visits = visits;
		this.reports = reports;
		this.settings = settings;
		this.changeRequests = changeRequests;
		this.invoices = invoices;
		this.earnings = earnings;
		this.pay = pay;
		this.queries = queries;
		this.currencies = currencies;
		this.unsettled = meters;
		this.clock = clock;
		this.attempts = new TransactionTemplate(transactionManager);
		this.attempts.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * Invoices the fee and records the provider's share of an applied skip or reschedule, unless that
	 * was done for it already or it charges nothing and compensates nobody.
	 * <p>
	 * The work runs in its own transaction, an attempt, which commits the late-cancellation row, the
	 * invoice and the earnings together. When billing refuses the fee or the ledger refuses a share,
	 * the attempt is rolled back whole (a refusal inside billing or the ledger dooms the transaction
	 * it joins), and a new attempt records that refusal instead of asking again: the fee uninvoiced
	 * with its {@code fee_refusal}, the share as LEDGER_REFUSED. Operations are alerted once per
	 * refusal, when it is recorded ({@link #UNSETTLED} and an error log with IDs only); it is never
	 * retried, and the other parts are settled as usual. There are at most one attempt per refusal
	 * plus one.
	 * @return whether anything was recorded now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	boolean record(UUID changeRequestId) {
		ChangeRequestView request = this.changeRequests.get(changeRequestId);
		UUID occurrenceId = request.occurrenceId();
		Instant appliedAt = request.appliedAt();
		if (!KINDS.contains(request.kind()) || request.status() != ChangeRequestStatus.APPLIED || occurrenceId == null
				|| appliedAt == null) {
			return false;
		}
		Optional<Money> fee = fee(request);
		boolean compensated = Boolean.TRUE.equals(request.providerCompensated());
		if (fee.isEmpty() && !compensated) {
			return false;
		}
		Instant decidedAt = (request.decidedAt() != null) ? request.decidedAt() : appliedAt;
		return settle(new Cancellation(request.id(), request.kind().name(), request.agreementId(), occurrenceId, fee,
				compensated, appliedAt, decidedAt));
	}

	/**
	 * Invoices the customer's fee and records the providers' shares of a confirmed no-access visit
	 * (decided, D7 and Q8, docs/DECISION_REGISTER.md: the customer pays for a no-access visit and part
	 * of it goes to the provider), exactly as {@link #record} does for a late skip, once per
	 * occurrence. The fee is {@code noAccessFeePercent} of the agreed price of one visit, rounded to
	 * the currency's minor unit with {@code noAccessFeeRounding}; the shares are the pay rules'
	 * LATE_CANCELLED shares of the assignments owed at the confirmation.
	 * <p>
	 * OPEN-QUESTION (D7): the percentage and the rounding are per-market configuration, ILLUSTRATIVE
	 * until the owner sets them. A placement's agreed price is for a month, not a visit, so a
	 * placement's no-access visit is charged nothing (its providers' shares are still recorded).
	 * @return whether anything was recorded now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	boolean recordNoAccess(UUID occurrenceId) {
		// Fulfilment's own rows first: NO_ACCESS is reached only by staff confirming the lead's report,
		// so without one there is nothing to charge and scheduling is not asked.
		Optional<Instant> confirmedAt = this.visits.findByOccurrenceId(occurrenceId)
			.flatMap(visit -> this.reports.findFirstByVisitIdAndStatusOrderByReportedAtDesc(visit.id(),
					NoAccessReportStatus.CONFIRMED))
			.map(NoAccessReportEntity::getDecidedAt);
		if (confirmedAt.isEmpty()) {
			// IDs only.
			log.warn("Occurrence {} is NO_ACCESS without a confirmed no-access report: nothing charged", occurrenceId);
			return false;
		}
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		if (occurrence.status() != OccurrenceStatus.NO_ACCESS) {
			return false;
		}
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		return settle(new Cancellation(null, NO_ACCESS, agreement.id(), occurrenceId, noAccessFee(agreement), true,
				confirmedAt.get(), confirmedAt.get()));
	}

	/**
	 * Settles one cancellation in attempts. Each attempt runs in its own transaction, which commits the
	 * late-cancellation row, the invoice and the earnings together. When billing refuses the fee or
	 * the ledger refuses a share, the attempt is rolled back whole (a refusal inside billing or the
	 * ledger dooms the transaction it joins), and a new attempt records that refusal instead of asking
	 * again. There are at most one attempt per refusal plus one.
	 */
	private boolean settle(Cancellation cancellation) {
		// The pay rules are read before anything is written, outside any transaction (see
		// LateCancellationPay): a refusal there is recorded, never a rollback of the fee.
		List<LateCancellationPay.Share> shares = cancellation.compensated()
				? this.pay.shares(cancellation.occurrenceId(), cancellation.decidedAt()) : List.of();
		Refusals refusals = Refusals.NONE;
		for (int attempt = 0; attempt <= shares.size() + 1; attempt++) {
			Refusals known = refusals;
			try {
				return Boolean.TRUE.equals(this.attempts.execute(status -> attempt(cancellation, shares, known)));
			}
			catch (FeeRefused ex) {
				refusals = refusals.withFee(ex.reason);
			}
			catch (ShareRefused ex) {
				refusals = refusals.withShare(ex.assignmentId, ex.reason);
			}
		}
		throw new IllegalStateException(
				"Late cancellation " + cancellation.kind() + " of occurrence " + cancellation.occurrenceId() + " did not settle");
	}

	/** One attempt, in its own transaction: the row, the fee's invoice, the shares, and the alert. */
	private boolean attempt(Cancellation cancellation, List<LateCancellationPay.Share> shares, Refusals refusals) {
		UUID occurrenceId = cancellation.occurrenceId();
		Instant appliedAt = cancellation.appliedAt();
		Instant now = this.clock.instant();
		Optional<UUID> recorded = this.queries.insert(cancellation.changeRequestId(), cancellation.agreementId(),
				occurrenceId, cancellation.kind(), cancellation.compensated(), appliedAt, now);
		if (recorded.isEmpty()) {
			return false;
		}
		UUID id = recorded.get();
		Optional<Money> fee = cancellation.fee();
		if (fee.isPresent()) {
			Money charged = fee.get().requireAligned(this.currencies.require(fee.get().currency()));
			if (refusals.fee() != null) {
				this.queries.recordFeeRefused(id, charged, refusals.fee(), now);
			}
			else {
				this.queries.recordInvoice(id, charged, invoice(cancellation.agreementId(), occurrenceId, charged), now);
			}
		}
		for (LateCancellationPay.Share share : shares) {
			PayResult result = share.pay();
			String refusal = refusals.shares().get(share.assignmentId());
			if (share.outcome() != LateCancellationPay.Outcome.PAYABLE || result == null) {
				// IDs and the outcome only: never an amount or a name.
				log.warn("Late-cancellation share of assignment {} on occurrence {} not paid: {}", share.assignmentId(),
						occurrenceId, share.outcome());
				this.queries.insertShare(id, share.assignmentId(), share.providerId(), share.outcome().name(), null,
						null, now);
			}
			else if (refusal != null) {
				this.queries.insertShare(id, share.assignmentId(), share.providerId(), LEDGER_REFUSED, null, refusal,
						now);
			}
			else {
				Money gross = result.total().requireAligned(this.currencies.require(result.total().currency()));
				UUID earningId = earning(share, result, gross, occurrenceId, appliedAt);
				this.queries.insertShare(id, share.assignmentId(), share.providerId(), EARNING_RECORDED, earningId, null,
						now);
			}
		}
		if (refusals.any()) {
			// After the commit only: a rolled-back attempt alerts nobody, a redelivery finds the row.
			Refusals alerted = refusals;
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

				@Override
				public void afterCommit() {
					unsettled(cancellation, alerted);
				}

			});
		}
		return true;
	}

	/**
	 * The no-access fee of one visit of the agreement, if it charges one: the market's percentage of
	 * the agreed price, rounded to the currency's minor unit; none for a placement (see
	 * {@link #recordNoAccess}).
	 */
	private Optional<Money> noAccessFee(AgreementView agreement) {
		if (agreement.kind() == AgreementKind.PLACEMENT) {
			return Optional.empty();
		}
		FulfilmentProperties.Market market = this.settings.current();
		Money price = agreement.agreedPrice();
		Money fee = price.multipliedBy(market.noAccessFeePercent())
			.dividedBy(HUNDRED,
					MoneyRounding.toMinorUnit(this.currencies.require(price.currency()), market.noAccessFeeRounding()));
		return fee.isPositive() ? Optional.of(fee) : Optional.empty();
	}

	/** The fee's invoice, issued; billing's refusal as {@link FeeRefused}. */
	private UUID invoice(UUID agreementId, UUID occurrenceId, Money charged) {
		try {
			InvoiceView draft = this.invoices.createDraft(agreementId,
					List.of(new NewInvoiceLine(InvoiceItem.LATE_CANCELLATION_FEE, 1, charged, occurrenceId, null)), SYSTEM,
					SOURCE);
			return this.invoices.issue(draft.id(), SYSTEM, SOURCE).id();
		}
		catch (InvoiceNumberingNotConfiguredException ex) {
			throw new FeeRefused("INVOICE_NUMBERING_NOT_CONFIGURED");
		}
		catch (BillingRefusedException ex) {
			throw new FeeRefused("BILLING_REFUSED_" + ex.reason().name());
		}
	}

	/** The share's earning; the ledger's refusal as {@link ShareRefused}. */
	private UUID earning(LateCancellationPay.Share share, PayResult result, Money gross, UUID occurrenceId,
			Instant appliedAt) {
		try {
			EarningView earning = this.earnings.recordEarning(
					new NewEarning(result.sourceKey(), share.providerId(),
							LedgerReference.of(OCCURRENCE_REFERENCE, occurrenceId), result.payRuleVersion(), gross,
							appliedAt),
					SYSTEM, SOURCE);
			return earning.id();
		}
		catch (LedgerIdempotencyConflictException ex) {
			throw new ShareRefused(share.assignmentId(), "LEDGER_IDEMPOTENCY_CONFLICT");
		}
		catch (IllegalArgumentException ex) {
			// For example a net pay after the market's withholding that is not positive.
			throw new ShareRefused(share.assignmentId(), "LEDGER_REFUSED_EARNING");
		}
	}

	/**
	 * Alerts operations to a late cancellation recorded with a refusal: finance settles it by hand
	 * (fulfilment.yaml, LATE CANCELLATION). IDs and reasons only, never an amount or a name.
	 */
	private void unsettled(Cancellation cancellation, Refusals refusals) {
		if (refusals.fee() != null) {
			this.unsettled.ifAvailable(meters -> meters.counter(UNSETTLED, "part", "fee").increment());
			log.error("Late cancellation ({}, change request {}) on occurrence {} recorded without its fee invoice: {}",
					cancellation.kind(), cancellation.changeRequestId(), cancellation.occurrenceId(), refusals.fee());
		}
		refusals.shares().forEach((assignmentId, reason) -> {
			this.unsettled.ifAvailable(meters -> meters.counter(UNSETTLED, "part", "share").increment());
			log.error("Late cancellation ({}, change request {}) on occurrence {} recorded without the share of "
					+ "assignment {}: {}", cancellation.kind(), cancellation.changeRequestId(),
					cancellation.occurrenceId(), assignmentId, reason);
		});
	}

	/** The fee the stored evaluation charges, if it charges one. */
	private static Optional<Money> fee(ChangeRequestView request) {
		Money charge = request.charge();
		if (request.chargeOutcome() != ChargeOutcome.FEE || charge == null || !charge.isPositive()) {
			return Optional.empty();
		}
		return Optional.of(charge);
	}

	/**
	 * What is settled: a late skip or reschedule ({@code changeRequestId} set) or a confirmed no-access
	 * visit ({@link #NO_ACCESS}, none), as the row records it.
	 */
	private record Cancellation(@Nullable UUID changeRequestId, String kind, UUID agreementId, UUID occurrenceId,
			Optional<Money> fee, boolean compensated, Instant appliedAt, Instant decidedAt) {
	}

	/** What billing and the ledger refused in earlier attempts, recorded instead of asked again. */
	private record Refusals(@Nullable String fee, Map<UUID, String> shares) {

		static final Refusals NONE = new Refusals(null, Map.of());

		Refusals withFee(String reason) {
			return new Refusals(reason, this.shares);
		}

		Refusals withShare(UUID assignmentId, String reason) {
			Map<UUID, String> more = new HashMap<>(this.shares);
			more.put(assignmentId, reason);
			return new Refusals(this.fee, Map.copyOf(more));
		}

		boolean any() {
			return this.fee != null || !this.shares.isEmpty();
		}

	}

	/** Billing refused the fee: the attempt rolls back and the next records the refusal. */
	private static final class FeeRefused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final String reason;

		FeeRefused(String reason) {
			super(reason, null, false, false);
			this.reason = reason;
		}

	}

	/** The ledger refused a share: the attempt rolls back and the next records the refusal. */
	private static final class ShareRefused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final UUID assignmentId;

		private final String reason;

		ShareRefused(UUID assignmentId, String reason) {
			super(reason, null, false, false);
			this.assignmentId = assignmentId;
			this.reason = reason;
		}

	}

}
