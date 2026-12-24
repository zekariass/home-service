package com.homeservice.api.ledger.payrules;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the pay evaluation, {@code homeservice.pay-rules.*}.
 */
@ConfigurationProperties("homeservice.pay-rules")
class PayRulesProperties {

	/**
	 * The longest period one evaluation may pay, a plausibility limit against wrong facts (a
	 * missing check-out, a wrong year). Longer periods are refused with
	 * {@link WorkPeriodTooLongException}.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 13): the
	 * value is illustrative. The real limit, and any minimum paid time or guaranteed minimum per
	 * visit (Design §7.5), depend on the employment model (decision D1).
	 */
	private Duration maxWorkPeriod = Duration.ofHours(24);

	public Duration getMaxWorkPeriod() {
		return this.maxWorkPeriod;
	}

	public void setMaxWorkPeriod(Duration maxWorkPeriod) {
		Objects.requireNonNull(maxWorkPeriod, "maxWorkPeriod");
		if (maxWorkPeriod.isNegative() || maxWorkPeriod.isZero()) {
			throw new IllegalArgumentException("homeservice.pay-rules.max-work-period must be positive");
		}
		this.maxWorkPeriod = maxWorkPeriod;
	}

}
