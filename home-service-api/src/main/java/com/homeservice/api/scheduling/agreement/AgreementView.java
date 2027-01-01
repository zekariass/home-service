package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.money.Money;

/**
 * An agreement (Design §4.3, §15.7).
 *
 * @param id the agreement's ID
 * @param reference the customer-facing reference, for example {@code PL-7K3M-9QXC}
 * @param kind one-time order, recurring plan or placement
 * @param status where it is in its lifecycle
 * @param offerId the accepted offer it was created from
 * @param offerVersion the accepted version of that offer
 * @param payerCustomerId who pays
 * @param recipientCustomerId who receives the service
 * @param businessAccountId the business account, if any
 * @param policyKey the key its policies are configured under
 * @param timeZone the IANA time zone of the service location
 * @param holidayRule what generation does with a slot on a public holiday
 * @param agreedPrice the agreed price of one occurrence, or of one month for a placement
 * @param policies the policy version of each kind that was in force when it was created; a kind
 * with no policy configured then is absent
 * @param schedule the schedule version in effect now (or, before the first one takes effect, the
 * first)
 * @param nextSchedule the version that takes over later (an applied scope change, after the lock
 * window), if any
 * @param generatedUntil occurrences have been generated for slots starting before this instant
 * @param unpaidHoldFrom a recurring plan's visits from this local date on are on hold because a
 * cycle invoice stayed unpaid past its grace period ({@link AgreementService#setUnpaidHold});
 * {@code null} when nothing is on hold. Not a status: the plan stays in its own status (Design §8.5)
 * @param version the optimistic-lock version
 */
public record AgreementView(UUID id, String reference, AgreementKind kind, AgreementStatus status, UUID offerId,
		int offerVersion, UUID payerCustomerId, UUID recipientCustomerId, @Nullable UUID businessAccountId,
		String policyKey, ZoneId timeZone, HolidayRule holidayRule, Money agreedPrice,
		Map<PolicyKind, PolicyVersion> policies, ScheduleView schedule, @Nullable ScheduleView nextSchedule,
		@Nullable Instant generatedUntil, @Nullable LocalDate unpaidHoldFrom, long version) {

	public AgreementView {
		policies = Map.copyOf(policies);
	}

}
