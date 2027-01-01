package com.homeservice.api.assignment;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * SPI: whether providers are cleared for a service's safeguarding requirements with a household
 * (support.yaml, MODULE DEPENDENCIES and CLEARANCE; Design §3.2, §12.4). The support module
 * implements it; assignment asks it for every visit whose risk tier is not exempt
 * ({@code meet-and-greet-exempt-risk-tier-codes}) and never imports a support type.
 * <p>
 * FAIL CLOSED: without a bean, when it throws, or for a provider missing from its answer, the
 * provider is not cleared ({@link SafeguardingGate}).
 */
public interface SafeguardingClearanceSource {

	/**
	 * The verdict for each of {@code providerIds}, checked now from stored data, in the caller's
	 * market.
	 * @param serviceCode the service of the visit or request
	 * @param recordedRiskTierCode the risk tier recorded with the request or agreement; the stricter of
	 * its requirements and those of the service's current tier apply
	 * @param customerId the household (the recipient customer), or null when unknown: nobody is
	 * then cleared for a requirement that needs a meet-and-greet
	 * @param forPlacement whether the work is a placement, true when not known (fail closed): a
	 * placement in a category the market lists ({@code inPersonFirstPlacementCategoryCodes}) is
	 * cleared only by an IN_PERSON approval (owner decision 2027-01-01)
	 */
	Map<UUID, Verdict> verdicts(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			boolean forPlacement, Collection<UUID> providerIds);

	/**
	 * The providers among {@code providerIds} held back from NEW enhanced-tier work now, with any
	 * household (support.yaml Q8, owner 2026-12-31: a concern raised in a first-visit review "hides
	 * the provider from new enhanced-tier work until the officer has acted"). Asked only where work is
	 * taken on (the candidate search and every assignment step, {@link SafeguardingGate#verdictsForNewWork});
	 * work already accepted is not affected. FAIL CLOSED: this default holds everyone back.
	 */
	default Set<UUID> heldFromNewWork(Collection<UUID> providerIds) {
		return Set.copyOf(providerIds);
	}

	/** One provider's verdict. */
	enum Verdict {

		/** Every safeguarding requirement of the service is met. */
		CLEARED,

		/**
		 * No approved meet-and-greet with the household in the service's category (checked first;
		 * the other requirements may be unmet too). Blocker MEET_AND_GREET_NOT_RECORDED.
		 */
		MEET_AND_GREET_NOT_RECORDED,

		/**
		 * Another requirement is not met: a provider check, its re-verification or the safeguarding
		 * training module, or the requirements are not configured or could not be checked. Blocker
		 * SAFEGUARDING_REQUIREMENT_NOT_MET.
		 */
		REQUIREMENT_NOT_MET

	}

}
