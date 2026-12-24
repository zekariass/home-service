package com.homeservice.api.billing.payment.web;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Checks a webhook request before its body is read: the gateway must be enabled for the market (404,
 * {@link WebhookEndpoints}), and a declared {@code Content-Length} must be within
 * {@code home-service.payments.webhook-max-size} (413). A public endpoint therefore reads no body for
 * a path that names no endpoint. {@link WebhookBodyConverter} bounds bodies without a length.
 */
final class WebhookEndpointInterceptor implements HandlerInterceptor {

	private final WebhookEndpoints endpoints;

	private final long maxBytes;

	WebhookEndpointInterceptor(WebhookEndpoints endpoints, long maxBytes) {
		this.endpoints = endpoints;
		this.maxBytes = maxBytes;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (!(handler instanceof HandlerMethod method) || method.getBeanType() != PaymentWebhookController.class) {
			return true;
		}
		if (!(request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables)
				|| !(variables.get("gateway") instanceof String gateway)
				|| !(variables.get("marketCode") instanceof String marketCode)) {
			throw new WebhookEndpointNotFoundException();
		}
		this.endpoints.resolve(gateway, marketCode);
		if (request.getContentLengthLong() > this.maxBytes) {
			throw new WebhookTooLargeException();
		}
		return true;
	}

}
