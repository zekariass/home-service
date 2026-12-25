package com.homeservice.api.booking;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * A customer's service request (Design §6.2, §15.7). The answers, address, recipient and notes
 * are personal data; {@link #toString} leaves them out.
 *
 * @param id the request's ID
 * @param reference its readable reference, for example {@code RQ-4F7K-2M9X}
 * @param status where it is in its lifecycle
 * @param customerId the customer (the payer): their identity account ID
 * @param createdByStaffId the operator who started it on the customer's behalf, if any
 * @param source how it reached home-service
 * @param serviceCode the service
 * @param variantCode the variant the customer chose, if any
 * @param model the commercial model the customer chose, if any
 * @param form the answers with their form version, if any
 * @param serviceAddress the address values by field key, if given
 * @param zoneId the coverage zone the map pin falls in, once resolved at submission
 * @param preferredSchedule the customer's preferred schedule, if given
 * @param recipient who receives the service, if not the payer
 * @param customerNotes anything else the customer wants operations to know
 * @param clarification the latest clarification question and reply, if any
 * @param submittedAt when it was submitted
 * @param offerExpectedBy while SUBMITTED or UNDER_REVIEW, when the customer can expect the offer
 * (the quote SLA)
 * @param slaKind the SLA target that applies now, if any
 * @param slaDueAt when it is due
 * @param offerId the request's offer, once one was created
 * @param offerSent whether a version of the offer has been sent to the customer
 * @param createdAt when it was created
 * @param updatedAt when it last changed
 * @param lockVersion its optimistic-lock version
 */
public record RequestView(UUID id, String reference, RequestStatus status, UUID customerId,
		@Nullable UUID createdByStaffId, RequestSource source, String serviceCode, @Nullable String variantCode,
		@Nullable ServiceModel model, @Nullable AnswersView form, @Nullable Map<String, String> serviceAddress,
		@Nullable UUID zoneId, @Nullable ScheduleRule preferredSchedule, @Nullable Recipient recipient,
		@Nullable String customerNotes, @Nullable ClarificationView clarification, @Nullable Instant submittedAt,
		@Nullable Instant offerExpectedBy, @Nullable SlaKind slaKind, @Nullable Instant slaDueAt,
		@Nullable UUID offerId, boolean offerSent, Instant createdAt, Instant updatedAt, long lockVersion) {

	@Override
	public String toString() {
		return "RequestView[id=" + this.id + ", reference=" + this.reference + ", status=" + this.status + "]";
	}

}
