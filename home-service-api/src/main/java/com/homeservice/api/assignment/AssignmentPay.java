package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.persistence.AssignmentQueries.Pay;
import com.homeservice.api.assignment.persistence.AssignmentQueries.PayLineRow;
import com.homeservice.api.ledger.payrules.InvalidPayBookException;
import com.homeservice.api.ledger.payrules.NoApplicablePayRuleException;
import com.homeservice.api.ledger.payrules.PayBookVersion;
import com.homeservice.api.ledger.payrules.PayBookVersionNotUsableException;
import com.homeservice.api.ledger.payrules.PayFacts;
import com.homeservice.api.ledger.payrules.PayLine;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.ledger.payrules.PayRuleType;

/**
 * The pay shown with an assignment (assignment.yaml PAY SHOWN UP FRONT; Design §7.5; Q9): evaluated
 * once, when the assignment is created, with the pay-book version in force then, for the scheduled
 * period as completed work, and stored with that version and its content hash. Staff and the
 * provider see the stored pay; nothing evaluates it again.
 */
@Component
class AssignmentPay {

	/** The line types an offer may show: a commission and a late-cancellation share are not (Q9). */
	private static final Set<PayRuleType> SHOWN = EnumSet.of(PayRuleType.HOURLY_RATE, PayRuleType.SHIFT_RATE,
			PayRuleType.PER_JOB, PayRuleType.HOLIDAY_MULTIPLIER, PayRuleType.ALLOWANCE);

	private final PayRuleService payRules;

	AssignmentPay(PayRuleService payRules) {
		this.payRules = payRules;
	}

	/** The evaluated pay and its lines. */
	record Evaluated(Pay pay, List<PayLineRow> lines) {

	}

	/**
	 * Evaluates the pay of an assignment.
	 * @param skill the slot's skill, or the provider's only skill of the category
	 * @throws InvalidAssignmentInputException {@code pay_not_available} when no pay-book version is in
	 * force, none of its rules applies, it cannot be evaluated, its pay would be shown as a
	 * commission or a late-cancellation share, or it comes to zero
	 */
	Evaluated evaluate(String payBookKey, UUID assignmentId, UUID occurrenceId, String jobType, String skill,
			@Nullable String certificationLevel, Instant startsAt, Instant endsAt, ZoneId zone, Instant now) {
		Optional<PayBookVersion> version = this.payRules.activeAt(payBookKey, now);
		if (version.isEmpty()) {
			throw notAvailable();
		}
		PayResult result;
		try {
			result = this.payRules.evaluate(version.get(), PayFacts.of(assignmentId, occurrenceId, jobType, skill,
					certificationLevel, startsAt, endsAt, zone, PayOutcome.COMPLETED));
		}
		catch (NoApplicablePayRuleException | InvalidPayBookException | PayBookVersionNotUsableException
				| IllegalArgumentException ex) {
			// IllegalArgumentException: a commission pay book (no commissionable amount is given) and
			// WorkPeriodTooLongException.
			throw notAvailable();
		}
		// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 14): whether
		// a pay book may produce zero pay is not decided; an offer is not made with zero pay.
		if (result.lines().isEmpty() || result.total().isZero()
				|| result.lines().stream().anyMatch(line -> !SHOWN.contains(line.type()))) {
			throw notAvailable();
		}
		List<PayLineRow> lines = result.lines().stream().map(AssignmentPay::line).toList();
		return new Evaluated(new Pay(result.total(), result.holiday(), version.get().ref().toString(),
				version.get().contentHash(), now), lines);
	}

	private static PayLineRow line(PayLine line) {
		Integer minutes = (line.paidTime() != null) ? Math.toIntExact(line.paidTime().toMinutes()) : null;
		return new PayLineRow(line.type().name(), line.amount(), minutes);
	}

	private static InvalidAssignmentInputException notAvailable() {
		return new InvalidAssignmentInputException("No pay can be shown for this job.", "/providerId",
				"pay_not_available");
	}

}
