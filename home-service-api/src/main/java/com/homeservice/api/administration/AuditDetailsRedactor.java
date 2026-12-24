package com.homeservice.api.administration;

import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Hook that removes or masks values in an audit entry's details before they are stored and
 * hashed. Every Spring bean of this type runs, in {@link org.springframework.core.annotation.Order
 * order}, on every {@link AuditLog#append}. A module adds one when its actions carry values that
 * must not be kept, and masks them with {@link #REDACTED}.
 * <p>
 * The administration module provides a built-in redactor that masks credential-like keys (for
 * example {@code password}, {@code token}, {@code otp}) at any depth.
 */
@FunctionalInterface
public interface AuditDetailsRedactor {

	/** The value a redacted entry gets. */
	String REDACTED = "[REDACTED]";

	/**
	 * Returns the details to keep. {@code details} is a mutable copy of plain JSON values (maps,
	 * lists, strings, numbers, booleans and nulls); a redactor may change it in place and return it.
	 * @param record the action being audited
	 * @param details its details so far
	 */
	Map<String, @Nullable Object> redact(AuditRecord record, Map<String, @Nullable Object> details);

}
