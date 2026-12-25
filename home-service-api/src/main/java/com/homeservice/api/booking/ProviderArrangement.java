package com.homeservice.api.booking;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An offer version's provider arrangement (Design §6.2, §8.6).
 *
 * @param kind to be assigned after payment, or provisionally allocated
 * @param providerId the provider held, with {@link ProviderArrangementKind#PROVISIONALLY_ALLOCATED}
 */
public record ProviderArrangement(ProviderArrangementKind kind, @Nullable UUID providerId) {

	public static final ProviderArrangement TO_BE_ASSIGNED = new ProviderArrangement(
			ProviderArrangementKind.TO_BE_ASSIGNED, null);

	public ProviderArrangement {
		Objects.requireNonNull(kind, "kind");
		if ((kind == ProviderArrangementKind.PROVISIONALLY_ALLOCATED) != (providerId != null)) {
			throw new IllegalArgumentException("A provider is named exactly when one is provisionally allocated");
		}
	}

}
