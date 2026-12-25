package com.homeservice.api.billing;

/**
 * How checkout groups the payment methods (Design §10.5), in the order clients show the groups.
 * Each method's group is market configuration ({@code home-service.payments.markets.*.methods}).
 */
public enum PaymentMethodGroup {

	MOBILE_MONEY, BANK_WALLET, CARD, BANK_TRANSFER

}
