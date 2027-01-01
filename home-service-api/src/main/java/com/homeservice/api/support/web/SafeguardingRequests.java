package com.homeservice.api.support.web;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.support.FirstVisitReviewDecision;
import com.homeservice.api.support.FirstVisitReviewMethod;
import com.homeservice.api.support.FirstVisitReviewResult;
import com.homeservice.api.support.MeetAndGreetCancellationReason;
import com.homeservice.api.support.MeetAndGreetMode;
import com.homeservice.api.support.MeetAndGreetResult;
import com.homeservice.api.support.MeetAndGreetRevocationReason;
import com.homeservice.api.support.SafeguardingDecision;

/**
 * The request bodies of support.yaml's safeguarding operations. Limits are the contract's; rules on
 * stored data are the services'. Notes are free text: no {@code toString} shows them.
 */
final class SafeguardingRequests {

	private SafeguardingRequests() {
	}

	/** support.yaml SafeguardingContext: exactly one of the two (the service answers 400 otherwise). */
	record ContextInput(@Nullable UUID requestId, @Nullable UUID agreementId) {
	}

	/** support.yaml MeetAndGreetScheduleInput. */
	record ScheduleInput(@NotNull UUID providerId, @NotNull @Valid ContextInput context, @NotNull MeetAndGreetMode mode,
			@NotNull Instant scheduledStart, @NotNull Instant scheduledEnd,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "ScheduleInput[providerId=" + this.providerId + ", mode=" + this.mode + "]";
		}

	}

	/** support.yaml MeetAndGreetRescheduleInput. */
	record RescheduleInput(@NotNull @Min(0) Long lockVersion, @NotNull MeetAndGreetMode mode,
			@NotNull Instant scheduledStart, @NotNull Instant scheduledEnd,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "RescheduleInput[lockVersion=" + this.lockVersion + ", mode=" + this.mode + "]";
		}

	}

	/** support.yaml MeetAndGreetOutcomeInput. */
	record OutcomeInput(@NotNull @Min(0) Long lockVersion, @NotNull MeetAndGreetResult result, @NotNull Instant heldAt,
			@NotNull MeetAndGreetMode mode, @NotNull UUID conductedBy, @Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "OutcomeInput[lockVersion=" + this.lockVersion + ", result=" + this.result + "]";
		}

	}

	/** support.yaml MeetAndGreetDecisionInput. */
	record DecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull SafeguardingDecision decision,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "DecisionInput[lockVersion=" + this.lockVersion + ", decision=" + this.decision + "]";
		}

	}

	/** support.yaml MeetAndGreetCancellationInput. */
	record CancellationInput(@NotNull @Min(0) Long lockVersion, @NotNull MeetAndGreetCancellationReason reasonCode,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "CancellationInput[lockVersion=" + this.lockVersion + ", reasonCode=" + this.reasonCode + "]";
		}

	}

	/** support.yaml MeetAndGreetRevocationInput. */
	record RevocationInput(@NotNull @Min(0) Long lockVersion, @NotNull MeetAndGreetRevocationReason reasonCode,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "RevocationInput[lockVersion=" + this.lockVersion + ", reasonCode=" + this.reasonCode + "]";
		}

	}

	/** support.yaml FirstVisitReviewFindingInput. */
	record FindingInput(@NotNull @Min(0) Long lockVersion, @NotNull FirstVisitReviewMethod method,
			@NotNull FirstVisitReviewResult result, @NotNull Instant performedAt, @NotNull UUID performedBy,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "FindingInput[lockVersion=" + this.lockVersion + ", method=" + this.method + ", result="
					+ this.result + "]";
		}

	}

	/** support.yaml FirstVisitReviewDecisionInput. */
	record ReviewDecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull FirstVisitReviewDecision decision,
			@Nullable @Size(min = 1, max = 1000) String note) {

		@Override
		public String toString() {
			return "ReviewDecisionInput[lockVersion=" + this.lockVersion + ", decision=" + this.decision + "]";
		}

	}

}
