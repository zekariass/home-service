package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The household part of an agreement's job-details snapshot (Plan P1.SL2): the recipient's first
 * name and the customer's notes, as booking passed them when the agreement was made. It never
 * changes. Read with {@link AgreementService#jobCard} or {@link AgreementService#jobCards}.
 * <p>
 * <b>Personal data</b> (Design §7.2, §12.2). It is kept out of {@link AgreementView} and
 * {@link AgreedServiceView} so that it reaches only code that asks for it. The assignment module
 * reads it only to build {@code MyJobDetails} ({@code customerFirstName}, {@code customerNotes})
 * for an ACCEPTED provider inside the job-details window, never for an offer, and masks anything in
 * the notes that looks like a phone number first (assignment.yaml, CUSTOMER DATA IN OFFERS AND
 * JOBS). Scheduling cannot tell who is asking, so that rule is the caller's, as is recording the
 * read in the AuditLog where the contract requires it (enhanced-safeguarding services, §12.2).
 * Never log it or put it in an event. {@link #toString} leaves the values out.
 * <p>
 * OPEN-QUESTION (P1.SL2, Q4): what a provider may see before accepting is settled by the design
 * only in outline (§7.2, §12.2: the address only once assigned; nothing about first names or
 * notes). Placeholder: assignment's P1.C0-C Q8, the conservative one: first name and notes only in
 * the job's details window, never in an offer.
 *
 * @param agreementId the agreement
 * @param recipientFirstName the first name of the person at home, or {@code null} if booking passed
 * none
 * @param customerNotes the customer's notes for the visit, unmasked, or {@code null} for none
 * @param takenAt when the snapshot was taken: when the agreement was made
 */
public record JobCardView(UUID agreementId, @Nullable String recipientFirstName, @Nullable String customerNotes,
		Instant takenAt) {

	public JobCardView {
		Objects.requireNonNull(agreementId, "agreementId");
		Objects.requireNonNull(takenAt, "takenAt");
	}

	/** Leaves out the first name and the notes, which are personal data. */
	@Override
	public String toString() {
		return "JobCardView[agreementId=" + this.agreementId + ", recipientFirstName="
				+ NewJobDetails.presence(this.recipientFirstName) + ", customerNotes="
				+ NewJobDetails.presence(this.customerNotes) + ", takenAt=" + this.takenAt + "]";
	}

}
