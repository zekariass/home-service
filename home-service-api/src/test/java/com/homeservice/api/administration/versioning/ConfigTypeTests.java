package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;

class ConfigTypeTests {

	@Test
	void namesStartWithTheOwningModule() {
		assertThat(ConfigType.builder("pricing.rule-set", 1).build().name()).isEqualTo("pricing.rule-set");
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigType.builder("rules", 1).build());
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigType.builder("Pricing.Rules", 1).build());
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigType.builder("pricing.rules", 0).build());
	}

	@Test
	void publishingIsOptionallyApprovedByDefault() {
		assertThat(ConfigType.builder("policies.cancellation", 1).build().publishApproval())
			.isEqualTo(PublishApproval.OPTIONAL);
	}

	@Test
	void validateReportsEveryProblemOfTheValidator() {
		ConfigType type = ConfigType.builder("policies.cancellation", 1)
			.validator(content -> content.tree().has("window") ? List.of() : List.of("window is required", "other"))
			.build();

		type.validate(ConfigContent.parse("{\"window\": \"PT24H\"}"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> type.validate(ConfigContent.parse("{}")))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("window is required", "other"));
	}

	@Test
	void keysAreShortCodesOrIds() {
		assertThat(ConfigVersionRef.checkKey("cleaning.deep")).isEqualTo("cleaning.deep");
		assertThat(ConfigVersionRef.checkKey("01a2a257-e900-707e-b680-b0b449442485")).isNotBlank();
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigVersionRef.checkKey(""));
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigVersionRef.checkKey("has space"));
		assertThatIllegalArgumentException().isThrownBy(() -> ConfigVersionRef.checkKey("x".repeat(201)));
	}

}
