package com.homeservice.api.assignment;

/**
 * Why staff chose a provider who is not recommended or has flags (Design §8.1, §15.5).
 * OPEN-QUESTION (P1.C0-C, Q5; https://github.com/zekariass/home-service/pull/50): an ILLUSTRATIVE
 * list, as the contract says.
 */
public enum OverrideReasonCode {

	CUSTOMER_CONTINUITY, RECOMMENDED_UNREACHABLE, RECOMMENDED_DECLINED_BY_PHONE, LANGUAGE_NEEDED,
	TEAM_COMPOSITION, ROUTE_PLANNING, PROVIDER_AGREED_OUTSIDE_PATTERN, OTHER

}
