package com.homeservice.api.scheduling.policy;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;

/**
 * Registers one P0.20 config type per {@link PolicyKind}. The constants stay package-private, so
 * other modules work with policies only through {@link PolicyService}, never through
 * {@code ConfigVersions} with these types (P0.20's guidance).
 * <p>
 * Every policy version needs maker-checker approval before it is published: a policy decides what
 * a customer is charged or refunded, like the pricing changes and refunds of Design §9.2.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, open question 1; Plan §3
 * decision D7): the thresholds, percentages, fees, trial length and replacement time of the
 * launch services are not decided. This code holds none of them: a
 * market has no policy until one is published, and the tests use values labelled illustrative.
 */
@Configuration(proxyBeanMethods = false)
class PolicyConfigTypes {

	static final ConfigType CANCELLATION = type(PolicyKind.CANCELLATION);

	static final ConfigType RESCHEDULING = type(PolicyKind.RESCHEDULING);

	static final ConfigType REFUND = type(PolicyKind.REFUND);

	static final ConfigType OVERTIME = type(PolicyKind.OVERTIME);

	static final ConfigType REPLACEMENT = type(PolicyKind.REPLACEMENT);

	/** The registered type of a kind. */
	static ConfigType of(PolicyKind kind) {
		return switch (kind) {
			case CANCELLATION -> CANCELLATION;
			case RESCHEDULING -> RESCHEDULING;
			case REFUND -> REFUND;
			case OVERTIME -> OVERTIME;
			case REPLACEMENT -> REPLACEMENT;
		};
	}

	private static ConfigType type(PolicyKind kind) {
		return ConfigType.builder(kind.typeName(), PolicyContent.SCHEMA_VERSION)
			.publishApproval(PublishApproval.REQUIRED)
			.validator(content -> PolicyContent.problems(kind, content))
			.build();
	}

	@Bean
	ConfigType cancellationPolicyConfigType() {
		return CANCELLATION;
	}

	@Bean
	ConfigType reschedulingPolicyConfigType() {
		return RESCHEDULING;
	}

	@Bean
	ConfigType refundPolicyConfigType() {
		return REFUND;
	}

	@Bean
	ConfigType overtimePolicyConfigType() {
		return OVERTIME;
	}

	@Bean
	ConfigType replacementPolicyConfigType() {
		return REPLACEMENT;
	}

}
