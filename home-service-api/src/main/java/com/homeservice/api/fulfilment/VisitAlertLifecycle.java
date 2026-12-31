package com.homeservice.api.fulfilment;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The visit alert transition table (fulfilment.yaml, "Visit alert"). An alert is raised OPEN by the
 * system, its first history entry; then:
 * <pre>
 * | From         | Event       | To           | Actors        |
 * | OPEN         | ACKNOWLEDGE | ACKNOWLEDGED | STAFF         |
 * | OPEN         | RESOLVE     | RESOLVED     | STAFF, SYSTEM |
 * | ACKNOWLEDGED | RESOLVE     | RESOLVED     | STAFF, SYSTEM |
 * </pre>
 * RESOLVED is final. Staff resolve with an outcome the alert's kind allows
 * ({@link VisitAlertOutcome#allowedForStaff}); the system when the condition ends (a late provider
 * checking in, a check-in decided, the occurrence closed).
 */
final class VisitAlertLifecycle {

	enum Event {

		ACKNOWLEDGE, RESOLVE

	}

	/** The guards read nothing. */
	record Context() {

		static final Context NONE = new Context();

	}

	static final TransitionTable<VisitAlertStatus, Event, Context> TABLE = TransitionTable
		.builder("fulfilment.visit-alert", VisitAlertStatus.class, Event.class, Context.class)
		.transition(VisitAlertStatus.OPEN, Event.ACKNOWLEDGE, VisitAlertStatus.ACKNOWLEDGED)
		.allowedActors(STAFF)
		.add()
		.transition(VisitAlertStatus.OPEN, Event.RESOLVE, VisitAlertStatus.RESOLVED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(VisitAlertStatus.ACKNOWLEDGED, Event.RESOLVE, VisitAlertStatus.RESOLVED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.build();

	private VisitAlertLifecycle() {
	}

}
