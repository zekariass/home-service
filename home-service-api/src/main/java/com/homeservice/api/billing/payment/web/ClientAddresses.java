package com.homeservice.api.billing.payment.web;

import java.net.InetAddress;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.payment.PaymentSecrets;

/**
 * The client address a payment-link request is limited by (contract billing.yaml, "PAYMENT-LINK
 * TOKEN"): the website's server forwards the customer's address in {@code X-Client-IP}, which is
 * trusted only on a request whose {@code X-Service-Key} is valid (the {@code websiteServer} scheme,
 * compared with the configured hashes in constant time). Otherwise, and when the forwarded value is
 * not an IP address, the connection's address is used. X-Forwarded-For, Forwarded and any other
 * forwarded address are never read here. Neither header's value is ever logged.
 */
@Component
class ClientAddresses {

	static final String SERVICE_KEY = "X-Service-Key";

	static final String CLIENT_IP = "X-Client-IP";

	private static final int MAX_ADDRESS_LENGTH = 45;

	private final PaymentSecrets secrets;

	ClientAddresses(PaymentSecrets secrets) {
		this.secrets = secrets;
	}

	String of(HttpServletRequest request, @Nullable String forwarded) {
		if (forwarded != null && this.secrets.isWebsiteServiceKey(request.getHeader(SERVICE_KEY))
				&& isAddress(forwarded)) {
			return forwarded;
		}
		return request.getRemoteAddr();
	}

	private static boolean isAddress(String value) {
		if (value.isEmpty() || value.length() > MAX_ADDRESS_LENGTH) {
			return false;
		}
		try {
			InetAddress.ofLiteral(value);
			return true;
		}
		catch (IllegalArgumentException notAnAddress) {
			return false;
		}
	}

}
