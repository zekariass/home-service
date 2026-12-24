package com.homeservice.api.pricing;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.versioning.ConfigApprovalDeniedException;
import com.homeservice.api.administration.versioning.ConfigVersionPublished;

/**
 * Keeps price book versions from being published other than through
 * {@link PricingAdministration#approve}, which checks the test run the checker reviewed and the
 * book against the catalogue and form. The config type is a bean any module could inject, and
 * {@code ConfigVersions.approve} with it (for example after a configuration import) would skip
 * those checks. The version store publishes {@link ConfigVersionPublished} inside the publishing
 * transaction, so this synchronous listener refuses, and rolls back, any price book publication
 * that {@link #approving} did not announce. Package-private.
 */
@Component
class PriceBookApprovalGuard {

	private static final ScopedValue<UUID> APPROVING = ScopedValue.newInstance();

	/** Runs {@code approval}, the version store's approval of this version, as an allowed one. */
	static <T> T approving(UUID versionId, Supplier<T> approval) {
		return ScopedValue.where(APPROVING, versionId).call(approval::get);
	}

	@EventListener
	void refuseOtherPublications(ConfigVersionPublished event) {
		if (!PricingConfigTypes.PRICE_BOOK.equals(event.type())) {
			return;
		}
		if (!APPROVING.isBound() || !APPROVING.get().equals(event.versionId())) {
			throw new ConfigApprovalDeniedException("Price book " + event.ref()
					+ " can only be approved through the pricing module, which checks its price test run");
		}
	}

}
