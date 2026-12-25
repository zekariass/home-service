package com.homeservice.api.provider;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** A category the provider is or was activated for. The deactivation reason is internal. */
public record CategoryActivationView(String categoryCode, boolean active, ProviderActor activatedBy,
		Instant activatedAt, @Nullable ProviderActor deactivatedBy, @Nullable Instant deactivatedAt,
		@Nullable String deactivationReason) {
}
