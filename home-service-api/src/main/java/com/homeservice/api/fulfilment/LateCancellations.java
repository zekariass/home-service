package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.NewInvoiceLine;
import com.homeservice.api.fulfilment.persistence.LateCancellationQueries;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.scheduling.agreement.ChangeRequestKind;
import com.homeservice.api.scheduling.agreement.ChangeRequestService;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;
import com.homeservice.api.scheduling.agreement.ChangeRequestView;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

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
 * inserted first, in the same transaction as the invoice and the earnings, so a second delivery or a
 * second event for the same request writes nothing; and each earning has the pay rules' source key
 * ({@link PayResult#sourceKey()}), which the ledger records once. A failure (for example a market
 * without an invoice number series) rolls the whole transaction back, the row included, and the
 * event is delivered again: no fee is invoiced without its share, nor the reverse.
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

	/** The ledger reference type of a share: the occurrence it compensates. */
	static final String OCCURRENCE_REFERENCE = "scheduling.occurrence";

	private static final Set<ChangeRequestKind> KINDS = EnumSet.of(ChangeRequestKind.SKIP,
			ChangeRequestKind.RESCHEDULE);

	private final ChangeRequestService changeRequests;

	private final InvoiceService invoices;

	private final EarningsService earnings;

	private final LateCancellationPay pay;

	private final LateCancellationQueries queries;

	private final CurrencyDefinitions currencies;

	private final Clock clock;

	LateCancellations(ChangeRequestService changeRequests, InvoiceService invoices, EarningsService earnings,
			LateCancellationPay pay, LateCancellationQueries queries, CurrencyDefinitions currencies, Clock clock) {
		this.changeRequests = changeRequests;
		this.invoices = invoices;
		this.earnings = earnings;
		this.pay = pay;
		this.queries = queries;
		this.currencies = currencies;
		this.clock = clock;
	}

	/**
	 * Invoices the fee and records the provider's share of an applied skip or reschedule, unless that
	 * was done for it already or it charges nothing and compensates nobody.
	 * @return whether anything was recorded now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	boolean record(UUID changeRequestId) {
		ChangeRequestView request = this.changeRequests.get(changeRequestId);
		UUID occurrenceId = request.occurrenceId();
		if (!KINDS.contains(request.kind()) || request.status() != ChangeRequestStatus.APPLIED || occurrenceId == null
				|| request.appliedAt() == null) {
			return false;
		}
		Optional<Money> fee = fee(request);
		boolean compensated = Boolean.TRUE.equals(request.providerCompensated());
		if (fee.isEmpty() && !compensated) {
			return false;
		}
		// The pay rules are read before anything is written, outside this transaction (see
		// LateCancellationPay): a refusal there is recorded, never a rollback of the fee.
		List<LateCancellationPay.Share> shares = compensated ? this.pay.shares(occurrenceId) : List.of();
		Instant now = this.clock.instant();
		Optional<UUID> recorded = this.queries.insert(changeRequestId, request.agreementId(), occurrenceId,
				request.kind().name(), compensated, request.appliedAt(), now);
		if (recorded.isEmpty()) {
			return false;
		}
		UUID id = recorded.get();
		if (fee.isPresent()) {
			Money charged = fee.get().requireAligned(this.currencies.require(fee.get().currency()));
			InvoiceView draft = this.invoices.createDraft(request.agreementId(),
					List.of(new NewInvoiceLine(InvoiceItem.LATE_CANCELLATION_FEE, 1, charged, occurrenceId, null)), SYSTEM,
					SOURCE);
			InvoiceView issued = this.invoices.issue(draft.id(), SYSTEM, SOURCE);
			this.queries.recordInvoice(id, charged, issued.id(), now);
		}
		for (LateCancellationPay.Share share : shares) {
			PayResult result = share.pay();
			if (share.outcome() != LateCancellationPay.Outcome.PAYABLE || result == null) {
				// IDs and the outcome only: never an amount or a name.
				log.warn("Late-cancellation share of assignment {} on occurrence {} not paid: {}", share.assignmentId(),
						occurrenceId, share.outcome());
				this.queries.insertShare(id, share.assignmentId(), share.providerId(), share.outcome().name(), null, now);
				continue;
			}
			Money gross = result.total().requireAligned(this.currencies.require(result.total().currency()));
			EarningView earning = this.earnings.recordEarning(
					new NewEarning(result.sourceKey(), share.providerId(),
							LedgerReference.of(OCCURRENCE_REFERENCE, occurrenceId), result.payRuleVersion(), gross,
							request.appliedAt()),
					SYSTEM, SOURCE);
			this.queries.insertShare(id, share.assignmentId(), share.providerId(), "EARNING_RECORDED", earning.id(), now);
		}
		return true;
	}

	/** The fee the stored evaluation charges, if it charges one. */
	private static Optional<Money> fee(ChangeRequestView request) {
		Money charge = request.charge();
		if (request.chargeOutcome() != ChargeOutcome.FEE || charge == null || !charge.isPositive()) {
			return Optional.empty();
		}
		return Optional.of(charge);
	}

}
