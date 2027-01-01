package com.homeservice.api.support;

/**
 * How an SOS alert was resolved (support.yaml SosOutcome).
 * <p>
 * OPEN-QUESTION (P1.G0-C, Q9; https://github.com/zekariass/home-service/pull/129): the response
 * procedure and the outcome codes are the owner's to decide. Placeholder: these ILLUSTRATIVE codes.
 */
public enum SosOutcome {

	PROVIDER_SAFE, HELP_SENT, EMERGENCY_SERVICES_CALLED, FALSE_ALARM

}
