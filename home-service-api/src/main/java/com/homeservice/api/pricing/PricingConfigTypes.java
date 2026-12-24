package com.homeservice.api.pricing;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.pricing.PriceBookReader.CurrencyRules;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Registers the pricing module's versioned configuration type (P0.20): {@code pricing.price-book},
 * one price book per service, keyed by the service code like its form (Design §5.6). The type is
 * package-private: other modules price through {@link PricingService} and Admin changes price
 * books through {@link PricingAdministration}, never through {@code ConfigVersions} with this
 * type, which would skip the price test cases.
 * <p>
 * The validator ({@link PriceBookReader}) checks the content against the configured currencies
 * and, when it runs in a market scope for an active market, against that market's currency.
 * <p>
 * <b>Approval.</b> Publishing needs no maker-checker approval when every price test case gives
 * its expected price; otherwise {@link PricingAdministration#publish} refuses, and the version
 * must be approved by a second staff member (Design §5.6). OPEN-QUESTION (P0.23,
 * https://github.com/zekariass/home-service/pull/PR, Q5): Design §9.2 lists "pricing changes"
 * among the maker-checker actions, which may mean every price book version needs approval even
 * when its test cases pass. That is one {@code .publishApproval(PublishApproval.REQUIRED)} line
 * here.
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/PR, Q8; Plan §3 decision
 * D8): launch prices are not decided. No price book is seeded: a service has no price until one
 * is published, and the tests use values labelled illustrative.
 */
@Configuration(proxyBeanMethods = false)
class PricingConfigTypes {

	/** The config type's name. */
	static final String PRICE_BOOK = "pricing.price-book";

	@Bean
	PriceBookType priceBookType(CurrencyDefinitions currencies, MarketService markets) {
		CurrencyRules rules = new CurrencyRules(currencies, () -> marketCurrency(markets));
		return new PriceBookType(ConfigType.builder(PRICE_BOOK, PriceBookReader.SCHEMA_VERSION)
			.publishApproval(PublishApproval.OPTIONAL)
			.validator(content -> PriceBookReader.problems(content.tree(), rules))
			.build());
	}

	@Bean
	ConfigType pricingPriceBookConfigType(PriceBookType type) {
		return type.configType();
	}

	/**
	 * The current market's currency, if there is a current market and it is active. An inactive
	 * market being set up is not in {@link MarketService#findActiveMarkets()}, so its currency is
	 * not checked here (a follow-up for when markets are set up through Admin).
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

	/** The registered price book type, for the pricing services. */
	record PriceBookType(ConfigType configType) {

		PriceBookType {
			Objects.requireNonNull(configType, "configType");
		}

	}

}
