package com.homeservice.api.shared.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is asking for a download URL. Until identity and access exists (P0.12), the requester is
 * described by the market it acts in and the record it acts as, for example the provider whose
 * document it is. P0.12 extends this with the authenticated principal and its permissions.
 *
 * @param marketId the market the request is made in. Files of other markets are never found.
 * @param actingAs the record the requester acts as
 */
public record FileAccessRequest(UUID marketId, OwnerReference actingAs) {

	public FileAccessRequest {
		Objects.requireNonNull(marketId, "marketId");
		Objects.requireNonNull(actingAs, "actingAs");
	}

}
