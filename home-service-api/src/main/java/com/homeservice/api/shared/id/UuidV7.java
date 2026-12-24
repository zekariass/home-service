package com.homeservice.api.shared.id;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.id.uuid.UuidVersion7Strategy;

/**
 * UUIDv7 (RFC 9562) values: a 48-bit Unix timestamp in milliseconds followed by random bits, so
 * IDs sort in creation order and index well. This delegates to the same generator Hibernate uses
 * for entity IDs ({@code @UuidGenerator(style = VERSION_7)}), which also keeps IDs generated
 * within the same millisecond in order.
 * <p>
 * The timestamp comes from the system clock, not the application {@code Clock}: an ID records
 * when it was made, and fixing time in a test must not produce duplicate or out-of-order IDs.
 */
public final class UuidV7 {

	private UuidV7() {
	}

	/** A new UUIDv7. */
	public static UUID next() {
		return UuidVersion7Strategy.INSTANCE.generateUuid(null);
	}

	/** Whether the UUID is an RFC 9562 version 7 UUID. */
	public static boolean isVersion7(UUID id) {
		return id.version() == 7 && id.variant() == 2;
	}

	/**
	 * The creation time encoded in a UUIDv7, to the millisecond.
	 * @throws IllegalArgumentException if the UUID is not version 7
	 */
	public static Instant timestampOf(UUID id) {
		if (!isVersion7(id)) {
			throw new IllegalArgumentException("Not a UUIDv7: " + id);
		}
		return Instant.ofEpochMilli(id.getMostSignificantBits() >>> 16);
	}

}
