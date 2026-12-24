package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.TYPES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.market.MarketScope;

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
	void aMarketBeingSetUpIsCheckedAgainstItsOwnCurrency() {
		UUID uganda = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");
		MarketService markets = mock(MarketService.class);
		given(markets.findMarket(uganda)).willReturn(Optional.of(new MarketView(uganda, "UG", "Uganda",
				new CurrencyView("UGX", 0, "Ugandan shilling"), List.of(new LanguageView("en", "English", "Latn")),
				ZoneId.of("Africa/Kampala"), false)));
		ConfigType cancellation = new PolicyConfigTypes().policyTypes(IllustrativePolicies.CURRENCIES, markets)
			.of(PolicyKind.CANCELLATION);

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> MarketScope.run(uganda,
					() -> cancellation.validate(ConfigContent.parse(IllustrativePolicies.CANCELLATION_JSON))))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/currency: must be the market's currency, UGX"));
		// Outside a market there is no market currency to check.
		cancellation.validate(ConfigContent.parse(IllustrativePolicies.CANCELLATION_JSON));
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
