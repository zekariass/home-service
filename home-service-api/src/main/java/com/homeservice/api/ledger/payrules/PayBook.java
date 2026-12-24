package com.homeservice.api.ledger.payrules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * A pay book's content as read by {@link PayBookContent}: internal to this package. The format is
 * documented on {@link PayRuleType}.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 4; Design
 * §10.6): there is no market rounding configuration yet, so each pay book states the rounding mode
 * and step of its pay lines as required content, and nothing in code picks a default.
 *
 * @param currency the ISO 4217 code of every amount
 * @param roundingMode how each pay line is rounded
 * @param roundingIncrement the step it is rounded to
 * @param paidTime how elapsed time is rounded for hourly rates, if the pay book has any
 * @param rules the rules in the pay book's order
 */
record PayBook(String currency, RoundingMode roundingMode, BigDecimal roundingIncrement,
		@Nullable PaidTime paidTime, List<Rule> rules) {

	PayBook {
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(roundingMode, "roundingMode");
		Objects.requireNonNull(roundingIncrement, "roundingIncrement");
		rules = List.copyOf(rules);
	}

	/**
	 * How elapsed time is rounded before an hourly rate applies.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 3): whether
	 * paid time counts per minute, per 15 minutes or otherwise, and which way it rounds, depends on
	 * the employment model (decision D1). Each pay book states both as required content; nothing
	 * in code picks a default.
	 *
	 * @param step the unit paid time is a whole number of
	 * @param mode how a part of a step is rounded
	 */
	record PaidTime(Duration step, RoundingMode mode) {

		PaidTime {
			Objects.requireNonNull(step, "step");
			Objects.requireNonNull(mode, "mode");
		}

	}

	/** Which pay a late-cancellation share is a percentage of. */
	enum ShareBasis {

		/** The base pay and the holiday premium. */
		BASE_PAY,

		/** Everything the job would have paid, allowances included. */
		BASE_PAY_AND_ALLOWANCES

	}

	/**
	 * A rule's conditions; {@code null} means "any".
	 *
	 * @param jobTypes the job types it applies to
	 * @param skills the skills it applies to
	 * @param certificationLevels the certification levels it applies to
	 */
	record Conditions(@Nullable Set<String> jobTypes, @Nullable Set<String> skills,
			@Nullable Set<String> certificationLevels) {

		static final Conditions ANY = new Conditions(null, null, null);

		Conditions {
			jobTypes = (jobTypes != null) ? Set.copyOf(jobTypes) : null;
			skills = (skills != null) ? Set.copyOf(skills) : null;
			certificationLevels = (certificationLevels != null) ? Set.copyOf(certificationLevels) : null;
		}

		boolean matches(PayFacts facts) {
			return (this.jobTypes == null || this.jobTypes.contains(facts.jobType()))
					&& (this.skills == null || this.skills.contains(facts.skill()))
					&& (this.certificationLevels == null || (facts.certificationLevel() != null
							&& this.certificationLevels.contains(facts.certificationLevel())));
		}

	}

	/**
	 * One rule.
	 *
	 * @param id its ID, unique in the pay book
	 * @param type its type
	 * @param when its conditions
	 * @param amount the hourly {@code rate}, or the {@code amount} of a shift rate, per-job rate
	 * or allowance
	 * @param factor the {@code percent} of a commission or late-cancellation share, or the
	 * {@code multiplier} of a holiday multiplier
	 * @param basis the {@code basis} of a late-cancellation share
	 */
	record Rule(String id, PayRuleType type, Conditions when, @Nullable BigDecimal amount, @Nullable BigDecimal factor,
			@Nullable ShareBasis basis) {

		Rule {
			Objects.requireNonNull(id, "id");
			Objects.requireNonNull(type, "type");
			Objects.requireNonNull(when, "when");
		}

		BigDecimal requireAmount() {
			return Objects.requireNonNull(this.amount, "amount");
		}

		BigDecimal requireFactor() {
			return Objects.requireNonNull(this.factor, "factor");
		}

	}

}
