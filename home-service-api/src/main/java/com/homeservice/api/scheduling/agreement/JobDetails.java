package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.scheduling.agreement.InvalidJobDetailsException.Reason;
import com.homeservice.api.scheduling.persistence.JobDetailsSnapshot;

/**
 * Takes an agreement's job-details snapshot from what booking passes, and maps it to the published
 * views (Plan P1.SL2). Works in the caller's market scope, inside its transaction.
 */
@Component
class JobDetails {

	private final CatalogueService catalogue;

	JobDetails(CatalogueService catalogue) {
		this.catalogue = catalogue;
	}

	/**
	 * The snapshot of a new agreement's job details, taken at {@code now}: the codes and texts as
	 * given, and the service's risk tier as the current market's catalogue has it now.
	 * @throws InvalidJobDetailsException if the market has no active service with the code, or the
	 * service no active variant with the code
	 */
	JobDetailsSnapshot take(NewJobDetails details, Instant now) {
		ServiceView service;
		try {
			service = this.catalogue.getActiveService(details.serviceCode());
		}
		catch (ServiceNotFoundException ex) {
			throw new InvalidJobDetailsException(Reason.SERVICE_NOT_ACTIVE, details.serviceCode(),
					details.variantCode());
		}
		if (service.variants().stream().noneMatch(variant -> variant.code().equals(details.variantCode()))) {
			throw new InvalidJobDetailsException(Reason.VARIANT_NOT_ACTIVE, details.serviceCode(),
					details.variantCode());
		}
		return new JobDetailsSnapshot(service.code(), details.variantCode(), service.riskTier().code(),
				details.recipientFirstName(), details.customerNotes(), now);
	}

	/**
	 * Whether an agreement's stored snapshot is the one {@code asked} would give: the same service
	 * and variant, and the same first name and notes as exact strings. The risk tier is not
	 * compared: it is the catalogue's, not the caller's. Both absent counts as the same.
	 */
	static boolean same(@Nullable JobDetailsSnapshot stored, @Nullable NewJobDetails asked) {
		if (stored == null || asked == null) {
			return stored == null && asked == null;
		}
		return stored.getServiceCode().equals(asked.serviceCode())
				&& stored.getVariantCode().equals(asked.variantCode())
				&& Objects.equals(stored.getRecipientFirstName(), asked.recipientFirstName())
				&& Objects.equals(stored.getCustomerNotes(), asked.customerNotes());
	}

	static AgreedServiceView agreedService(UUID agreementId, JobDetailsSnapshot snapshot) {
		return new AgreedServiceView(agreementId, snapshot.getServiceCode(), snapshot.getVariantCode(),
				snapshot.getRiskTierCode(), snapshot.getTakenAt());
	}

	static JobCardView jobCard(UUID agreementId, JobDetailsSnapshot snapshot) {
		return new JobCardView(agreementId, snapshot.getRecipientFirstName(), snapshot.getCustomerNotes(),
				snapshot.getTakenAt());
	}

}
