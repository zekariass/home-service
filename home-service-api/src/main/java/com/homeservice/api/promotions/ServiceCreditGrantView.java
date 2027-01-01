package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One service credit grant (promotions.yaml AdminServiceCreditGrant for staff, MyServiceCreditGrant
 * for the customer). Funded by the platform, always.
 *
 * @param remaining what is left of it, held parts included
 * @param held what HELD discounts reserve of it
 * @param reason a GOODWILL grant's reason
 * @param sourceReference the record a system grant came from
 * @param grantedBy the staff member who granted GOODWILL
 * @param approvedBy the checker who approved a goodwill grant above the threshold
 * @param activatedAt when it became spendable (absent while PENDING_APPROVAL, and if REJECTED)
 * @param expiresAt when what remains is forfeited (absent while PENDING_APPROVAL, and if REJECTED)
 * @param hasNote whether a staff note exists (never its text)
 */
public record ServiceCreditGrantView(UUID id, UUID customerId, ServiceCreditSource source,
		ServiceCreditGrantStatus status, Money amount, Money remaining, Money held, @Nullable GoodwillReason reason,
		@Nullable UUID sourceReference, @Nullable UUID grantedBy, @Nullable UUID approvedBy,
		@Nullable Instant activatedAt, @Nullable Instant expiresAt, @Nullable RevocationReason revocationReason,
		boolean hasNote, long version, Instant createdAt) {

	/** Without the amounts. */
	@Override
	public String toString() {
		return "ServiceCreditGrantView[id=" + id + ", source=" + source + ", status=" + status + "]";
	}

}
