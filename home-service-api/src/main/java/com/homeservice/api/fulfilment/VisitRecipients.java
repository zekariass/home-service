package com.homeservice.api.fulfilment;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.booking.OfferService;
import com.homeservice.api.booking.RequestRecipient;
import com.homeservice.api.scheduling.agreement.AgreementView;

/**
 * Who receives a visit's check-in code, and who rates it (fulfilment.yaml, CHECK-IN CODE, RATINGS,
 * Q19, Q22). The code: the recipient
 * customer's account, and nobody else. A visit with no such account has no code at all: the code is
 * neither shown nor sent, and code and QR check-in are off (409 {@code check-in-code-disabled}), so
 * the lead checks in by GPS or operations record the check-in.
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q19, https://github.com/zekariass/home-service/pull/46, and booking's
 * P1.A0-C Q14, https://github.com/zekariass/home-service/issues/72): booking makes the agreement's
 * recipient the payer and keeps the person at home on the booking request, as a contact or as another
 * account. Placeholder, failing closed until booking Q14 and P1.X1 settle it: the agreement's
 * recipient account receives the code only when the booking request agrees with it (no recipient
 * named and the payer is the recipient, or the same account named). A contact, another account than
 * the agreement's, or a request that cannot be read means no recipient account.
 * <p>
 * OPEN-QUESTION (P1.X0-C, Q22, https://github.com/zekariass/home-service/pull/101): on a business
 * agreement the code goes to an ACTIVE REQUESTER of the account only, through
 * {@code customer.BusinessMemberships.requireRole} (P1.X1/X3). Until then a business agreement has no
 * recipient account here.
 */
@Component
class VisitRecipients {

	private final OfferService offers;

	VisitRecipients(OfferService offers) {
		this.offers = offers;
	}

	/** The customer account that receives the visit's check-in code, if any (a plain read, no lock). */
	Optional<UUID> codeRecipient(AgreementView agreement) {
		if (agreement.businessAccountId() != null) {
			return Optional.empty();
		}
		UUID recipient = agreement.recipientCustomerId();
		return this.offers.recipientOf(agreement.offerId()).filter(named -> switch (named.kind()) {
			case PAYER -> recipient.equals(agreement.payerCustomerId());
			case ACCOUNT -> recipient.equals(named.customerId());
			case CONTACT -> false;
		}).map(RequestRecipient::kind).map(kind -> recipient);
	}

	/**
	 * The customer account that rates the visit, if any: the code's recipient, or the payer of a gift
	 * to someone without an account (decided, Q19, docs/DECISION_REGISTER.md: "let the payer rate").
	 */
	Optional<UUID> rater(AgreementView agreement) {
		Optional<UUID> recipient = codeRecipient(agreement);
		if (recipient.isPresent() || agreement.businessAccountId() != null) {
			return recipient;
		}
		return this.offers.recipientOf(agreement.offerId())
			.filter(named -> named.kind() == RequestRecipient.Kind.CONTACT)
			.map(named -> agreement.payerCustomerId());
	}

}
