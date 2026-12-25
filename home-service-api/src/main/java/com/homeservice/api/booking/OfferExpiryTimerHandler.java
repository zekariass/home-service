package com.homeservice.api.booking;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Expires a SENT offer version at its {@code expiresAt} (contract {@code sendOffer}): the version
 * becomes EXPIRED and the request with it, unless the version was decided first, which the
 * service checks again under the request's lock.
 */
@Component
class OfferExpiryTimerHandler implements TimerHandler {

	private final OfferService offers;

	OfferExpiryTimerHandler(OfferService offers) {
		this.offers = offers;
	}

	@Override
	public String action() {
		return BookingRecords.EXPIRE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.offers.expire(timer.target().id());
	}

}
