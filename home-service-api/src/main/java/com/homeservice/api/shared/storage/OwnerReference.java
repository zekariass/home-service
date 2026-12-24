package com.homeservice.api.shared.storage;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The record a file belongs to, for example {@code provider} with the provider's ID. The type is
 * a short lower-case code chosen by the owning module, never personal data.
 *
 * @param type the owning record's type, for example {@code provider} or {@code occurrence}
 * @param id the owning record's ID
 */
public record OwnerReference(String type, UUID id) {

	private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9_]{0,63}");

	public OwnerReference {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
		if (!TYPE.matcher(type).matches()) {
			throw new IllegalArgumentException("Owner type must match " + TYPE.pattern());
		}
	}

}
