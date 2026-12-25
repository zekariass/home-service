package com.homeservice.api.assignment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.EligibilityReason;

/**
 * The answer of a candidate search (assignment.yaml AdminCandidateSearchResult): the target as the
 * server resolved it, the radius and ranking version used, the ranked assignable candidates and the
 * providers who fail a mandatory requirement. Never coordinates, phone numbers, documents, vetting
 * outcomes or a single rating.
 *
 * @param radiusMeters the radius used, rounded up to the market's distance step
 * @param rankingConfigVersion the ranking configuration version, for example
 * {@code assignment.ranking/default/1}
 * @param withheld every section left out for the caller, whatever the records hold
 */
public record CandidateSearchView(TargetSummary target, int radiusMeters, String rankingConfigVersion,
		Instant searchedAt, List<Candidate> candidates, List<NotAssignable> notAssignable,
		List<AssignmentWithheldSection> withheld) {

	public CandidateSearchView {
		candidates = List.copyOf(candidates);
		notAssignable = List.copyOf(notAssignable);
		withheld = List.copyOf(withheld);
	}

	/** The kind of target. */
	public enum TargetType {

		OCCURRENCE, REQUEST

	}

	/** The target as the server resolved it. */
	public record TargetSummary(TargetType type, @Nullable UUID occurrenceId, @Nullable UUID slotId,
			@Nullable UUID requestId, AssignmentRole role, @Nullable String skillCode, String serviceCode,
			String riskTierCode, Instant startsAt, Instant endsAt, ZoneId timeZone, @Nullable UUID serviceZoneId) {

	}

	/** Another hold or commitment of the provider: its kind and times only. */
	public record TimeBlockSpan(TimeBlockKind kind, Instant startsAt, Instant endsAt, Instant blockedUntil) {

	}

	/**
	 * @param withinCalendar whether the provider's availability calendar covers the whole time
	 * @param dayBlocks the provider's other holds and commitments on the occurrence's local day
	 */
	public record Availability(boolean withinCalendar, List<TimeBlockSpan> dayBlocks) {

		public Availability {
			dayBlocks = List.copyOf(dayBlocks);
		}

	}

	public record Skill(String code, @Nullable String certificationLevel) {

	}

	/** Assigned minutes from holds and commitments, against the work limits (Q5). */
	public record Workload(int assignedMinutesOnDay, int jobsOnDay, int assignedMinutesInWeek,
			int maxAssignedMinutesPerDay, int maxAssignedMinutesPerWeek) {

	}

	/** @param lastVisitOn the last completed visit for this customer, if any */
	public record Continuity(int previousVisitsWithCustomer, @Nullable LocalDate lastVisitOn,
			boolean preferredByCustomer) {

	}

	/** The published average (one decimal place) and count band; never a single rating. */
	public record Rating(BigDecimal average, int countBandMin, @Nullable Integer countBandMax) {

	}

	/** One score component, rounded to two decimal places, with its weight. */
	public record ScoreComponent(RankingFactor factor, BigDecimal value, BigDecimal weight) {

	}

	/**
	 * An assignable provider.
	 * @param approximateDistanceMeters from the provider's search point, rounded up to the market's
	 * step; never a distance from the home
	 * @param recommended among the best-scored candidates without flags; choosing another is an
	 * override
	 * @param rank the position in this list, from 1
	 */
	public record Candidate(UUID providerId, String providerReference, String displayName, @Nullable UUID homeZoneId,
			int approximateDistanceMeters, boolean inCoverage, Availability availability, List<Skill> skills,
			List<String> languages, CandidateLanguageMatch languageMatch, Workload workload, Continuity continuity,
			@Nullable Rating rating, @Nullable LocalDate eligibleUntil, List<CandidateFlagCode> flags,
			boolean recommended, int rank, BigDecimal score, List<ScoreComponent> scoreComponents) {

		public Candidate {
			skills = List.copyOf(skills);
			languages = List.copyOf(languages);
			flags = List.copyOf(flags);
			scoreComponents = List.copyOf(scoreComponents);
		}

		/** Leaves out the display name and languages. */
		@Override
		public String toString() {
			return "Candidate[providerId=" + this.providerId + ", rank=" + this.rank + ", score=" + this.score
					+ ", flags=" + this.flags + "]";
		}

	}

	/**
	 * A mandatory requirement a provider fails.
	 * @param eligibilityReasons for PROVIDER_NOT_ELIGIBLE, the provider module's reasons, withheld as
	 * provider Q25 says
	 * @param conflict for TIME_CONFLICT, the block in the way
	 */
	public record Blocker(CandidateBlockerCode code, List<EligibilityReason> eligibilityReasons,
			@Nullable TimeBlockSpan conflict) {

		public Blocker {
			eligibilityReasons = List.copyOf(eligibilityReasons);
		}

	}

	/** A provider of the service's category within the radius who fails a mandatory requirement. */
	public record NotAssignable(UUID providerId, String providerReference, String displayName,
			int approximateDistanceMeters, List<Blocker> blockers) {

		public NotAssignable {
			blockers = List.copyOf(blockers);
		}

		/** Leaves out the display name. */
		@Override
		public String toString() {
			return "NotAssignable[providerId=" + this.providerId + ", blockers=" + this.blockers + "]";
		}

	}

}
