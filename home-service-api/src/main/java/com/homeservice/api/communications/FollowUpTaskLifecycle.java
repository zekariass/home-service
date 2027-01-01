package com.homeservice.api.communications;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The follow-up task status domain (communications.yaml FOLLOW-UP TASKS): created OPEN by staff (or,
 * later, by another module as SYSTEM), then completed by staff. COMPLETED is final. A reassignment is
 * not a status change. The created entry of a task's history is written with {@code
 * StatusChange.created}, event {@link #CREATED_EVENT}.
 */
public final class FollowUpTaskLifecycle {

	/** The record type of follow-up tasks in the status history. */
	public static final String RECORD_TYPE = "communications.follow-up-task";

	/** The event of a task's first history entry. */
	public static final String CREATED_EVENT = "CREATE";

	public enum Event {

		COMPLETE

	}

	/** The table has no guards, so its context carries nothing. */
	public record Context() {

		public static final Context NONE = new Context();

	}

	public static final TransitionTable<FollowUpTaskStatus, Event, Context> TABLE = TransitionTable
		.builder("communications-follow-up-task", FollowUpTaskStatus.class, Event.class, Context.class)
		.transition(FollowUpTaskStatus.OPEN, Event.COMPLETE, FollowUpTaskStatus.COMPLETED)
		.allowedActors(ActorType.STAFF)
		.add()
		.build();

	private FollowUpTaskLifecycle() {
	}

}
