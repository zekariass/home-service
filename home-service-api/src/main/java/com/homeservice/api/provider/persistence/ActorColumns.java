package com.homeservice.api.provider.persistence;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderActor;

/** Maps a {@link ProviderActor} to and from its two columns (type, staff ID). */
final class ActorColumns {

	private ActorColumns() {
	}

	static ProviderActor of(ProviderActor.@Nullable Type type, @Nullable UUID staffId) {
		if (type == null) {
			throw new IllegalStateException("No actor recorded");
		}
		return new ProviderActor(type, staffId);
	}

	static @Nullable ProviderActor ofNullable(ProviderActor.@Nullable Type type, @Nullable UUID staffId) {
		return (type == null) ? null : new ProviderActor(type, staffId);
	}

}
