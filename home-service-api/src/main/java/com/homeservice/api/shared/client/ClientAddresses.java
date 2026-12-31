package com.homeservice.api.shared.client;

import java.net.InetAddress;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;

/**
 * The client address a request is rate-limited by (contract shared.yaml, {@code ClientIp}): the
 * website's server forwards the visitor's address in {@value #CLIENT_IP}, which is trusted only on
 * a request whose {@value #SERVICE_KEY} is valid ({@link WebsiteServerKeys}). Otherwise, and when
 * the forwarded value is not an IP address, the connection's address is used. A wrong key is never
 * an error: the request is served as one without it. X-Forwarded-For, Forwarded and any other
 * forwarded address are never read here. Neither header's value is ever logged.
 * <p>
 * A controller takes the forwarded value as an optional {@code @RequestHeader(CLIENT_IP)}, so the
 * header appears in the API description derived from the code, and passes it to {@link #of}.
 */
public final class ClientAddresses {

	/** The website server's key (the {@code websiteServer} security scheme). */
	public static final String SERVICE_KEY = "X-Service-Key";

	/** The visitor's address, forwarded by the website server. */
	public static final String CLIENT_IP = "X-Client-IP";

	private static final int MAX_ADDRESS_LENGTH = 45;

	private final WebsiteServerKeys keys;

	ClientAddresses(WebsiteServerKeys keys) {
		this.keys = keys;
	}

	/**
	 * The address to count {@code request} under.
	 * @param forwarded the request's {@value #CLIENT_IP} header, if any
	 */
	public String of(HttpServletRequest request, @Nullable String forwarded) {
		if (forwarded != null && this.keys.isValid(request.getHeader(SERVICE_KEY)) && isAddress(forwarded)) {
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
