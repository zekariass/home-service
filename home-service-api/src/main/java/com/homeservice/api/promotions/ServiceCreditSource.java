package com.homeservice.api.promotions;

/**
 * Where a service credit grant came from (promotions.yaml ServiceCreditSource): the two rewards of a
 * qualified referral, staff goodwill, support's guarantee remedy, an applied credit discount given
 * back (Q12), or a paid visit of a recurring plan that its unpaid hold took away (Plan P1.R1-3).
 */
public enum ServiceCreditSource {

	REFERRAL_REFERRER, REFERRAL_REFERRED, GOODWILL, GUARANTEE, RESTORED, HELD_VISIT

}
