package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The provider document status domain (provider.yaml, "Provider document"). The guards are
 * checked first by the service, which answers 422 with the matching error code; the table keeps
 * them so that no other path can skip them.
 */
public final class DocumentLifecycle {

	/** The record type of provider documents in the status history. */
	public static final String RECORD_TYPE = "provider.document";

	public enum Event {

		SUBMIT, VERIFY, REJECT, WITHDRAW, SUPERSEDE, REVOKE, EXPIRE

	}

	/**
	 * @param hasAvailableFile at least one file passed the storage checks
	 * @param hasPendingFile an upload is open
	 * @param expiryNotPassed the document's {@code expiresOn}, if any, is today or later in the market
	 */
	public record Context(boolean hasAvailableFile, boolean hasPendingFile, boolean expiryNotPassed) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true, false, true);

	}

	/** Verifying a document with an expiry schedules its expiry timers. */
	public static final SideEffect SCHEDULE_EXPIRY_TIMERS = SideEffect.named("schedule-expiry-timers");

	/** Revoking a document, or withdrawing one, ends its timers and deletes uploads. */
	public static final SideEffect CANCEL_EXPIRY_TIMERS = SideEffect.named("cancel-expiry-timers");

	public static final SideEffect DELETE_FILES = SideEffect.named("delete-files");

	public static final SideEffect PUBLISH_ELIGIBILITY_CHANGED = SideEffect.named("publish-eligibility-changed");

	public static final TransitionTable<ProviderDocumentStatus, Event, Context> TABLE = TransitionTable
		.builder("provider-document", ProviderDocumentStatus.class, Event.class, Context.class)
		.transition(ProviderDocumentStatus.AWAITING_FILES, Event.SUBMIT, ProviderDocumentStatus.PENDING_REVIEW)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF)
		.guard(Guard.of("files-ready", context -> context.hasAvailableFile() && !context.hasPendingFile()))
		.add()
		.transition(ProviderDocumentStatus.PENDING_REVIEW, Event.VERIFY, ProviderDocumentStatus.VERIFIED)
		.allowedActors(ActorType.STAFF)
		.guard(Guard.of("expiry-not-passed", Context::expiryNotPassed))
		.sideEffects(SCHEDULE_EXPIRY_TIMERS)
		.add()
		.transition(ProviderDocumentStatus.PENDING_REVIEW, Event.REJECT, ProviderDocumentStatus.REJECTED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(ProviderDocumentStatus.AWAITING_FILES, Event.WITHDRAW, ProviderDocumentStatus.WITHDRAWN)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF, ActorType.SYSTEM)
		.sideEffects(DELETE_FILES)
		.add()
		.transition(ProviderDocumentStatus.PENDING_REVIEW, Event.WITHDRAW, ProviderDocumentStatus.WITHDRAWN)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.sideEffects(DELETE_FILES)
		.add()
		.transition(ProviderDocumentStatus.VERIFIED, Event.SUPERSEDE, ProviderDocumentStatus.SUPERSEDED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(ProviderDocumentStatus.VERIFIED, Event.REVOKE, ProviderDocumentStatus.REVOKED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(CANCEL_EXPIRY_TIMERS, PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.transition(ProviderDocumentStatus.VERIFIED, Event.EXPIRE, ProviderDocumentStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(PUBLISH_ELIGIBILITY_CHANGED)
		.add()
		.build();

	private DocumentLifecycle() {
	}

}
