package com.homeservice.api.shared.storage;

import java.util.Objects;

/**
 * Who is asking for a download URL. Until identity and access exists (P0.12), the requester is
 * described by the record it acts as, for example the provider whose document it is. The market
 * is the current market scope: files of other markets are never found. P0.12 extends this with
 * the authenticated principal and its permissions.
 *
 * @param actingAs the record the requester acts as
 */
public record FileAccessRequest(OwnerReference actingAs) {

	public FileAccessRequest {
		Objects.requireNonNull(actingAs, "actingAs");
	}

}
