package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.assignment.CandidateQuery;
import com.homeservice.api.assignment.CandidateSort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The candidate search's request body (assignment.yaml AdminCandidateSearch). */
final class CandidateSearchRequests {

	static final int DEFAULT_LIMIT = 20;

	private CandidateSearchRequests() {
	}

	record SearchInput(@NotNull @Valid TargetInput target, @Nullable @Min(500) Integer radiusMeters,
			@Nullable @Size(max = 5) List<String> languageCodes, @Nullable String minimumCertificationLevel,
			@Nullable Boolean onlyUnflagged, @Nullable Boolean includeNotAssignable, @Nullable CandidateSort sort,
			@Nullable @Min(1) @Max(50) Integer limit) {

		CandidateQuery toQuery() {
			List<String> languages = (this.languageCodes != null) ? List.copyOf(this.languageCodes) : List.of();
			if (languages.stream().distinct().count() != languages.size()) {
				throw new InvalidSearchRequestException();
			}
			return new CandidateQuery(this.target.toTarget(), this.radiusMeters, languages,
					this.minimumCertificationLevel, Boolean.TRUE.equals(this.onlyUnflagged),
					!Boolean.FALSE.equals(this.includeNotAssignable),
					(this.sort != null) ? this.sort : CandidateSort.SCORE,
					(this.limit != null) ? this.limit : DEFAULT_LIMIT);
		}

	}

	/** What the candidates are for (AdminCandidateSearchTarget). */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = OccurrenceTargetInput.class, name = "OCCURRENCE"),
			@JsonSubTypes.Type(value = RequestTargetInput.class, name = "REQUEST") })
	sealed interface TargetInput permits OccurrenceTargetInput, RequestTargetInput {

		CandidateQuery.Target toTarget();

	}

	record OccurrenceTargetInput(@NotNull String type, @NotNull UUID occurrenceId, @Nullable UUID slotId)
			implements TargetInput {

		@Override
		public CandidateQuery.Target toTarget() {
			return new CandidateQuery.OccurrenceTarget(this.occurrenceId, this.slotId);
		}

	}

	record RequestTargetInput(@NotNull String type, @NotNull UUID requestId, @NotNull Instant startsAt,
			@NotNull Instant endsAt, @Nullable String skillCode) implements TargetInput {

		@Override
		public CandidateQuery.Target toTarget() {
			return new CandidateQuery.RequestTarget(this.requestId, this.startsAt, this.endsAt, this.skillCode);
		}

	}

}
