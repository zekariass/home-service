package com.homeservice.api.booking;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.pricing.PriceSnapshotView;

/** Entity-to-view mapping of the booking module. */
final class BookingViews {

	private BookingViews() {
	}

	static RequestView request(RequestEntity request, @Nullable AnswersView form, @Nullable UUID offerId,
			boolean offerSent) {
		ClarificationView clarification = null;
		if (request.getClarificationMessage() != null && request.getClarificationRequestedAt() != null) {
			clarification = new ClarificationView(request.getClarificationMessage(),
					request.getClarificationRequestedAt(), request.getClarificationResponse(),
					request.getClarificationRespondedAt());
		}
		// The time the customer can expect an offer by matters only while one is being prepared.
		boolean awaitingOffer = request.getStatus() == RequestStatus.SUBMITTED
				|| request.getStatus() == RequestStatus.UNDER_REVIEW;
		return new RequestView(request.id(), request.getReference(), request.getStatus(), request.getCustomerId(),
				request.getCreatedByStaffId(), request.getSource(), request.getServiceCode(), request.getVariantCode(),
				request.getModel(), form, request.getServiceAddress(), request.getZoneId(),
				request.getPreferredSchedule(), request.getRecipient(), request.getCustomerNotes(), clarification,
				request.getSubmittedAt(), awaitingOffer ? request.getOfferExpectedBy() : null, request.getSlaKind(),
				request.getSlaDueAt(), offerId, offerSent, created(request.getCreatedAt()),
				created(request.getUpdatedAt()), request.getVersion());
	}

	/**
	 * @param withdrawalReason the internal reason staff withdrew it for, from its staff note, for
	 * staff readers; null for the customer
	 */
	static OfferVersionView version(OfferVersionEntity version, AnswersView form, PriceSnapshotView price,
			boolean priceLinesWithheld, @Nullable String withdrawalReason) {
		return new OfferVersionView(version.getNumber(), version.getStatus(), version.getAgreementKind(),
				version.getServiceCode(), version.getVariantCode(), version.getSchedule(), version.getTimeZone(), form,
				price, version.getConditions(), priceLinesWithheld, version.getInclusions(), version.getExclusions(),
				version.getPolicies(), version.getProviderArrangement(), version.getMessageToCustomer(),
				created(version.getCreatedAt()), version.getCreatedByStaffId(), version.getSentAt(),
				version.getExpiresAt(), version.getDecidedAt(), version.getRejectionReason(),
				withdrawalReason, version.getWithdrawalMessage(), version.getAcceptedAt(),
				version.getAgreementId(), version.getInvoiceId());
	}

	private static Instant created(@Nullable Instant at) {
		return Objects.requireNonNull(at, "A stored record has its times");
	}

}
