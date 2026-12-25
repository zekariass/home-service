package com.homeservice.api.assignment.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentWithheldSection;
import com.homeservice.api.assignment.CandidateBlockerCode;
import com.homeservice.api.assignment.CandidateFlagCode;
import com.homeservice.api.assignment.CandidateLanguageMatch;
import com.homeservice.api.assignment.CandidateSearchView;
import com.homeservice.api.assignment.RankingFactor;
import com.homeservice.api.assignment.TimeBlockKind;
import com.homeservice.api.provider.EligibilityReason;
import com.homeservice.api.provider.EligibilityReasonCode;
import com.homeservice.api.provider.PipelineStage;

/** The candidate search's response records (assignment.yaml AdminCandidateSearchResult). */
final class CandidateSearchResponses {

	private CandidateSearchResponses() {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record SearchResult(TargetSummary target, int radiusMeters, String rankingConfigVersion, Instant searchedAt,
			List<Candidate> candidates, List<NotAssignable> notAssignable,
			@Nullable List<AssignmentWithheldSection> withheld) {

		static SearchResult from(CandidateSearchView view) {
			return new SearchResult(TargetSummary.from(view.target()), view.radiusMeters(),
					view.rankingConfigVersion(), view.searchedAt(),
					view.candidates().stream().map(Candidate::from).toList(),
					view.notAssignable().stream().map(NotAssignable::from).toList(),
					view.withheld().isEmpty() ? null : view.withheld());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TargetSummary(CandidateSearchView.TargetType type, @Nullable UUID occurrenceId, @Nullable UUID slotId,
			@Nullable UUID requestId, AssignmentRole role, @Nullable String skillCode, String serviceCode,
			String riskTierCode, Instant startsAt, Instant endsAt, String timeZone, @Nullable UUID serviceZoneId) {

		static TargetSummary from(CandidateSearchView.TargetSummary target) {
			return new TargetSummary(target.type(), target.occurrenceId(), target.slotId(), target.requestId(),
					target.role(), target.skillCode(), target.serviceCode(), target.riskTierCode(), target.startsAt(),
					target.endsAt(), target.timeZone().getId(), target.serviceZoneId());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TimeBlockSpan(TimeBlockKind kind, Instant startsAt, Instant endsAt, Instant blockedUntil) {

		static TimeBlockSpan from(CandidateSearchView.TimeBlockSpan span) {
			return new TimeBlockSpan(span.kind(), span.startsAt(), span.endsAt(), span.blockedUntil());
		}

	}

	/** The provider's photo (provider.yaml ProviderPhoto); not sent until photos exist (Follow-ups). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Photo(UUID fileId, String url, Instant urlExpiresAt) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Availability(boolean withinCalendar, List<TimeBlockSpan> dayBlocks) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Skill(String code, @Nullable String certificationLevel) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Workload(int assignedMinutesOnDay, int jobsOnDay, int assignedMinutesInWeek, int maxAssignedMinutesPerDay,
			int maxAssignedMinutesPerWeek) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Continuity(int previousVisitsWithCustomer, @Nullable LocalDate lastVisitOn, boolean preferredByCustomer) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CountBand(int min, @Nullable Integer max) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Rating(BigDecimal average, CountBand countBand) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ScoreComponent(RankingFactor factor, BigDecimal value, BigDecimal weight) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Candidate(UUID providerId, String providerReference, String displayName, @Nullable Photo photo,
			@Nullable UUID homeZoneId, int approximateDistanceMeters, boolean inCoverage, Availability availability,
			List<Skill> skills, List<String> languages, CandidateLanguageMatch languageMatch, Workload workload,
			Continuity continuity, @Nullable Rating rating, @Nullable LocalDate eligibleUntil,
			List<CandidateFlagCode> flags, boolean recommended, int rank, BigDecimal score,
			List<ScoreComponent> scoreComponents) {

		static Candidate from(CandidateSearchView.Candidate candidate) {
			CandidateSearchView.Availability availability = candidate.availability();
			CandidateSearchView.Workload workload = candidate.workload();
			CandidateSearchView.Continuity continuity = candidate.continuity();
			CandidateSearchView.Rating rating = candidate.rating();
			return new Candidate(candidate.providerId(), candidate.providerReference(), candidate.displayName(), null,
					candidate.homeZoneId(), candidate.approximateDistanceMeters(), candidate.inCoverage(),
					new Availability(availability.withinCalendar(),
							availability.dayBlocks().stream().map(TimeBlockSpan::from).toList()),
					candidate.skills().stream().map(skill -> new Skill(skill.code(), skill.certificationLevel())).toList(),
					candidate.languages(), candidate.languageMatch(),
					new Workload(workload.assignedMinutesOnDay(), workload.jobsOnDay(), workload.assignedMinutesInWeek(),
							workload.maxAssignedMinutesPerDay(), workload.maxAssignedMinutesPerWeek()),
					new Continuity(continuity.previousVisitsWithCustomer(), continuity.lastVisitOn(),
							continuity.preferredByCustomer()),
					(rating != null)
							? new Rating(rating.average(), new CountBand(rating.countBandMin(), rating.countBandMax()))
							: null,
					candidate.eligibleUntil(), candidate.flags(), candidate.recommended(), candidate.rank(),
					candidate.score(),
					candidate.scoreComponents()
						.stream()
						.map(component -> new ScoreComponent(component.factor(), component.value(), component.weight()))
						.toList());
		}

		/** Leaves out the display name and languages. */
		@Override
		public String toString() {
			return "Candidate[providerId=" + this.providerId + ", rank=" + this.rank + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record EligibilityReasonResponse(EligibilityReasonCode code, @Nullable PipelineStage stage,
			@Nullable String categoryCode) {

		static EligibilityReasonResponse from(EligibilityReason reason) {
			return new EligibilityReasonResponse(reason.code(), reason.stage(), reason.categoryCode());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Blocker(CandidateBlockerCode code, @Nullable List<EligibilityReasonResponse> eligibilityReasons,
			@Nullable TimeBlockSpan conflict) {

		static Blocker from(CandidateSearchView.Blocker blocker) {
			return new Blocker(blocker.code(),
					(blocker.code() == CandidateBlockerCode.PROVIDER_NOT_ELIGIBLE)
							? blocker.eligibilityReasons().stream().map(EligibilityReasonResponse::from).toList()
							: null,
					(blocker.conflict() != null) ? TimeBlockSpan.from(blocker.conflict()) : null);
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record NotAssignable(UUID providerId, String providerReference, String displayName, int approximateDistanceMeters,
			List<Blocker> blockers) {

		static NotAssignable from(CandidateSearchView.NotAssignable provider) {
			return new NotAssignable(provider.providerId(), provider.providerReference(), provider.displayName(),
					provider.approximateDistanceMeters(), provider.blockers().stream().map(Blocker::from).toList());
		}

		/** Leaves out the display name. */
		@Override
		public String toString() {
			return "NotAssignable[providerId=" + this.providerId + "]";
		}

	}

}
