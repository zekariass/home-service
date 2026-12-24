package com.homeservice.api.provider;

import java.util.Optional;

/**
 * The recruitment and vetting stages of Design §7.3, steps 1 to 9, in their order
 * (provider.yaml PipelineStage). {@link #POLICE_CLEARANCE} and {@link #HEALTH_CHECK} are the
 * vetting stages, behind {@code provider.view-vetting-details}. {@link #APPLICATION} and
 * {@link #ACTIVATION} are recorded by the system only.
 */
public enum PipelineStage {

	APPLICATION,

	SCREENING_CALL,

	INTERVIEW_AND_SKILLS_ASSESSMENT,

	IDENTITY_AND_DOCUMENT_VERIFICATION,

	REFERENCE_CHECKS,

	POLICE_CLEARANCE,

	HEALTH_CHECK,

	TRAINING,

	ACTIVATION;

	/** A vetting stage: its records and checks are withheld without the vetting permission (Q25). */
	public boolean isVetting() {
		return this == POLICE_CLEARANCE || this == HEALTH_CHECK;
	}

	/**
	 * Whether a provider at this current stage may be past a vetting stage: this stage is a
	 * vetting stage or comes after one. Without {@code provider.view-vetting-details} such a
	 * {@code currentStage} is withheld, and filtering by it refused, so no vetting outcome can be
	 * inferred from it (Q25): a current stage before {@link #POLICE_CLEARANCE} is the earliest
	 * stage not yet PASSED, which no vetting outcome can change.
	 */
	public boolean revealsVettingProgress() {
		return compareTo(POLICE_CLEARANCE) >= 0;
	}

	/** Whether staff record it ({@code RecordableStage}); the system records the others. */
	public boolean isRecordable() {
		return this != APPLICATION && this != ACTIVATION;
	}

	/** The document kind a PASSED outcome of this stage rests on, for the document stages. */
	public Optional<ProviderDocumentKind> documentKind() {
		return switch (this) {
			case IDENTITY_AND_DOCUMENT_VERIFICATION -> Optional.of(ProviderDocumentKind.IDENTITY_DOCUMENT);
			case POLICE_CLEARANCE -> Optional.of(ProviderDocumentKind.POLICE_CLEARANCE);
			case HEALTH_CHECK -> Optional.of(ProviderDocumentKind.HEALTH_CERTIFICATE);
			default -> Optional.empty();
		};
	}

}
