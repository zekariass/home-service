package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A certification level earned through training, and what it rests on (training.yaml
 * CertificationAward). {@code endedBy} is set once the award ended: the staff user who revoked it,
 * or the system for an expiry.
 */
public record CertificationAwardView(UUID id, UUID providerId, String skillCode, String levelCode,
		CertificationAwardStatus status, Instant awardedAt, int pathVersion, List<UUID> completionIds,
		boolean appliedToProviderRecord, @Nullable LocalDate expiresOn, @Nullable Instant endedAt,
		@Nullable TrainingActorView endedBy, @Nullable String endReason) {

	public CertificationAwardView {
		completionIds = List.copyOf(completionIds);
	}

	@Override
	public String toString() {
		return "CertificationAwardView[id=" + this.id + ", status=" + this.status + "]";
	}

}
