package com.homeservice.api.ledger.payrules;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.homeservice.api.ledger.payrules.PayBook.PaidTime;
import com.homeservice.api.ledger.payrules.PayBook.Rule;
import com.homeservice.api.ledger.payrules.PayBook.ShareBasis;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * The pay evaluation itself: a pure function of a pay book, its version, the assignment's facts
 * and whether the work is on a public holiday. It reads no clock, no database and no customer
 * price. The evaluation order is documented in the package documentation.
 */
final class PayCalculator {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

	private PayCalculator() {
	}

	/**
	 * The pay for one occurrence of an assignment.
	 * @param book the pay book's content
	 * @param version the version it came from, recorded on the result
	 * @param facts the assignment's facts
	 * @param holiday whether the work starts on a public holiday of the market
	 * @param currency the definition of the pay book's currency
	 * @param maxWorkPeriod the longest period one evaluation may pay
	 * @param preview whether the version may not be published
	 * @throws NoApplicablePayRuleException if no base rule, or for a late cancellation no
	 * late-cancellation share, matches
	 * @throws CurrencyMismatchException if a commission rule applies and the commissionable amount
	 * is in another currency
	 * @throws WorkPeriodTooLongException if the period is longer than {@code maxWorkPeriod}
	 */
	static PayResult evaluate(PayBook book, PayBookVersion version, PayFacts facts, boolean holiday,
			CurrencyDefinition currency, Duration maxWorkPeriod, boolean preview) {
		if (!currency.code().equals(book.currency())) {
			throw new IllegalArgumentException("The currency definition is not the pay book's currency");
		}
		Duration period = Duration.between(facts.start(), facts.end());
		if (period.compareTo(maxWorkPeriod) > 0) {
			throw new WorkPeriodTooLongException("The work period of " + period + " is longer than the limit of "
					+ maxWorkPeriod + " for one pay evaluation: " + facts.start() + " to " + facts.end());
		}
		MoneyRounding rounding = MoneyRounding.toIncrement(currency, book.roundingIncrement(), book.roundingMode());
		Evaluation evaluation = new Evaluation(book, version, facts, currency, rounding);

		List<PayLine> basePay = new ArrayList<>();
		PayLine base = evaluation.base();
		basePay.add(base);
		if (holiday) {
			evaluation.holidayPremium(base).ifPresent(basePay::add);
		}
		List<PayLine> allowances = evaluation.allowances();

		List<PayLine> lines = switch (facts.outcome()) {
			case COMPLETED -> {
				List<PayLine> work = new ArrayList<>(basePay);
				work.addAll(allowances);
				yield work;
			}
			case LATE_CANCELLED -> List.of(evaluation.lateCancellationShare(basePay, allowances));
		};
		return new PayResult(facts.assignmentId(), facts.occurrenceId(), version, facts.outcome(),
				facts.start().atZone(facts.zone()).toLocalDate(), holiday, lines,
				evaluation.sum(lines).toCurrencyPrecision(currency), preview);
	}

