package com.homeservice.api.billing.payment.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.homeservice.api.billing.payment.PaymentProperties;

/**
 * Registers the bounded webhook body reader and the check that runs before it (S1 of the P0.28
 * security review): the webhook endpoint is public, so its body is never read without a limit.
 * <p>
 * The {@link WebMvcConfigurer} is a bean method, not this class: a {@code @WebMvcTest} slice
 * includes every {@code WebMvcConfigurer} component it scans, and this one needs the payment
 * beans, which a slice does not have.
 */
@Configuration(proxyBeanMethods = false)
class PaymentWebhookWebConfiguration {

	@Bean
	WebMvcConfigurer paymentWebhookMvcConfigurer(WebhookEndpoints endpoints, PaymentProperties properties) {
		int maxBytes = Math.toIntExact(properties.webhookMaxSize().toBytes());
		return new WebMvcConfigurer() {

			@Override
			public void configureMessageConverters(HttpMessageConverters.ServerBuilder converters) {
				converters.addCustomConverter(new WebhookBodyConverter(maxBytes));
			}

			@Override
			public void addInterceptors(InterceptorRegistry registry) {
				registry.addInterceptor(new WebhookEndpointInterceptor(endpoints, maxBytes))
					.addPathPatterns("/api/v1/payments/webhooks/*/*");
			}

		};
	}

}
