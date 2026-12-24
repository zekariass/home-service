package com.homeservice.api.scheduling.policy;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.scheduling.policy.PolicyContent.CurrencyRules;

/**
 * The P0.20 config type of each {@link PolicyKind}, with a validator that knows the configured
 * currencies and the current market's currency ({@link CurrencyRules}). Built once by
 * {@link PolicyConfigTypes}, which registers each type as a bean; {@link PolicyService} uses the
 * same instances, as P0.20's registry requires.
 * <p>
 * Every policy version needs maker-checker approval before it is published: a policy decides what
 * a customer is charged or refunded, like the pricing changes and refunds of Design §9.2.
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O7): the owner confirms that
 * policies need approval, since §9.2 does not name them.
 */
final class PolicyTypes {

	private final Map<PolicyKind, ConfigType> types = new EnumMap<>(PolicyKind.class);

	private PolicyTypes(CurrencyRules rules) {
		for (PolicyKind kind : PolicyKind.values()) {
			this.types.put(kind, ConfigType.builder(kind.typeName(), PolicyContent.SCHEMA_VERSION)
				.publishApproval(PublishApproval.REQUIRED)
				.validator(content -> PolicyContent.problems(kind, content, rules))
				.build());
		}
	}

	/** The types, validating with {@code rules}. */
	static PolicyTypes create(CurrencyRules rules) {
		return new PolicyTypes(Objects.requireNonNull(rules, "rules"));
	}

	/** The type of a kind. */
	ConfigType of(PolicyKind kind) {
		return Objects.requireNonNull(this.types.get(kind));
	}

}
