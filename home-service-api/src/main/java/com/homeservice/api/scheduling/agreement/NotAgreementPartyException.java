package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A customer acted on an agreement (or accepted an offer for one) who is not its payer. Defence in
 * depth until P0.12 ties actors to signed-in users: a customer actor's ID is the customer's ID.
 * Change requests refuse the same case with
 * {@link ChangeRequestRefusedException.Reason#NOT_A_PARTY}. The API answers 403.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 4): whether the
 * recipient (the person served, when someone else pays) may act too. Until decided, only the payer
 * may.
 */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "Only the agreement's payer may do this.")
public class NotAgreementPartyException extends RuntimeException {

	public NotAgreementPartyException(String customerId, UUID agreementOrOfferId) {
		super("Customer " + customerId + " is not the payer of " + agreementOrOfferId);
	}

}
