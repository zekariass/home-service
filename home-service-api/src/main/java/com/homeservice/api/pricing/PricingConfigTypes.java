package com.homeservice.api.pricing;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.pricing.PriceBookReader.MarketRules;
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
 * and, when it runs in a market scope for an active market, against that market's currency and
 * languages.
 * <p>
 * <b>Approval.</b> Every price book version is published through maker-checker approval
 * ({@link PublishApproval#REQUIRED}): Design §9.2 lists "pricing changes" among the high-impact
 * actions that use it. The price test cases (Design §5.6) are a second safeguard: the checker
 * approves the test run they reviewed, which shows every changed, unpriced or removed test case
 * ({@link PricingAdministration#approve}).
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q5): the owner may
 * relax this so that a version whose test run passes is published without a checker (Design
 * §5.6 alone would allow it). That would be {@link PublishApproval#OPTIONAL} here plus a direct
 * publish in {@link PricingAdministration} that refuses unless {@link PriceTestRun#passed()}.
 * That alone is <b>not</b> enough: a checker may approve a version whose run shows only removed
 * test cases (its prices unchanged), and the next version, compared only with that one, could
 * then change the prices no test case covers any more and publish without a checker. Relaxing
 * this needs an extra rule, for example that a change to any rule no test case covers still
 * needs approval, or that every test case since the last approved price change must still be
 * present.
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q8; Plan §3 decision
 * D8): launch prices are not decided. No price book is seeded: a service has no price until one
 * is published, and the tests use values labelled illustrative.
 */
@Configuration(proxyBeanMethods = false)
class PricingConfigTypes {

	/** The config type's name. */
	static final String PRICE_BOOK = "pricing.price-book";

	@Bean
	PriceBookType priceBookType(CurrencyDefinitions currencies, MarketService markets) {
		MarketRules rules = new MarketRules(currencies,
				() -> activeMarket(markets).map(MarketView::defaultCurrency).map(CurrencyView::code),
				() -> activeMarket(markets).map(PricingConfigTypes::languages));
		return new PriceBookType(ConfigType.builder(PRICE_BOOK, PriceBookReader.SCHEMA_VERSION)
			.publishApproval(PublishApproval.REQUIRED)
			.validator(content -> PriceBookReader.problems(content.tree(), rules))
			.build());
	}

	@Bean
	ConfigType pricingPriceBookConfigType(PriceBookType type) {
		return type.configType();
	}

	/**
	 * The current market, if there is a current market and it is active. An inactive market being
	 * set up is not in {@link MarketService#findActiveMarkets()}, so its currency and languages are
	 * not checked here (a follow-up for when markets are set up through Admin).
	 */
	private static Optional<MarketView> activeMarket(MarketService markets) {
		Optional<UUID> market = MarketScope.current();
		if (market.isEmpty()) {
			return Optional.empty();
		}
		return markets.findActiveMarkets().stream().filter(view -> view.id().equals(market.get())).findFirst();
	}

	private static Set<String> languages(MarketView market) {
		return market.languages().stream().map(LanguageView::code).collect(Collectors.toUnmodifiableSet());
	}

	/** The registered price book type, for the pricing services. */
	record PriceBookType(ConfigType configType) {

		PriceBookType {
			Objects.requireNonNull(configType, "configType");
		}

	}

}
