package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A proposed change of one skill's certification path (training.yaml CertificationPathChange, Q1
 * maker-checker). {@code levels} lists every configured level of the skill, lowest first, as the
 * change would make them. The note and the rejection reason are free text for staff.
 * @param appliedPathVersion the path version the approval made; only for an APPROVED change
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CertificationPathChangeView(UUID id, String skillCode, CertificationPathChangeStatus status,
		int basedOnPathVersion, List<CertificationPathView.Level> levels, @Nullable String note,
		TrainingActorView proposedBy, Instant proposedAt, @Nullable TrainingActorView decidedBy,
		@Nullable Instant decidedAt, @Nullable String rejectionReason, @Nullable Integer appliedPathVersion) {

	public CertificationPathChangeView {
		levels = List.copyOf(levels);
	}

	@Override
	public String toString() {
		return "CertificationPathChangeView[id=" + this.id + ", skillCode=" + this.skillCode + ", status="
				+ this.status + "]";
	}

}
