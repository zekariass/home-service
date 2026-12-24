package com.homeservice.api.identity;

/** Who a signed-in principal is. Staff identity is kept separate from customer and provider identity (Design §15.10). */
public enum PrincipalType {

	/** A customer, signed in with a phone OTP. */
	CUSTOMER,

	/** A provider, signed in with a phone OTP in the provider app. */
	PROVIDER,

	/** A staff user, signed in through the staff identity provider with MFA. */
	STAFF

}
