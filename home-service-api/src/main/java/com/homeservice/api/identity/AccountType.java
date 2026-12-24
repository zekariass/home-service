package com.homeservice.api.identity;

/**
 * The type of a phone-OTP account. A person who is both a customer and a provider has one account
 * of each type, with the same phone number.
 */
public enum AccountType {

	CUSTOMER(PrincipalType.CUSTOMER),

	PROVIDER(PrincipalType.PROVIDER);

	private final PrincipalType principalType;

	AccountType(PrincipalType principalType) {
		this.principalType = principalType;
	}

	public PrincipalType principalType() {
		return principalType;
	}

}
