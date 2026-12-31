package com.homeservice.api.booking;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * One version of an offer (Design §6.2: confirmed scope, provider arrangement, schedule,
 * inclusions, exclusions, price breakdown, policies and expiry).
 *
 * @param number the version's number, from 1
 * @param status where it is in its lifecycle
 * @param agreementKind the commercial model the offer is for
 * @param serviceCode the service
 * @param variantCode the variant
 * @param schedule when the work is, in {@code timeZone}
 * @param timeZone the service location's IANA time zone
 * @param form the answers the price was calculated from, with their form version
 * @param price the stored price snapshot (pricing), which never changes
 * @param conditions the price conditions it was calculated with
 * @param priceLinesWithheld for staff without {@code booking.view-safeguarding-details}: whether
 * the lines' details are withheld because a safeguarding answer drives a pricing dimension (Q21)
 * @param inclusions what is included, as the catalogue had it when the version was made
 * @param exclusions what is not included
 * @param policies the policy versions in force when it was priced
 * @param providerArrangement who provides the provider
 * @param messageToCustomer a note the customer sees with the offer
 * @param createdAt when the version was created
 * @param createdByStaffId the operator who created it
 * @param sentAt when it was sent
 * @param expiresAt once sent, the deadline to accept and pay
 * @param decidedAt when it was accepted, rejected, withdrawn, superseded or expired
 * @param rejectionReason the customer's reason, when they rejected it
 * @param withdrawalReason the internal reason, from its staff note, when staff withdrew it (staff readers
 * only; never shown to the customer)
 * @param withdrawalMessage what the customer was told when it was withdrawn
 * @param acceptedAt when it was accepted
 * @param agreementId the agreement its acceptance created
 * @param invoiceId the agreement's first invoice
 */
public record OfferVersionView(int number, OfferStatus status, AgreementKind agreementKind, String serviceCode,
		String variantCode, ScheduleRule schedule, ZoneId timeZone, AnswersView form, PriceSnapshotView price,
		Set<PriceCondition> conditions, boolean priceLinesWithheld, List<ScopeItem> inclusions,
		List<ScopeItem> exclusions, List<PolicyRef> policies, ProviderArrangement providerArrangement,
		@Nullable String messageToCustomer, Instant createdAt, UUID createdByStaffId, @Nullable Instant sentAt,
		@Nullable Instant expiresAt, @Nullable Instant decidedAt, @Nullable String rejectionReason,
		@Nullable String withdrawalReason, @Nullable String withdrawalMessage, @Nullable Instant acceptedAt,
		@Nullable UUID agreementId, @Nullable UUID invoiceId) {

	public OfferVersionView {
		conditions = Set.copyOf(conditions);
		inclusions = List.copyOf(inclusions);
		exclusions = List.copyOf(exclusions);
		policies = List.copyOf(policies);
	}

	/** Whether the customer can accept or reject it now: SENT, and its deadline has not passed. */
	public boolean acceptableAt(Instant now) {
		return this.status == OfferStatus.SENT && this.expiresAt != null && now.isBefore(this.expiresAt);
	}

	@Override
	public String toString() {
		return "OfferVersionView[number=" + this.number + ", status=" + this.status + "]";
	}

}