	/** One evaluation's inputs, with the steps of the evaluation order. */
	private record Evaluation(PayBook book, PayBookVersion version, PayFacts facts, CurrencyDefinition currency,
			MoneyRounding rounding) {

		/** Step 1: the first matching base rule. */
		PayLine base() {
			Rule rule = first(PayRuleType.Stage.BASE)
				.orElseThrow(() -> new NoApplicablePayRuleException("Pay book " + this.version.ref()
						+ " has no base pay rule for job type " + this.facts.jobType() + ", skill " + this.facts.skill()
						+ " and certification level " + this.facts.certificationLevel()));
			return switch (rule.type()) {
				case HOURLY_RATE -> hourly(rule);
				case SHIFT_RATE, PER_JOB -> fixed(rule);
				case COMMISSION_PERCENTAGE -> commission(rule);
				default -> throw new IllegalStateException("Not a base rule: " + rule.type());
			};
		}

		/** Step 2: the base pay times (multiplier - 1), from the first matching holiday multiplier. */
		Optional<PayLine> holidayPremium(PayLine base) {
			return first(PayRuleType.Stage.HOLIDAY).map(rule -> {
				BigDecimal multiplier = rule.requireFactor();
				Money premium = base.amount().multipliedBy(multiplier.subtract(BigDecimal.ONE)).round(this.rounding);
				return new PayLine(rule.id(), rule.type(), premium, null, null, base.amount(), multiplier);
			});
		}

		/** Step 3: every matching allowance, in the pay book's order. */
		List<PayLine> allowances() {
			return this.book.rules()
				.stream()
				.filter(rule -> rule.type() == PayRuleType.ALLOWANCE && rule.when().matches(this.facts))
				.map(this::fixed)
				.toList();
		}

		/**
		 * Step 4, for a late cancellation: the first matching share of the pay the job would have
		 * earned.
		 */
		PayLine lateCancellationShare(List<PayLine> basePay, List<PayLine> allowances) {
			Rule rule = first(PayRuleType.Stage.LATE_CANCELLATION)
				.orElseThrow(() -> new NoApplicablePayRuleException("Pay book " + this.version.ref()
						+ " has no late-cancellation share for job type " + this.facts.jobType() + ", skill "
						+ this.facts.skill() + " and certification level " + this.facts.certificationLevel()));
			Money basis = sum(basePay);
			if (rule.basis() == ShareBasis.BASE_PAY_AND_ALLOWANCES) {
				basis = basis.plus(sum(allowances));
			}
			BigDecimal percent = rule.requireFactor();
			Money share = basis.multipliedBy(percent).dividedBy(HUNDRED, this.rounding);
			return new PayLine(rule.id(), rule.type(), share, null, null, basis, percent);
		}

		private PayLine hourly(Rule rule) {
			PaidTime paidTime = this.book.paidTime();
			if (paidTime == null) {
				throw new InvalidPayBookException(this.version.ref().toString(),
						List.of("/paidTime: is required because the pay book has an HOURLY_RATE rule"));
			}
			Duration paid = paidTime(Duration.between(this.facts.start(), this.facts.end()), paidTime);
			Money rate = Money.of(rule.requireAmount(), this.book.currency());
			Money amount = rate.multipliedBy(paid.toSeconds()).dividedBy(SECONDS_PER_HOUR, this.rounding);
			return new PayLine(rule.id(), rule.type(), amount, rate, paid, null, null);
		}

		private PayLine fixed(Rule rule) {
			Money amount = Money.of(rule.requireAmount(), this.book.currency()).toCurrencyPrecision(this.currency);
			return new PayLine(rule.id(), rule.type(), amount, amount, null, null, null);
		}

		private PayLine commission(Rule rule) {
			Money commissionable = this.facts.commissionableAmount();
			if (commissionable == null) {
				throw new IllegalArgumentException("Pay book " + this.version.ref() + " pays a commission percentage "
						+ "(rule '" + rule.id() + "'), so the facts must include the commissionable amount");
			}
			if (!commissionable.currency().equals(this.book.currency())) {
				throw new CurrencyMismatchException(this.book.currency(), commissionable.currency());
			}
			BigDecimal percent = rule.requireFactor();
			Money pay = commissionable.multipliedBy(HUNDRED.subtract(percent)).dividedBy(HUNDRED, this.rounding);
			return new PayLine(rule.id(), rule.type(), pay, null, null, commissionable, percent);
		}

		private Optional<Rule> first(PayRuleType.Stage stage) {
			return this.book.rules()
				.stream()
				.filter(rule -> rule.type().stage() == stage && rule.when().matches(this.facts))
				.findFirst();
		}

		Money sum(List<PayLine> lines) {
			Money sum = zero();
			for (PayLine line : lines) {
				sum = sum.plus(line.amount());
			}
			return sum;
		}

		Money zero() {
			return Money.zero(this.book.currency()).toCurrencyPrecision(this.currency);
		}

	}

	/**
	 * Elapsed time rounded to a whole number of steps with the pay book's mode, for example 2 h 7
	 * min with a 15-minute step rounding up is 2 h 15 min.
	 */
	static Duration paidTime(Duration elapsed, PaidTime paidTime) {
		BigDecimal elapsedSeconds = BigDecimal.valueOf(elapsed.getSeconds())
			.add(BigDecimal.valueOf(elapsed.getNano(), 9));
		long stepSeconds = paidTime.step().toSeconds();
		long steps = elapsedSeconds.divide(BigDecimal.valueOf(stepSeconds), 0, paidTime.mode()).longValueExact();
		return Duration.ofSeconds(Math.multiplyExact(steps, stepSeconds));
	}

}
