package com.homeservice.api.promotions;

/**
 * Where a service credit grant came from (promotions.yaml ServiceCreditSource): the two rewards of a
 * qualified referral, staff goodwill, support's guarantee remedy, or an applied credit discount given
 * back (Q12).
 */
public enum ServiceCreditSource {

	REFERRAL_REFERRER, REFERRAL_REFERRED, GOODWILL, GUARANTEE, RESTORED

}
