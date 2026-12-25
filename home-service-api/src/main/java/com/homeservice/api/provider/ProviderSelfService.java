package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.provider.persistence.AvailabilityExceptionRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.provider.persistence.StageRecordEntity;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The provider app's operations on the signed-in provider's own record (provider.yaml
 * {@code /api/v1/provider/...}, the {@code My*} operations; Design §7.2). Every method takes the
 * signed-in provider account's ID and acts on that account's record: its open record (not
 * APPLICATION_CLOSED or OFFBOARDED), or, when none is open, its latest one. No method takes a
 * provider ID, and a document, exception or leave request of another record is answered as if it
 * did not exist (404). Before the account is linked to a record (provider.yaml Q10, which this
 * task leaves planned) every method answers 404 ({@link ProviderNotFoundException}).
 * <p>
 * The provider acts as {@code Actor.provider(accountId)}: their changes are recorded in the status
 * history and the AuditLog as the provider's, from the provider app. Responses built from these
 * views must leave out what staff see only: document numbers, reviewers, notes, reasons, staff IDs
 * and the home coordinates (which no view here holds). Works in the caller's market scope, which
 * for a provider is their account's.
 */
@Service
public class ProviderSelfService {

	private final ProviderRepository providers;

	private final ProviderRecords records;

	private final ProviderService providerService;

	private final ProviderDocumentService documents;

	private final ProviderDocumentRepository documentRows;

	private final ProviderAvailabilityService availability;

	private final AvailabilityExceptionRepository exceptionRows;

	private final ProviderLeaveService leave;

	ProviderSelfService(ProviderRepository providers, ProviderRecords records, ProviderService providerService,
			ProviderDocumentService documents, ProviderDocumentRepository documentRows,
			ProviderAvailabilityService availability, AvailabilityExceptionRepository exceptionRows,
			ProviderLeaveService leave) {
		this.providers = providers;
		this.records = records;
		this.providerService = providerService;
		this.documents = documents;
		this.documentRows = documentRows;
		this.availability = availability;
		this.exceptionRows = exceptionRows;
		this.leave = leave;
	}

	static Actor actor(UUID accountId) {
		return Actor.provider(accountId.toString());
	}

	/**
	 * The ID of the account's record: its open one, or else its latest one.
	 * @throws ProviderNotFoundException if no record is linked to the account
	 */
	@Transactional(readOnly = true)
	public UUID recordOf(UUID accountId) {
		List<ProviderEntity> linked = this.providers.findByAccountIdOrderByIdDesc(accountId);
		return linked.stream()
			.filter(provider -> provider.getStatus().isOpen())
			.findFirst()
			.or(() -> linked.stream().findFirst())
			.map(ProviderEntity::id)
			.orElseThrow(() -> new ProviderNotFoundException("No provider record is linked to the account"));
	}

	// Profile

	/** The record, its checks and, while APPLICANT, the stages still to go (provider.yaml MyProviderProfile). */
	@Transactional(readOnly = true)
	public OwnProfileView profile(UUID accountId) {
		return ownProfile(this.records.find(recordOf(accountId)));
	}

	/** Changes the fields given (provider.yaml MyProviderProfileChanges, Q9). */
	@Transactional
	public OwnProfileView updateProfile(UUID accountId, OwnProfileChanges changes) {
		UUID providerId = recordOf(accountId);
		this.providerService.updateOwn(providerId, changes, actor(accountId));
		return ownProfile(this.records.find(providerId));
	}

	private OwnProfileView ownProfile(ProviderEntity provider) {
		ProviderView view = this.records.view(provider, ProviderAccess.OWNER, null);
		if (provider.getStatus() != ProviderStatus.APPLICANT) {
			return new OwnProfileView(view, null);
		}
		Map<PipelineStage, StageRecordEntity> recorded = this.records.stagesOf(provider.id());
		List<OwnProfileView.ApplicationStage> stages = this.records.neededStages(provider)
			.stream()
			.map(stage -> new OwnProfileView.ApplicationStage(stage,
					recorded.get(stage) != null && recorded.get(stage).getOutcome() == StageOutcome.PASSED))
			.toList();
		return new OwnProfileView(view, stages);
	}

	// Documents

	/** The provider's own documents, newest first, every kind. */
	@Transactional
	public ProviderDocumentList documents(UUID accountId) {
		return this.documents.listForProvider(recordOf(accountId), ProviderAccess.OWNER, actor(accountId));
	}

