package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A candidate search (assignment.yaml AdminCandidateSearch): what the candidates are for, and how to
 * filter and order them. Codes, IDs and numbers only.
 *
 * @param radiusMeters the radius asked for; absent for the market's default
 * @param languageCodes the languages the household needs; empty when none is requested
 * @param minimumCertificationLevel only providers at this level or higher in the slot's skill
 * @param onlyUnflagged leave out candidates with flags
 * @param includeNotAssignable list the providers who fail a mandatory requirement too
 * @param limit the most entries in each list, 1 to 50
 */
public record CandidateQuery(Target target, @Nullable Integer radiusMeters, List<String> languageCodes,
		@Nullable String minimumCertificationLevel, boolean onlyUnflagged, boolean includeNotAssignable,
		CandidateSort sort, int limit) {

	/** The most entries a list holds (assignment.yaml CONFIGURATION, an API limit). */
	public static final int MAX_LIMIT = 50;

	public CandidateQuery {
		Objects.requireNonNull(target, "target");
		languageCodes = List.copyOf(languageCodes);
		Objects.requireNonNull(sort, "sort");
		if (limit < 1 || limit > MAX_LIMIT) {
			throw new IllegalArgumentException("limit is from 1 to " + MAX_LIMIT);
		}
	}

	/** What the candidates are for. */
	public sealed interface Target permits OccurrenceTarget, RequestTarget {

	}

	/** A slot of an occurrence; its LEAD slot when {@code slotId} is absent. */
	public record OccurrenceTarget(UUID occurrenceId, @Nullable UUID slotId) implements Target {

		public OccurrenceTarget {
			Objects.requireNonNull(occurrenceId, "occurrenceId");
		}

	}

	/**
	 * A booking request and the time an offer for it would name (a provisional allocation).
	 * @param skillCode the skill the work is paid for, if staff name one
	 */
	public record RequestTarget(UUID requestId, Instant startsAt, Instant endsAt, @Nullable String skillCode)
			implements Target {

		public RequestTarget {
			Objects.requireNonNull(requestId, "requestId");
			Objects.requireNonNull(startsAt, "startsAt");
			Objects.requireNonNull(endsAt, "endsAt");
		}

	}

}
