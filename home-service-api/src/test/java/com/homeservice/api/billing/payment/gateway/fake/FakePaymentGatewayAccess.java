package com.homeservice.api.billing.payment.gateway.fake;

import java.time.Clock;

/** Creates the fake gateway outside Spring, for unit tests in other packages. */
public final class FakePaymentGatewayAccess {

	private FakePaymentGatewayAccess() {
	}

	public static FakePaymentGateway create(Clock clock) {
		return new FakePaymentGateway(clock);
	}

}
