package com.homeservice.api.billing.payment.gateway;

/** The gateway has no automated way to do this (for example refunds on some mobile-money methods). */
public class GatewayOperationNotSupportedException extends RuntimeException {

	public GatewayOperationNotSupportedException(String gateway, String operation) {
		super("Gateway " + gateway + " does not support " + operation);
	}

}
