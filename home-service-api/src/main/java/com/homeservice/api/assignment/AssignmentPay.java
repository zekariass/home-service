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
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;

/**
 * The pay shown with an assignment (assignment.yaml PAY SHOWN UP FRONT; Design §7.5; Q9): evaluated
 * once, when the assignment is created, with the pay-book version in force then, for the scheduled
 * period as completed work, and stored with that version and its content hash. Staff and the
 * provider see the stored pay; nothing evaluates it again.
 * <p>
 * The ledger's pay rules round every line with the pay book's rounding rule to the currency's
 * precision ({@link PayLine#amount()}); this class rounds nothing more. Before the pay is stored, each
 * line and the total must be in the market's currency and aligned to its exponent
 * ({@link Money#requireAligned}); pay that is not is refused as {@code pay_not_available}, never
 * stored as it is.
 */
@Component
class AssignmentPay {

	/** The line types an offer may show: a commission and a late-cancellation share are not (Q9). */
	private static final Set<PayRuleType> SHOWN = EnumSet.of(PayRuleType.HOURLY_RATE, PayRuleType.SHIFT_RATE,
			PayRuleType.PER_JOB, PayRuleType.HOLIDAY_MULTIPLIER, PayRuleType.ALLOWANCE);

	private final PayRuleService payRules;

	private final MarketSettings markets;

	AssignmentPay(PayRuleService payRules, MarketSettings markets) {
		this.payRules = payRules;
		this.markets = markets;
	}

	/** The evaluated pay and its lines. */
	record Evaluated(Pay pay, List<PayLineRow> lines) {

	}

	/**
	 * Evaluates the pay of an assignment.
	 * @param skill the slot's skill, or the provider's only skill of the category
	 * @throws InvalidAssignmentInputException {@code pay_not_available} when no pay-book version is in
	 * force, none of its rules applies, it cannot be evaluated, its pay would be shown as a
	 * commission or a late-cancellation share, it comes to zero, or a line or the total is not in
	 * the market's currency or not aligned to its exponent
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
		CurrencyDefinition currency = this.markets.current().currency();
		Money total;
		List<PayLineRow> lines;
		try {
			total = stored(result.total(), currency);
			lines = result.lines().stream().map(line -> line(line, currency)).toList();
		}
		catch (ArithmeticException | CurrencyMismatchException ex) {
			throw notAvailable();
		}
		return new Evaluated(new Pay(total, result.holiday(), version.get().ref().toString(),
				version.get().contentHash(), now), lines);
	}

	private static PayLineRow line(PayLine line, CurrencyDefinition currency) {
		Integer minutes = (line.paidTime() != null) ? Math.toIntExact(line.paidTime().toMinutes()) : null;
		return new PayLineRow(line.type().name(), stored(line.amount(), currency), minutes);
	}

	/**
	 * An amount as it may be stored: in the market's currency and aligned to its exponent.
	 * @throws CurrencyMismatchException in another currency
	 * @throws ArithmeticException with more decimal places than the currency has
	 */
	private static Money stored(Money amount, CurrencyDefinition currency) {
		if (!amount.currency().equals(currency.code())) {
			throw new CurrencyMismatchException(currency.code(), amount.currency());
		}
		return amount.requireAligned(currency);
	}

	private static InvalidAssignmentInputException notAvailable() {
		return new InvalidAssignmentInputException("No pay can be shown for this job.", "/providerId",
				"pay_not_available");
	}

}
