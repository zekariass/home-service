package com.homeservice.api.booking;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.scheduling.agreement.AgreementView;

/**
 * The result of accepting an offer version: the agreement (scheduling) and its first invoice
 * (billing).
 *
 * @param offerId the offer
 * @param offerVersion the accepted version
 * @param acceptedAt when it was accepted
 * @param agreement the agreement the acceptance created
 * @param invoice its first invoice
 * @param paymentDueBy the earlier of the accepted version's {@code expiresAt} and the first
 * invoice's due time. OPEN-QUESTION (P1.A0-C, Q11, https://github.com/zekariass/home-service/issues/72):
 * whether billing's first-invoice due time should follow the offer's deadline, and what happens
 * when it passes unpaid, are not designed.
 * @param created whether this call accepted it ({@code false}: it was already accepted, and this is
 * the same agreement and invoice)
 */
public record OfferAcceptanceView(UUID offerId, int offerVersion, Instant acceptedAt, AgreementView agreement,
		InvoiceView invoice, Instant paymentDueBy, boolean created) {

}
