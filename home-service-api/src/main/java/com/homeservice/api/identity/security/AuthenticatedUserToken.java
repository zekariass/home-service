package com.homeservice.api.identity.security;

import java.util.List;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.homeservice.api.identity.AuthenticatedUser;

/**
 * The authentication of a request with a valid access token. Its principal is the
 * {@link AuthenticatedUser}; the token value is not kept. The single authority is the principal
 * type ({@code ROLE_CUSTOMER}, {@code ROLE_PROVIDER} or {@code ROLE_STAFF}); staff permissions are
 * per market and checked by {@code MarketPermissions}, not carried as authorities.
 */
public final class AuthenticatedUserToken extends AbstractAuthenticationToken {

	private final AuthenticatedUser user;

	public AuthenticatedUserToken(AuthenticatedUser user) {
		super(List.of(new SimpleGrantedAuthority("ROLE_" + user.type().name())));
		this.user = user;
		setAuthenticated(true);
	}

	@Override
	public AuthenticatedUser getPrincipal() {
		return user;
	}

	@Override
	public Object getCredentials() {
		return "";
	}

	@Override
	public String getName() {
		return user.id().toString();
	}

}
