package com.homeservice.api.booking;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * The latest clarification question of a request, and the customer's reply once given.
 *
 * @param message the operator's question
 * @param requestedAt when it was asked
 * @param response the customer's reply
 * @param respondedAt when they replied
 */
public record ClarificationView(String message, Instant requestedAt, @Nullable String response,
		@Nullable Instant respondedAt) {

	@Override
	public String toString() {
		return "ClarificationView[requestedAt=" + this.requestedAt + "]";
	}

}
