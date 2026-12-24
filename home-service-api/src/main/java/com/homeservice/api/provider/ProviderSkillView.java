package com.homeservice.api.provider;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** A skill the provider holds, with the certification level reached and who recorded it. */
public record ProviderSkillView(String code, String categoryCode, @Nullable String certificationLevel,
		ProviderActor recordedBy, Instant recordedAt) {
}
