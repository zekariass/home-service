package com.homeservice.api.billing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of billing, {@code home-service.billing.*} in {@code application.yaml}. There are no
 * defaults in code: every value is configuration, and the API refuses to start without it.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open questions 1 to 3): the
 * plan cycle, the issue lead time and the payment terms configured today are illustrative. The
 * grace period (48 hours) and the reminder offsets (48 and 24 hours before the due time) are
 * owner-accepted defaults (decided by the owner, 2027-01-01, PR #128 open question 5). The design asks for "configurable reminders before each
 * cycle's payment is due" and a grace period (§6.3), and gives four-week cycles only as an example
 * (§4.1); it sets no values, and none for payment terms or how early a period is invoiced. They
 * are per platform for now; per market or per service once the owner decides them.
 *
 * @param planCycle the length of a recurring plan's billing cycle, in whole days
 * @param issueLeadTime how long before a period starts its invoice is issued (period 0 is issued
 * when billing starts)
 * @param paymentTerms how long after it is issued an invoice is due, at the latest; it is due
 * earlier when the period's first visit or shift starts sooner, and never before it is issued
 * @param gracePeriod how long after its due date an unpaid invoice becomes overdue
 * @param reminderOffsets how long before the due date each payment reminder goes out, for example
 * {@code 72h, 24h}; a reminder whose time has passed when the invoice is issued is not sent
 */
@ConfigurationProperties("home-service.billing")
record BillingProperties(Duration planCycle, Duration issueLeadTime, Duration paymentTerms, Duration gracePeriod,
		List<Duration> reminderOffsets) {

	BillingProperties {
		Objects.requireNonNull(planCycle, "home-service.billing.plan-cycle");
		if (planCycle.toDays() < 1 || planCycle.toDays() > 366 || !planCycle.equals(Duration.ofDays(planCycle.toDays()))) {
			throw new IllegalArgumentException("home-service.billing.plan-cycle must be 1 to 366 whole days");
		}
		notNegative(issueLeadTime, "issue-lead-time");
		notNegative(paymentTerms, "payment-terms");
		notNegative(gracePeriod, "grace-period");
		Objects.requireNonNull(reminderOffsets, "home-service.billing.reminder-offsets");
		List<Duration> sorted = new ArrayList<>(reminderOffsets);
		for (Duration offset : sorted) {
			Objects.requireNonNull(offset, "home-service.billing.reminder-offsets");
			if (!offset.isPositive()) {
				throw new IllegalArgumentException("home-service.billing.reminder-offsets must be positive");
			}
		}
		if (sorted.stream().distinct().count() != sorted.size()) {
			throw new IllegalArgumentException("home-service.billing.reminder-offsets must not repeat");
		}
		// The earliest reminder first, so reminder 1 is always the first one sent.
		sorted.sort(Comparator.reverseOrder());
		reminderOffsets = List.copyOf(sorted);
	}

	/** {@link #planCycle} in days. */
	int planCycleDays() {
		return Math.toIntExact(this.planCycle.toDays());
	}

	private static void notNegative(Duration value, String name) {
		Objects.requireNonNull(value, "home-service.billing." + name);
		if (value.isNegative()) {
			throw new IllegalArgumentException("home-service.billing." + name + " must not be negative");
		}
	}

}
