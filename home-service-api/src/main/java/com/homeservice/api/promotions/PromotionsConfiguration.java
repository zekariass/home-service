package com.homeservice.api.promotions;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.money.CurrencyDefinitions;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PromotionsProperties.class)
class PromotionsConfiguration {

	/** As the payment and training modules' development profiles: anything else is production. */
	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	/**
	 * Refuses to start when a market's minimum amount to pay has more decimals than its currency
	 * allows (promotions.yaml CONFIGURATION), once the market and currency tables can be read.
	 */
	@Bean
	SmartInitializingSingleton promotionsCurrencyCheck(PromotionsProperties properties, MarketService markets,
			CurrencyDefinitions currencies) {
		return () -> properties.checkCurrencies(markets.findActiveMarkets(), currencies);
	}

	@Bean
	PromotionsSecrets promotionsSecrets(PromotionsProperties properties, Environment environment) {
		return PromotionsSecrets.load(properties, environment.acceptsProfiles(DEVELOPMENT_PROFILES));
	}

}
