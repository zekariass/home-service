package com.homeservice.api.scheduling.policy;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.scheduling.policy.PolicyContent.CurrencyRules;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Registers one P0.20 config type per {@link PolicyKind}, from {@link PolicyTypes}. The types are
 * package-private, so other modules work with policies only through {@link PolicyService}, never
 * through {@code ConfigVersions} with these types (P0.20's guidance).
 * <p>
 * The validators check content against the configured currencies and, when they run in a market
 * scope for an active market, against that market's currency.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O1; Plan §3 decision D7): the
 * thresholds, percentages, fees, trial length and replacement time of the launch services are not
 * decided. This code holds none of them: a market has no policy until one is published, and the
 * tests use values labelled illustrative.
 */
@Configuration(proxyBeanMethods = false)
class PolicyConfigTypes {

	@Bean
	PolicyTypes policyTypes(CurrencyDefinitions currencies, MarketService markets) {
		return PolicyTypes.create(new CurrencyRules(currencies, () -> marketCurrency(markets)));
	}

	@Bean
	ConfigType cancellationPolicyConfigType(PolicyTypes types) {
		return types.of(PolicyKind.CANCELLATION);
	}

	@Bean
	ConfigType reschedulingPolicyConfigType(PolicyTypes types) {
		return types.of(PolicyKind.RESCHEDULING);
	}

	@Bean
	ConfigType refundPolicyConfigType(PolicyTypes types) {
		return types.of(PolicyKind.REFUND);
	}

	@Bean
	ConfigType overtimePolicyConfigType(PolicyTypes types) {
		return types.of(PolicyKind.OVERTIME);
	}

	@Bean
	ConfigType replacementPolicyConfigType(PolicyTypes types) {
		return types.of(PolicyKind.REPLACEMENT);
	}

	/**
	 * The current market's currency, if there is a current market and it is active. An inactive
	 * market being set up is not in {@link MarketService#findActiveMarkets()}, so its currency is
	 * not checked here; evaluation still refuses a price in another currency.
	 */
	private static Optional<String> marketCurrency(MarketService markets) {
		Optional<UUID> market = MarketScope.current();
		if (market.isEmpty()) {
			return Optional.empty();
		}
		return markets.findActiveMarkets()
			.stream()
			.filter(view -> view.id().equals(market.get()))
			.findFirst()
			.map(MarketView::defaultCurrency)
			.map(CurrencyView::code);
	}

}
