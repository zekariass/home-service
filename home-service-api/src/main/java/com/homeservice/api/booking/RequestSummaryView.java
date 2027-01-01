package com.homeservice.api.booking;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.ServiceModel;

/**
 * A request without its personal data, for the modules that arrange work around it (support.yaml: a
 * meet-and-greet is arranged for a booking request, and its household, service and category are
 * taken from it). IDs and codes only.
 * @param customerId the customer (the payer), also the recipient until P1.A0-C Q14 is settled
 * ({@link Recipient}): the household of support.yaml Q5
 * @param model the commercial model the customer chose, if any
 */
public record RequestSummaryView(UUID id, RequestStatus status, UUID customerId, String serviceCode,
		@Nullable ServiceModel model) {

	public RequestSummaryView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(customerId, "customerId");
		Objects.requireNonNull(serviceCode, "serviceCode");
	}

}
