package com.homeservice.api.scheduling.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;

/** The config types the policy package registers. */
class PolicyConfigTypesTests {

	@ParameterizedTest
	@EnumSource(PolicyKind.class)
	void everyKindIsAConfigTypeOfTheSchedulingModuleThatNeedsApproval(PolicyKind kind) {
		ConfigType type = PolicyConfigTypes.of(kind);

		assertThat(type.name()).isEqualTo(kind.typeName()).startsWith("scheduling.").endsWith("-policy");
		assertThat(type.schemaVersion()).isEqualTo(1);
		assertThat(type.publishApproval()).isEqualTo(PublishApproval.REQUIRED);
	}

	@ParameterizedTest
	@EnumSource(PolicyKind.class)
	void theValidatorAcceptsTheKindsFormatAndRefusesAnotherKinds(PolicyKind kind) {
		ConfigType type = PolicyConfigTypes.of(kind);
		type.validate(ConfigContent.parse(PolicyContentTests.illustrative(kind)));

		PolicyKind other = (kind == PolicyKind.OVERTIME) ? PolicyKind.REFUND : PolicyKind.OVERTIME;
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> type.validate(ConfigContent.parse(PolicyContentTests.illustrative(other))));
	}

	@Test
	void theBeansAreTheConstants() {
		PolicyConfigTypes configuration = new PolicyConfigTypes();

		assertThat(configuration.cancellationPolicyConfigType()).isSameAs(PolicyConfigTypes.CANCELLATION);
		assertThat(configuration.reschedulingPolicyConfigType()).isSameAs(PolicyConfigTypes.RESCHEDULING);
		assertThat(configuration.refundPolicyConfigType()).isSameAs(PolicyConfigTypes.REFUND);
		assertThat(configuration.overtimePolicyConfigType()).isSameAs(PolicyConfigTypes.OVERTIME);
		assertThat(configuration.replacementPolicyConfigType()).isSameAs(PolicyConfigTypes.REPLACEMENT);
	}

}
