package com.homeservice.api.ledger.payrules;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * The facts of one unit of an assignment's work that its pay depends on, and nothing else. In
 * particular there is no customer price, discount, promotion, service credit or customer-facing
 * rounding here (Design §10.8): changing what the customer pays cannot change what the provider
 * is paid. {@code PayFactsTests} fails the build if such an input is added.
 *
 * @param assignmentId the assignment being paid
 * @param occurrenceId the occurrence (a visit, or one shift of a placement) this pay is for.
 * Together with the assignment it names the earning ({@link PayResult#sourceKey()}), so each
 * shift of a placement assignment is its own earning. For a one-time visit it is that visit.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 7): whether an
 * earning is recorded per occurrence (as here, the finest grain, which payouts can aggregate per
 * period), per pay period for placements, or per assignment.
 * @param jobType the job's code, for example the service variant's code {@code cleaning.standard},
 * matched by {@code jobTypes} conditions
 * @param skill the provider role or skill the assignment uses, for example {@code cleaner},
 * matched by {@code skills} conditions
 * @param certificationLevel the provider's certification level for that skill (Design §7.5: "a
 * career ladder"), if they have one, matched by {@code certificationLevels} conditions
 * @param start for {@link PayOutcome#COMPLETED}, the start of the worked period; for
 * {@link PayOutcome#LATE_CANCELLED}, the scheduled start
 * @param end the end of the same period, after {@code start}.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 6): which period
 * a completed assignment is paid for (actual check-in to check-out, the scheduled window, or the
 * scheduled window plus approved overtime) is the caller's choice (P1.E1, P1.F1); the pay book
 * pays exactly the period it is given.
 * @param zone the IANA time zone of the service location: the local date of {@code start} in it
 * decides whether the work is on a public holiday
 * @param outcome how the assignment ended
 * @param commissionableAmount only for a pay book whose base rule is a
 * {@link PayRuleType#COMMISSION_PERCENTAGE commission percentage}: the amount the commission is
 * taken from, not negative, in the pay book's currency. No other rule type reads it.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 2; Design
 * §10.8): which amount this is. Design §10.8 says promotions, rounding and customer surcharges
 * must not change provider pay, so it must not be reduced by customer discounts, promotions or
 * service credits. The candidate is the agreed price of the job before customer discounts,
 * promotions, credits and taxes, from the price snapshot (P0.23). Until the owner decides, the
 * caller passes it explicitly and this module never derives it from a price.
 */
public record PayFacts(UUID assignmentId, UUID occurrenceId, String jobType, String skill,
		@Nullable String certificationLevel, Instant start, Instant end, ZoneId zone, PayOutcome outcome,
		@Nullable Money commissionableAmount) {

	private static final Pattern CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,99}");

	public PayFacts {
		Objects.requireNonNull(assignmentId, "assignmentId");
		Objects.requireNonNull(occurrenceId, "occurrenceId");
		code(jobType, "jobType");
		code(skill, "skill");
		if (certificationLevel != null) {
			code(certificationLevel, "certificationLevel");
		}
		Objects.requireNonNull(start, "start");
		Objects.requireNonNull(end, "end");
		Objects.requireNonNull(zone, "zone");
		Objects.requireNonNull(outcome, "outcome");
		if (!end.isAfter(start)) {
			throw new IllegalArgumentException("The end of the work must be after its start: " + start + " to " + end);
		}
		if (commissionableAmount != null && commissionableAmount.isNegative()) {
			throw new IllegalArgumentException("The commissionable amount must not be negative");
		}
	}

	/** Facts without a commissionable amount: every pay book whose base pay is not a commission. */
	public static PayFacts of(UUID assignmentId, UUID occurrenceId, String jobType, String skill,
			@Nullable String certificationLevel, Instant start, Instant end, ZoneId zone, PayOutcome outcome) {
		return new PayFacts(assignmentId, occurrenceId, jobType, skill, certificationLevel, start, end, zone, outcome,
				null);
	}

	/** The same facts with a commissionable amount. */
	public PayFacts withCommissionableAmount(Money amount) {
		return new PayFacts(this.assignmentId, this.occurrenceId, this.jobType, this.skill, this.certificationLevel,
				this.start, this.end, this.zone, this.outcome, Objects.requireNonNull(amount, "amount"));
	}

	/** For logs and messages: IDs, codes and the outcome, never the commissionable amount. */
	@Override
	public String toString() {
		return "PayFacts[assignmentId=" + this.assignmentId + ", occurrenceId=" + this.occurrenceId + ", jobType="
				+ this.jobType + ", skill=" + this.skill + ", certificationLevel=" + this.certificationLevel
				+ ", start=" + this.start + ", end=" + this.end + ", zone=" + this.zone + ", outcome=" + this.outcome
				+ ", commissionableAmount="
				+ ((this.commissionableAmount != null) ? "<" + this.commissionableAmount.currency() + ">" : "none")
				+ "]";
	}

	private static void code(String value, String name) {
		Objects.requireNonNull(value, name);
		if (!CODE.matcher(value).matches()) {
			throw new IllegalArgumentException(
					name + " must be a code of 1 to 100 letters, digits, '.', '-', '_' or ':': " + value);
		}
	}

}
