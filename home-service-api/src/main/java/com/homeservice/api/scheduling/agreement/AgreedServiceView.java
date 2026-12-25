package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * What service an agreement is for, as it was when the agreement was made (Plan P1.SL2): part of
 * its job-details snapshot, which never changes. Read with {@link AgreementService#agreedService}
 * or {@link AgreementService#agreedServices}.
 * <p>
 * What the assignment module needs it for (assignment.yaml, MODULE DEPENDENCIES): the service for
 * provider eligibility and the candidate search of an occurrence, the variant for the offer and
 * the pay rule's job type ({@code <serviceCode>.<variantCode>}), and the risk tier for the staff
 * queue and the enhanced-safeguarding rules (Design §8.2, §12.4). Not personal data; the
 * recipient's first name and the customer's notes are kept apart, in {@link JobCardView}, so they
 * reach only code that asks for them.
 * <p>
 * <b>The risk tier is a snapshot</b>, taken from the catalogue ({@code CatalogueService}) when the
 * agreement was made: the tier the agreement was made, and its visits offered, under. Provider
 * eligibility ({@code ProviderEligibilityService.check}, P1.B1) reads the service's current tier
 * itself, so a tier raised later is still enforced on new assignments.
 * OPEN-QUESTION (P1.SL2, Q1): which tier applies to an existing agreement's later visits when the
 * catalogue changes a service's tier is not settled (Design §3.2, §12.4). Placeholder: this
 * snapshot records the tier at creation and never follows the catalogue; eligibility uses the
 * current one.
 *
 * @param agreementId the agreement
 * @param serviceCode the catalogue code of the service
 * @param variantCode the catalogue code of the variant within the service
 * @param riskTierCode the catalogue code of the service's risk tier when the agreement was made,
 * for example {@code standard} or {@code enhanced-safeguarding}
 * @param takenAt when the snapshot was taken: when the agreement was made
 */
public record AgreedServiceView(UUID agreementId, String serviceCode, String variantCode, String riskTierCode,
		Instant takenAt) {

	public AgreedServiceView {
		Objects.requireNonNull(agreementId, "agreementId");
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(variantCode, "variantCode");
		Objects.requireNonNull(riskTierCode, "riskTierCode");
		Objects.requireNonNull(takenAt, "takenAt");
	}

}
