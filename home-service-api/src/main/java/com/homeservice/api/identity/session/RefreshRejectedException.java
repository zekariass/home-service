package com.homeservice.api.identity.session;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A refresh token that cannot be used: unknown, expired, used, revoked, from another device, or of
 * a revoked session. One answer for all (401). The transaction that revokes a session on reuse
 * commits despite this exception ({@code noRollbackFor}).
 */
@ResponseStatus(code = HttpStatus.UNAUTHORIZED, reason = "The refresh token is not valid.")
public class RefreshRejectedException extends RuntimeException {

	public RefreshRejectedException() {
		super("Refresh token rejected");
	}

}
