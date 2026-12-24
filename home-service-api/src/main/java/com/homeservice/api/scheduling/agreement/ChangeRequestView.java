package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * A change request (Design §4.3, §8.5). Which of the kind-specific fields are set depends on the
 * {@link ChangeRequestKind}.
 *
 * @param id the request's ID
 * @param agreementId the agreement
 * @param occurrenceId the occurrence, for a reschedule, skip or extension
 * @param kind what is asked for
 * @param status where it is in its lifecycle
 * @param requestedBy who asked
 * @param requestedAt when
 * @param expiresAt when it expires unless decided
 * @param newStartsAt a reschedule's new start
 * @param newEndsAt a reschedule's new end
 * @param extension an extension's extra time
 * @param pauseStartsOn a pause's first local date
 * @param pauseEndsOn a pause's last local date
 * @param proposedSchedule a scope change's new schedule
 * @param newAgreedPrice a scope change's new agreed price, if it changes the price
 * @param policy the policy version it was evaluated with, if its kind has a policy
 * @param evaluatedAt when the policy was evaluated (when it was requested)
 * @param chargeOutcome whether it costs the customer anything ({@code FREE} or {@code FEE}); a
 * request the policy does not allow is never recorded
 * @param charge what it costs the customer: the policy's fee, or an extension's price
 * @param providerCompensated whether the assigned provider is owed their late-cancellation share
 * (a reschedule or skip)
 * @param replacementOccurrenceId the occurrence an applied reschedule created
 * @param decidedAt when it was approved, declined or expired
 * @param appliedAt when it was applied
 */
public record ChangeRequestView(UUID id, UUID agreementId, @Nullable UUID occurrenceId, ChangeRequestKind kind,
		ChangeRequestStatus status, Actor requestedBy, Instant requestedAt, Instant expiresAt,
		@Nullable Instant newStartsAt, @Nullable Instant newEndsAt, @Nullable Duration extension,
		@Nullable LocalDate pauseStartsOn, @Nullable LocalDate pauseEndsOn, @Nullable ScheduleView proposedSchedule,
		@Nullable Money newAgreedPrice, @Nullable PolicyVersion policy, @Nullable Instant evaluatedAt,
		@Nullable ChargeOutcome chargeOutcome, @Nullable Money charge, @Nullable Boolean providerCompensated,
		@Nullable UUID replacementOccurrenceId, @Nullable Instant decidedAt, @Nullable Instant appliedAt) {

}
