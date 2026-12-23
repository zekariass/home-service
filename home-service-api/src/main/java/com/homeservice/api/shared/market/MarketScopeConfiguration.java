package com.homeservice.api.shared.market;

import org.hibernate.cfg.MultiTenancySettings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Wires market scoping into Hibernate and the request pipeline. A configuration class rather than
 * component-scanned beans, so web slice tests ({@code @WebMvcTest}) do not pick up the filter.
 */
@Configuration(proxyBeanMethods = false)
class MarketScopeConfiguration {

	/** After Spring Security (order -100), so P0.12 can check the user's market permission here. */
	static final int FILTER_ORDER = 0;

	@Bean
	HibernatePropertiesCustomizer marketTenantResolverCustomizer() {
		MarketTenantResolver resolver = new MarketTenantResolver();
		return properties -> properties.put(MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
	}

	@Bean
	FilterRegistrationBean<MarketScopeFilter> marketScopeFilter(MarketLookup markets,
			@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
		FilterRegistrationBean<MarketScopeFilter> registration = new FilterRegistrationBean<>(
				new MarketScopeFilter(markets, exceptionResolver));
		registration.setOrder(FILTER_ORDER);
		return registration;
	}

}
