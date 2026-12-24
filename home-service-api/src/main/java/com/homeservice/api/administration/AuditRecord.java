package com.homeservice.api.administration;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * An administrative or financial action to append to the {@link AuditLog}.
 *
 * @param actor who did it
 * @param action what was done, lower case with dots, for example {@code refund.approved}
 * @param targetType the kind of record it was done to, for example {@code billing.invoice}
 * @param targetId that record's ID
 * @param marketId the record's market, or {@code null} for a platform-wide action (for example a
 * staff role change)
 * @param details facts worth keeping, such as amounts or the old and new value. They are
 * serialised to JSON after every {@link AuditDetailsRedactor} has run. Never pass personal data
 * that the action does not need.
 */
public record AuditRecord(Actor actor, String action, String targetType, String targetId, @Nullable UUID marketId,
		Map<String, ?> details) {

	public AuditRecord {
		Objects.requireNonNull(actor, "actor");
		Names.dotted(action, "action", "refund.approved");
		Names.dotted(targetType, "targetType", "billing.invoice");
		Names.notBlank(targetId, "targetId");
		details = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(details, "details")));
	}

}
