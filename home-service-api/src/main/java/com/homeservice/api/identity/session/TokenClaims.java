package com.homeservice.api.identity.session;

/** Claim names and values of home-service access tokens, shared by the issuer and the validator. */
public final class TokenClaims {

	/** Audience of customer and provider tokens. */
	public static final String APP_AUDIENCE = "home-service-app";

	/** Audience of staff tokens: a customer or provider token is never accepted as one (Design §15.10). */
	public static final String STAFF_AUDIENCE = "home-service-admin";

	/** {@code CUSTOMER}, {@code PROVIDER} or {@code STAFF}. */
	public static final String PRINCIPAL_TYPE = "principal_type";

	/** The account's market (customers and providers). */
	public static final String MARKET_ID = "market_id";

	/** The session (customers and providers). */
	public static final String SESSION_ID = "sid";

	/** OIDC {@code auth_time}: epoch seconds of the last verification (sign-in or step-up). */
	public static final String AUTH_TIME = "auth_time";

	/** RFC 8176 authentication methods. */
	public static final String METHODS = "amr";

	/** RFC 8176: one-time password. */
	public static final String METHOD_OTP = "otp";

	/** RFC 8176: multiple-factor authentication, required for staff. */
	public static final String METHOD_MFA = "mfa";

	private TokenClaims() {
	}

}
