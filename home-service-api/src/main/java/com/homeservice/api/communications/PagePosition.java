package com.homeservice.api.communications;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Where a page of contacts, tasks or timeline items ends: the last item's time ({@code occurredAt},
 * or {@code dueAt} for tasks) and ID. The next page starts after it.
 */
public record PagePosition(Instant at, UUID id) {

	public PagePosition {
		Objects.requireNonNull(at, "at");
		Objects.requireNonNull(id, "id");
	}

}
