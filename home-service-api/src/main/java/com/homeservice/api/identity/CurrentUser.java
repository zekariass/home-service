package com.homeservice.api.identity;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The signed-in principal of the current request. Like the market scope, it belongs to the request
 * thread: work handed to another thread does not see it.
 */
public final class CurrentUser {

	private CurrentUser() {
	}

	/** The signed-in principal, if the request carries a valid access token. */
	public static Optional<AuthenticatedUser> find() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		return (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user)
				? Optional.of(user) : Optional.empty();
	}

	/**
	 * The signed-in principal.
	 * @throws AuthenticationRequiredException (401) if there is none
	 */
	public static AuthenticatedUser require() {
		return find().orElseThrow(AuthenticationRequiredException::new);
	}

	/**
	 * The signed-in staff user.
	 * @throws AuthenticationRequiredException (401) if no one is signed in
	 * @throws AccessNotPermittedException (403) if a customer or provider is signed in
	 */
	public static AuthenticatedUser requireStaff() {
		AuthenticatedUser user = require();
		if (!user.isStaff()) {
			throw new AccessNotPermittedException();
		}
		return user;
	}

	/**
	 * The signed-in customer or provider.
	 * @throws AuthenticationRequiredException (401) if no one is signed in
	 * @throws AccessNotPermittedException (403) if a staff user is signed in
	 */
	public static AuthenticatedUser requireAccountHolder() {
		AuthenticatedUser user = require();
		if (user.isStaff()) {
			throw new AccessNotPermittedException();
		}
		return user;
	}

}
