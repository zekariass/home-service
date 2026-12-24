package com.homeservice.api.provider;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.DocumentLifecycle.Event;
import com.homeservice.api.provider.persistence.DocumentFileEntity;
import com.homeservice.api.provider.persistence.DocumentFileRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentEntity;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.StageRecordRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Document status changes shared by the document service, the record's offboarding and closure,
 * and the expiry timers: every one goes through {@link DocumentLifecycle#TABLE} and the status
 * history, in the caller's transaction, and runs the side effects of the result, so the table
 * and the effects cannot drift apart.
 */
@Component
class DocumentTransitions {

	private final ProviderDocumentRepository documents;

	private final DocumentFileRepository files;

	private final StageRecordRepository stages;

	private final DocumentExpiryTimers timers;

	private final ProviderRecords records;

	DocumentTransitions(ProviderDocumentRepository documents, DocumentFileRepository files,
			StageRecordRepository stages, DocumentExpiryTimers timers, ProviderRecords records) {
		this.documents = documents;
		this.files = files;
		this.stages = stages;
		this.timers = timers;
		this.records = records;
	}

	/**
	 * A transition applied, and the stored files its {@code delete-files} effect released: the
	 * caller deletes them from storage after the commit, never inside the transaction.
	 */
	record Applied(TransitionResult<ProviderDocumentStatus, Event> result, List<UUID> filesToDelete) {
	}

	/**
	 * Applies the event, stores the new status with its history entry, and runs the result's side
	 * effects. Set a document's new dates before verifying it: its timers are scheduled from them.
	 */
	Applied apply(ProviderDocumentEntity document, Event event, Actor actor, DocumentLifecycle.Context context,
			String source, @Nullable String reason) {
		TransitionResult<ProviderDocumentStatus, Event> result = ProviderRecords.apply(DocumentLifecycle.TABLE,
				document.getStatus(), event, actor, context);
		document.changeStatus(result.to());
		this.records.recordTransition(DocumentLifecycle.RECORD_TYPE, document.id(), result, source, reason);
		List<UUID> filesToDelete = new ArrayList<>();
		for (SideEffect effect : result.sideEffects()) {
			if (effect.equals(DocumentLifecycle.SCHEDULE_EXPIRY_TIMERS)) {
				this.timers.schedule(document, this.records.settings().documentExpiryWarningDays(),
						this.records.timeZone(), this.records.now());
			}
			else if (effect.equals(DocumentLifecycle.CANCEL_EXPIRY_TIMERS)) {
				this.timers.cancel(document.id());
			}
			else if (effect.equals(DocumentLifecycle.DELETE_FILES)) {
				filesToDelete.addAll(discardFiles(document.id()));
			}
			else if (effect.equals(DocumentLifecycle.PUBLISH_ELIGIBILITY_CHANGED)) {
				this.records.findOptional(document.getProviderId()).ifPresent(this.records::publishEligibilityChanged);
			}
			else {
				throw new IllegalStateException("No handler for side effect " + effect);
			}
		}
		return new Applied(result, List.copyOf(filesToDelete));
	}

	/**
	 * Withdraws the record's open documents (system, on offboarding and closure), cancels every
	 * document timer of the record, and returns the stored files to delete after the commit.
	 */
	List<UUID> endRecord(UUID providerId, String reason) {
		List<UUID> storedFiles = new ArrayList<>();
		for (ProviderDocumentEntity document : this.documents.findByProviderIdOrderByIdDesc(providerId)) {
			if (document.getStatus().isOpen()) {
				storedFiles.addAll(apply(document, Event.WITHDRAW, Actor.system(ProviderRecords.SYSTEM_NAME),
						DocumentLifecycle.Context.READY, ProviderRecords.SYSTEM_SOURCE, reason)
					.filesToDelete());
				document.review(ProviderActor.SYSTEM, this.records.now(), reason, null);
			}
			this.timers.cancel(document.id());
		}
		return storedFiles;
	}

	/** Marks a withdrawn document's files rejected and returns their stored files to delete. */
	private List<UUID> discardFiles(UUID documentId) {
		List<UUID> storedFiles = new ArrayList<>();
		for (DocumentFileEntity file : this.files.findByDocumentIdOrderByCreatedAtAscIdAsc(documentId)) {
			if (file.getStatus() != DocumentFileStatus.REJECTED) {
				file.markRejected();
				storedFiles.add(file.getStoredFileId());
			}
		}
		return storedFiles;
	}

	/**
	 * Cancels the timers of a document no PASSED stage rests on any more, unless it is the
	 * provider's VERIFIED document of its kind, whose timers stay (provider.yaml, "Document expiry").
	 */
	void releaseTimersIfUnused(@Nullable UUID documentId) {
		if (documentId == null) {
			return;
		}
		this.documents.findById(documentId).ifPresent(document -> {
			boolean current = document.getStatus() == ProviderDocumentStatus.VERIFIED;
			if (!current && !this.stages.existsByDocumentIdAndOutcome(documentId, StageOutcome.PASSED)) {
				this.timers.cancel(documentId);
			}
		});
	}

	/** Whether a PASSED stage rests on the document. */
	boolean backsAPassedStage(UUID documentId) {
		return this.stages.existsByDocumentIdAndOutcome(documentId, StageOutcome.PASSED);
	}

}
