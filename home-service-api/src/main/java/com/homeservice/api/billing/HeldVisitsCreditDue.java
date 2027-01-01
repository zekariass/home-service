package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A recurring plan's unpaid hold has ended, and it took away visits the customer had paid for
 * (decided by the owner, 2027-01-01, PR #128 open question 2; Plan P1.R1-3): each of
 * {@code occurrenceIds} is a visit the hold skipped and never restored whose cycle invoice charged
 * it and is paid. The customer gets service credit for each, at the plan's per-visit price
 * ({@link BillingScheduleView#unitPrice()}), which the promotions module grants once per visit.
 * <p>
 * Published by {@link BillingService#holdUnpaidVisits} whenever the plan is not on hold and has
 * such visits, so it can repeat them; the credit's idempotency key is the visit. IDs only.
 *
 * @param agreementId the recurring plan
 * @param customerId the payer, who gets the credit
 * @param occurrenceIds the paid visits the hold took away, in start order
 */
public record HeldVisitsCreditDue(UUID eventId, UUID marketId, UUID agreementId, UUID customerId,
		List<UUID> occurrenceIds) implements MarketEvent {

	public HeldVisitsCreditDue {
		occurrenceIds = List.copyOf(occurrenceIds);
	}

}