	/** A new document of their own, AWAITING_FILES (409 once the record is closed or offboarded). */
	@Transactional
	public ProviderDocumentView createDocument(UUID accountId, NewProviderDocument input) {
		return this.documents.create(recordOf(accountId), input, actor(accountId), ProviderAccess.OWNER);
	}

	/** A presigned upload for a file of one of their own documents. Not transactional: storage is called. */
	public FileUploadView requestDocumentUpload(UUID accountId, UUID documentId, FileDeclaration declaration) {
		requireOwnDocument(accountId, documentId);
		return this.documents.requestUpload(documentId, declaration, actor(accountId), ProviderAccess.OWNER);
	}

	/** Completes an upload of one of their own documents. Not transactional: storage is called. */
	public ProviderDocumentView completeDocumentUpload(UUID accountId, UUID documentId, UUID fileId) {
		requireOwnDocument(accountId, documentId);
		return this.documents.completeUpload(documentId, fileId, actor(accountId), ProviderAccess.OWNER);
	}

	/** Submits one of their own documents for review. */
	@Transactional
	public ProviderDocumentView submitDocument(UUID accountId, UUID documentId, long lockVersion) {
		requireOwnDocument(accountId, documentId);
		return this.documents.submit(documentId, lockVersion, actor(accountId), ProviderAccess.OWNER);
	}

	/**
	 * Withdraws one of their own documents that is still AWAITING_FILES (409 for one already
	 * submitted, which only staff withdraw). Not transactional: storage is called after the commit.
	 */
	public ProviderDocumentView withdrawDocument(UUID accountId, UUID documentId, long lockVersion) {
		requireOwnDocument(accountId, documentId);
		return this.documents.withdraw(documentId, lockVersion, null, actor(accountId), ProviderAccess.OWNER);
	}

	private void requireOwnDocument(UUID accountId, UUID documentId) {
		UUID providerId = recordOf(accountId);
		boolean own = this.documentRows.findById(documentId)
			.map(document -> document.getProviderId().equals(providerId))
			.orElse(false);
		if (!own) {
			throw new ProviderDocumentNotFoundException(documentId);
		}
	}

	// Availability

	@Transactional(readOnly = true)
	public ProviderAvailabilityView availability(UUID accountId) {
		return this.availability.get(recordOf(accountId));
	}

	@Transactional
	public ProviderAvailabilityView replaceWeeklyPattern(UUID accountId, long lockVersion, List<WeeklySlot> slots) {
		return this.availability.replaceWeeklyPattern(recordOf(accountId), lockVersion, slots, actor(accountId));
	}

	@Transactional
	public ProviderAvailabilityView addException(UUID accountId, long lockVersion, LocalDate date, ExceptionKind kind,
			List<TimeSlot> slots) {
		return this.availability.addException(recordOf(accountId), lockVersion, date, kind, slots, actor(accountId));
	}

	@Transactional
	public ProviderAvailabilityView removeException(UUID accountId, UUID exceptionId, long lockVersion) {
		UUID providerId = recordOf(accountId);
		if (this.exceptionRows.findById(exceptionId).filter(row -> row.getProviderId().equals(providerId)).isEmpty()) {
			throw new AvailabilityExceptionNotFoundException(exceptionId);
		}
		return this.availability.removeException(providerId, exceptionId, lockVersion, actor(accountId));
	}

	// Leave

	@Transactional(readOnly = true)
	public LeaveRequestPage leaveRequests(UUID accountId, @Nullable String cursor, int limit) {
		return this.leave.listForProvider(recordOf(accountId), null, cursor, limit);
	}

	@Transactional
	public LeaveRequestView requestLeave(UUID accountId, LocalDate startsOn, LocalDate endsOn, @Nullable String note) {
		return this.leave.create(recordOf(accountId), startsOn, endsOn, note, actor(accountId));
	}

	/** Cancels one of their own requests: REQUESTED, or APPROVED before {@code startsOn} (409 otherwise). */
	@Transactional
	public LeaveRequestView cancelLeave(UUID accountId, UUID leaveRequestId, long lockVersion) {
		UUID providerId = recordOf(accountId);
		if (!this.leave.find(leaveRequestId).getProviderId().equals(providerId)) {
			throw new LeaveRequestNotFoundException(leaveRequestId);
		}
		return this.leave.cancel(leaveRequestId, lockVersion, null, null, actor(accountId));
	}

}
