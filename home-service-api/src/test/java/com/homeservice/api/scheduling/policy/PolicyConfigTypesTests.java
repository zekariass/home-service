package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.TYPES;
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
		ConfigType type = TYPES.of(kind);

		assertThat(type.name()).isEqualTo(kind.typeName()).startsWith("scheduling.").endsWith("-policy");
		assertThat(type.schemaVersion()).isEqualTo(1);
		assertThat(type.publishApproval()).isEqualTo(PublishApproval.REQUIRED);
	}

	@ParameterizedTest
	@EnumSource(PolicyKind.class)
	void theValidatorAcceptsTheKindsFormatAndRefusesAnotherKinds(PolicyKind kind) {
		ConfigType type = TYPES.of(kind);
		type.validate(ConfigContent.parse(PolicyContentTests.illustrative(kind)));

		PolicyKind other = (kind == PolicyKind.OVERTIME) ? PolicyKind.REFUND : PolicyKind.OVERTIME;
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> type.validate(ConfigContent.parse(PolicyContentTests.illustrative(other))));
	}

	@Test
	void theValidatorChecksTheCurrency() {
		String inUgandanShillings = IllustrativePolicies.CANCELLATION_JSON.replace("ETB", "UGX")
			.replace("\"increment\": \"0.01\"", "\"increment\": \"1\"");

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> TYPES.of(PolicyKind.CANCELLATION).validate(ConfigContent.parse(inUgandanShillings)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/currency: must be the market's currency, ETB"));
	}

	@Test
	void theBeansAreTheTypes() {
		PolicyConfigTypes configuration = new PolicyConfigTypes();

		assertThat(configuration.cancellationPolicyConfigType(TYPES)).isSameAs(TYPES.of(PolicyKind.CANCELLATION));
		assertThat(configuration.reschedulingPolicyConfigType(TYPES)).isSameAs(TYPES.of(PolicyKind.RESCHEDULING));
		assertThat(configuration.refundPolicyConfigType(TYPES)).isSameAs(TYPES.of(PolicyKind.REFUND));
		assertThat(configuration.overtimePolicyConfigType(TYPES)).isSameAs(TYPES.of(PolicyKind.OVERTIME));
		assertThat(configuration.replacementPolicyConfigType(TYPES)).isSameAs(TYPES.of(PolicyKind.REPLACEMENT));
		assertThat(TYPES.of(PolicyKind.CANCELLATION)).isSameAs(TYPES.of(PolicyKind.CANCELLATION));
	}

}
