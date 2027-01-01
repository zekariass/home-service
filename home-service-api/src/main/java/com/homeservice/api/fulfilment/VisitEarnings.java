package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.ledger.EarningRefusal;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.shared.statemachine.Actor;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * The providers' earnings of a completed visit (Plan P1.F1: "earnings from completed assignments
 * through the pay rules into the ledger"; Design §7.5, §10.8). When a visit is COMPLETED, every
 * assignment owed pay gets the pay rules' {@link PayOutcome#COMPLETED} result as an earning, through
 * the ledger's published {@link EarningsService}, PENDING until the ledger's dispute window ends.
 * Nothing here holds a rate or a rounding rule: the pay book version each assignment stored decides
 * them ({@link LateCancellationPay#pays}).
 * <p>
 * <b>Check-in verification</b> (fulfilment.yaml Q5, accepted): while the visit's GPS check-in is
 * PENDING_VERIFICATION or REJECTED, the visit's earnings are held by the check-in
 * ({@link #CHECK_IN_REFERENCE}), and verifying it releases them ({@link StaffVisitService#decideCheckIn}).
 * <p>
 * OPEN-QUESTION (fulfilment.yaml Q5): what happens to the earnings of a visit whose check-in is
 * REJECTED. Placeholder: they stay held by the check-in, and staff cannot release that hold; the
 * only way to settle them is a reversal (ledger.yaml REVERSAL).
 * <p>
 * <b>Exactly once.</b> The listener records the event with {@code ProcessedEvents.processOnce}, and
 * each earning has the pay rules' source key, which the ledger records once.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 6): which period
 * an hourly pay rule pays, the scheduled visit or the time worked. Placeholder: the scheduled
 * window, as the assignment priced it, so the earning matches the pay the provider was offered.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open questions 6, 14 and 16):
 * whether helpers who were assigned but not present at check-in are paid, and what happens to pay
 * the pay book cannot work out. Placeholder: every assignment ACCEPTED at completion, or released
 * by it, is paid; an assignment whose pay is zero, has no rule or cannot be worked out is recorded
 * with no earning (fail closed), logged with IDs only and counted on {@link #UNPAID} for finance to
 * settle by hand.
 * <p>
 * <b>One refusal pays the others.</b> The ledger refuses an earning whose source key it recorded
 * with other content, whose net pay after withholding is not positive, or whose amounts are finer
 * than the currency. Each assignment's earning is checked first ({@link EarningsService#refusalOf}):
 * a refused one is recorded as unpaid (outcome {@code LEDGER_<refusal>}), and the visit's other
 * assignments are paid as usual. (A refusal thrown by {@code recordEarning} would mark the whole
 * transaction for rollback, so nobody on the visit would be paid.) Each unpaid assignment is logged
 * and counted once, after the transaction commits.
 * <p>
 * <b>Locks</b> (package documentation): the visit (V), then the ledger's earning rows (L).
 * <b>Market scope.</b> Works in the caller's market (the listener's).
 */
@Component
class VisitEarnings {

	private static final Logger log = LoggerFactory.getLogger(VisitEarnings.class);

	static final Actor SYSTEM = Actor.system("fulfilment-visit-earnings");

	static final String SOURCE = "fulfilment";

	/** The ledger reference type of a visit's earning: the assignment paid. */
	static final String ASSIGNMENT_REFERENCE = "assignment.assignment";

	/** The ledger reference type of the check-in that holds a visit's earnings. */
	static final String CHECK_IN_REFERENCE = "fulfilment.check-in";

	/**
	 * The counter of a completed visit's assignments paid nothing (tag {@code outcome}). Alert on any
	 * increase: each is pay finance must check by hand.
	 */
	static final String UNPAID = "homeservice.fulfilment.visit-earnings.unpaid";

	/** The unpaid outcome of pay the ledger cannot take as an earning (its lines do not add up, for example). */
	static final String INVALID_EARNING = "INVALID_EARNING";

	/** The start of an unpaid outcome the ledger refused, followed by the {@link EarningRefusal}. */
	static final String LEDGER_REFUSED = "LEDGER_";

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final VisitSteps steps;

	private final LateCancellationPay pay;

	private final EarningsService earnings;

	private final ObjectProvider<MeterRegistry> meters;

	VisitEarnings(VisitRepository visits, CheckInRepository checkIns, VisitSteps steps, LateCancellationPay pay,
			EarningsService earnings, ObjectProvider<MeterRegistry> meters) {
		this.visits = visits;
		this.checkIns = checkIns;
		this.steps = steps;
		this.pay = pay;
		this.earnings = earnings;
		this.meters = meters;
	}

	/**
	 * Records the earnings of a COMPLETED visit, and holds them while its check-in is not verified.
	 * @return the number of earnings recorded
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	int record(UUID occurrenceId) {
		Optional<Instant> completedAt = this.visits.findByOccurrenceId(occurrenceId).map(VisitEntity::getCompletedAt);
		if (completedAt.isEmpty()) {
			// IDs only.
			log.warn("Occurrence {} is COMPLETED without a completed visit record: no earnings recorded", occurrenceId);
			return 0;
		}
		// The pay rules are read before any lock, outside the transaction (LateCancellationPay).
		List<LateCancellationPay.Share> pays = this.pay.pays(occurrenceId, completedAt.get(), PayOutcome.COMPLETED);
		// (V) the visit, then the ledger's rows.
		VisitEntity visit = this.steps.lockVisit(occurrenceId);
		int recorded = 0;
		Map<UUID, String> unpaid = new LinkedHashMap<>();
		for (LateCancellationPay.Share share : pays) {
			PayResult result = share.pay();
			if (share.outcome() != LateCancellationPay.Outcome.PAYABLE || result == null) {
				unpaid.put(share.assignmentId(), share.outcome().name());
				continue;
			}
			NewEarning earning;
			try {
				// Not a transactional call: its refusal dooms nothing.
				earning = NewEarning.of(result, share.providerId(),
						LedgerReference.of(ASSIGNMENT_REFERENCE, share.assignmentId()), completedAt.get());
			}
			catch (IllegalArgumentException ex) {
				unpaid.put(share.assignmentId(), INVALID_EARNING);
				continue;
			}
			Optional<EarningRefusal> refusal = this.earnings.refusalOf(earning);
			if (refusal.isPresent()) {
				unpaid.put(share.assignmentId(), LEDGER_REFUSED + refusal.get().name());
				continue;
			}
			this.earnings.recordEarning(earning, SYSTEM, SOURCE);
			recorded++;
		}
		if (!unpaid.isEmpty()) {
			// Once, after the commit: a rolled-back attempt counts nothing, and its redelivery counts.
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

				@Override
				public void afterCommit() {
					unpaid(occurrenceId, unpaid);
				}

			});
		}
		Optional<CheckInEntity> checkIn = this.checkIns.findByVisitId(visit.id());
		if (recorded > 0 && checkIn.isPresent() && checkIn.get().getVerification() != CheckInVerification.VERIFIED) {
			this.earnings.holdForRecord(occurrenceId, checkInReference(checkIn.get().id()), SYSTEM, SOURCE);
		}
		return recorded;
	}

	/** Logs and counts each unpaid assignment: IDs and the outcome only, never an amount or a name. */
	private void unpaid(UUID occurrenceId, Map<UUID, String> unpaid) {
		unpaid.forEach((assignmentId, outcome) -> {
			this.meters.ifAvailable(registry -> registry.counter(UNPAID, "outcome", outcome).increment());
			log.warn("Assignment {} of completed occurrence {} paid nothing: {}", assignmentId, occurrenceId, outcome);
		});
	}

	static LedgerReference checkInReference(UUID checkInId) {
		return LedgerReference.of(CHECK_IN_REFERENCE, checkInId);
	}

}
