package com.homeservice.api.communications;

import org.jspecify.annotations.Nullable;

/**
 * The outcome of {@link NotificationService#dispatch}.
 *
 * @param outcome what happened
 * @param notification the notification, new or the one dispatched before for the same event, type
 *     and recipient; {@code null} only when the outcome is {@link Outcome#NO_CHANNEL}
 */
public record DispatchResult(Outcome outcome, @Nullable NotificationView notification) {

	/** What a dispatch did. */
	public enum Outcome {

		/** A new notification, with one {@code PENDING} delivery per channel, was queued. */
		DISPATCHED,

		/** The same event, type and recipient had been dispatched before; nothing new was queued. */
		ALREADY_DISPATCHED,

		/**
		 * None of the channels the type has a template on is one the recipient gets (for example a
		 * customer who turned off the only channel of an ordinary notice). Nothing was saved, so a
		 * later dispatch of the same event, after a change of preferences or templates, is sent.
		 */
		NO_CHANNEL

	}

	/** Whether this call queued a new notification. */
	public boolean newlyDispatched() {
		return outcome == Outcome.DISPATCHED;
	}

}
