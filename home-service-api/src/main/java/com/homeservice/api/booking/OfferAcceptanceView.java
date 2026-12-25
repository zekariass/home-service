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
 * @param paymentDueBy the accepted version's {@code expiresAt}. OPEN-QUESTION (P1.A0-C, Q11): what
 * happens when it passes unpaid is not designed.
 * @param created whether this call accepted it ({@code false}: it was already accepted, and this is
 * the same agreement and invoice)
 */
public record OfferAcceptanceView(UUID offerId, int offerVersion, Instant acceptedAt, AgreementView agreement,
		InvoiceView invoice, Instant paymentDueBy, boolean created) {

}
