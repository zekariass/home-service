package com.homeservice.api.ledger.payrules;

import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Registers the pay book as a P0.20 config type, {@code ledger.pay-book}. The type stays out of
 * the published API, so other modules work with pay books only through {@link PayRuleService},
 * never through {@code ConfigVersions} with this type (P0.20's guidance).
 * <p>
 * Every version needs maker-checker approval before it is published: a pay book decides what
 * providers are paid.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 15): this is a
 * technical safety default (Design §9.2 names pricing changes and payout batches, not pay rules),
 * which the owner can relax.
 * <p>
 * The validator reads the configured currencies and the market's currency, so a pay book whose
 * amounts do not fit its currency (ETB 40.005, UGX 500.5) or whose currency is not the market's
 * is refused before it is saved, not when it is evaluated. In a market that is not active the
 * market's currency cannot be confirmed ({@link MarketCurrency}), so every draft there is refused.
 * P0.20 runs the validator on saving a draft, not on approval or publication, which is why
 * {@link PayRuleService} checks the currency again at every evaluation.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 1; Plan §3
 * decision D1): the provider employment model, and with it every rate, amount, multiplier, share,
 * paid-time step and rounding rule, is not decided. This code holds none of them: a market has no
 * pay book until one is published, and the tests use values labelled illustrative.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PayRulesProperties.class)
class PayBookConfig {

	/** The config type's name. */
	static final String TYPE_NAME = "ledger.pay-book";

	/** The registered bean's name, for injecting it. */
	static final String BEAN = "payBookConfigType";

	/**
	 * The type, with a validator that checks amounts against {@code currencies} and the pay book's
	 * currency against {@code marketCurrency}; when that returns {@code null} (the market is not
	 * active) every draft is refused.
	 */
	static ConfigType type(CurrencyDefinitions currencies, Supplier<@Nullable String> marketCurrency) {
		return ConfigType.builder(TYPE_NAME, PayBookContent.SCHEMA_VERSION)
			.publishApproval(PublishApproval.REQUIRED)
			.validator(content -> PayBookContent.problems(content, currencies, marketCurrency.get()))
			.build();
	}

	@Bean(BEAN)
	ConfigType payBookConfigType(CurrencyDefinitions currencies, MarketCurrency marketCurrency) {
		return type(currencies, marketCurrency::current);
	}

}
