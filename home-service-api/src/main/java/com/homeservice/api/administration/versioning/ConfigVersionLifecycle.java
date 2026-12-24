package com.homeservice.api.administration.versioning;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The lifecycle of a configuration version (Design §5.6), as a transition table for the shared
 * state-machine engine. {@link ConfigVersions} applies every status change through
 * {@link #TABLE}.
 *
 * <pre>
 *            PUBLISH (approval not required)
 *   DRAFT ───────────────────────────────────────────► PUBLISHED ──ARCHIVE──► ARCHIVED
 *     │  └─SUBMIT_FOR_APPROVAL─► PENDING_APPROVAL ─APPROVE─┘  (not currently active)
 *     │                               │
 *  DISCARD                          REJECT
 *     ▼                               ▼
 *  DISCARDED                       REJECTED
 * </pre>
 *
 * A new version starts as {@code DRAFT} (event {@code CREATE}), or, when it is imported from
 * another environment, as {@code PENDING_APPROVAL} (event {@code IMPORT}). Only a draft can be
 * edited, and an edit is not a status change.
 */
public final class ConfigVersionLifecycle {

	/** The record type of versions in the status history and the audit log. */
	public static final String RECORD_TYPE = "config.version";

	/** The status of a configuration version. */
	public enum Status {

		/** Being edited. The only status in which content can change. */
		DRAFT,

		/** Submitted, or imported, and waiting for a second staff member to approve it. */
		PENDING_APPROVAL,

		/**
		 * Published: immutable, and active from its effective time until a later published
		 * version takes over. Before its effective time it is scheduled.
		 */
		PUBLISHED,

		/**
		 * Withdrawn from use after it was superseded, or cancelled before it took effect. Still
		 * readable, by ID and by reference, for good.
		 */
		ARCHIVED,

		/** Refused by the approver. Kept for the record; a new draft can start from it. */
		REJECTED,

		/** A draft abandoned before it was published. Kept for the record. */
		DISCARDED

	}

	/** What can happen to a configuration version. */
	public enum Event {

		/** Publish a draft directly, active from the requested time. */
		PUBLISH,

		/** Send a draft for maker-checker approval, with the requested effective time. */
		SUBMIT_FOR_APPROVAL,

		/** A second staff member approves: the version is published. */
		APPROVE,

		/**
		 * Refuse a version awaiting approval. Any staff member may, including its maker, who
		 * withdraws it this way: maker-checker guards the approval, not the refusal.
		 */
		REJECT,

		/** Withdraw a published version that is not active right now. */
		ARCHIVE,

		/** Abandon a draft. */
		DISCARD

	}

	/**
	 * The facts the guards read, worked out by {@link ConfigVersions} before it applies an event.
	 *
	 * @param approvalRequired the version's {@link ConfigType} requires approval to publish
	 * @param actorIsMaker the actor created, last edited, submitted or imported the version
	 * @param currentlyActive the version is the one in effect now
	 */
	public record Context(boolean approvalRequired, boolean actorIsMaker, boolean currentlyActive) {

	}

	public static final Guard<Context> APPROVAL_NOT_REQUIRED = Guard.of("approval-not-required",
			context -> !context.approvalRequired());

	public static final Guard<Context> APPROVER_IS_NOT_MAKER = Guard.of("approver-is-not-maker",
			context -> !context.actorIsMaker());

	public static final Guard<Context> NOT_CURRENTLY_ACTIVE = Guard.of("not-currently-active",
			context -> !context.currentlyActive());

	/** Side effect of every publication: owning modules may react to it (for example caches). */
	public static final SideEffect VERSION_PUBLISHED = SideEffect.named("config-version-published");

	/**
	 * Side effect of archiving: listeners learn that a superseded version was retired, or that a
	 * scheduled one was cancelled before it took effect.
	 */
	public static final SideEffect VERSION_ARCHIVED = SideEffect.named("config-version-archived");

	public static final TransitionTable<Status, Event, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, Status.class, Event.class, Context.class)
		.transition(Status.DRAFT, Event.PUBLISH, Status.PUBLISHED)
		.guard(APPROVAL_NOT_REQUIRED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.sideEffects(VERSION_PUBLISHED)
		.add()
		.transition(Status.DRAFT, Event.SUBMIT_FOR_APPROVAL, Status.PENDING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(Status.DRAFT, Event.DISCARD, Status.DISCARDED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(Status.PENDING_APPROVAL, Event.APPROVE, Status.PUBLISHED)
		.guard(APPROVER_IS_NOT_MAKER)
		.allowedActors(ActorType.STAFF)
		.sideEffects(VERSION_PUBLISHED)
		.add()
		.transition(Status.PENDING_APPROVAL, Event.REJECT, Status.REJECTED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(Status.PUBLISHED, Event.ARCHIVE, Status.ARCHIVED)
		.guard(NOT_CURRENTLY_ACTIVE)
		.allowedActors(ActorType.STAFF)
		.sideEffects(VERSION_ARCHIVED)
		.add()
		.build();

	private ConfigVersionLifecycle() {
	}

}
