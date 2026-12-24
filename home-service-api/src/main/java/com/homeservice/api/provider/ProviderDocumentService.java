package com.homeservice.api.provider;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.markets.IdTypeView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.DocumentLifecycle.Event;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.provider.persistence.DocumentFileEntity;
import com.homeservice.api.provider.persistence.DocumentFileRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentEntity;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries;
import com.homeservice.api.provider.persistence.ProviderQueries.DocumentCursor;
import com.homeservice.api.provider.persistence.ProviderQueries.DocumentKey;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.storage.FileClassification;
import com.homeservice.api.shared.storage.FileStorageService;
import com.homeservice.api.shared.storage.NewFile;
import com.homeservice.api.shared.storage.OwnerReference;
import com.homeservice.api.shared.storage.StoredFile;
import com.homeservice.api.shared.storage.UploadRejectedException;
import com.homeservice.api.shared.storage.UploadSlot;

/**
 * Provider documents (Design §7.2, §7.3 steps 4 to 7, §8.3, §12.4): their files in P0.16's
 * private storage, classified SENSITIVE, their review, and the expiry timers of verified ones.
 * Every status change goes through {@link DocumentLifecycle#TABLE}. Verification, revocation and
 * withdrawal lock the provider record (without bumping its version), so they never run at the
 * same time as each other or a stage outcome of the same provider. Storage is never called
 * inside a transaction: the methods that touch it run their own transactions around the call.
 */
@Service
public class ProviderDocumentService {

	private static final Logger log = LoggerFactory.getLogger(ProviderDocumentService.class);

	/** The owner type of document files in storage. */
	static final String FILE_OWNER_TYPE = "provider_document";

	/**
	 * At most this many PENDING or AVAILABLE files per document (front, back and extra pages), a
	 * limit of the API (provider.yaml ProviderDocumentKind, Q5).
	 */
	static final int MAX_FILES = 4;

	private final ProviderDocumentRepository documents;

	private final DocumentFileRepository files;

	private final ProviderRepository providers;

	private final ProviderQueries queries;

	private final ProviderRecords records;

	private final DocumentTransitions transitions;

	private final DocumentExpiryTimers timers;

	private final MarketService markets;

	private final FileStorageService storage;

	private final ProviderProperties properties;

	private final TransactionTemplate transactions;

	ProviderDocumentService(ProviderDocumentRepository documents, DocumentFileRepository files,
			ProviderRepository providers, ProviderQueries queries, ProviderRecords records,
			DocumentTransitions transitions, DocumentExpiryTimers timers, MarketService markets,
			FileStorageService storage, ProviderProperties properties, PlatformTransactionManager transactionManager) {
		this.documents = documents;
		this.files = files;
		this.providers = providers;
		this.queries = queries;
		this.records = records;
		this.transitions = transitions;
		this.timers = timers;
		this.markets = markets;
		this.storage = storage;
		this.properties = properties;
		this.transactions = new TransactionTemplate(transactionManager);
	}

	// Reads

	/** Every document of the provider, newest first, under the withholding rules. */
	@Transactional
	public ProviderDocumentList listForProvider(UUID providerId, ProviderAccess access, Actor viewer) {
		ProviderEntity provider = this.records.find(providerId);
		List<ProviderDocumentEntity> visible = this.documents.findByProviderIdOrderByIdDesc(providerId)
			.stream()
			.filter(document -> access.maySee(document.getKind()))
			.toList();
		return new ProviderDocumentList(views(visible, Map.of(providerId, provider), access, viewer), null,
				withheldFromLists(access));
	}

	/**
	 * The document queues: by default those awaiting review, oldest submission first; with
	 * {@code expiresBefore}, verified documents expiring before that date, soonest first.
	 * @throws ProviderActionForbiddenException for a vetting {@code kind} without the vetting permission
	 */
	@Transactional
	public ProviderDocumentList queue(@Nullable Collection<ProviderDocumentStatus> statuses,
			@Nullable ProviderDocumentKind kind, @Nullable LocalDate expiresBefore, @Nullable String cursor, int limit,
			ProviderAccess access, Actor viewer) {
		if (kind != null && !access.maySee(kind)) {
			throw new ProviderActionForbiddenException("provider.view-vetting-details");
		}
		Collection<ProviderDocumentStatus> shown = (statuses != null && !statuses.isEmpty()) ? statuses
				: EnumSet.of((expiresBefore != null) ? ProviderDocumentStatus.VERIFIED
						: ProviderDocumentStatus.PENDING_REVIEW);
		Set<ProviderDocumentKind> kinds = EnumSet.noneOf(ProviderDocumentKind.class);
		for (ProviderDocumentKind candidate : ProviderDocumentKind.values()) {
			if ((kind == null || kind == candidate) && access.maySee(candidate)) {
				kinds.add(candidate);
			}
		}
		List<DocumentKey> keys = this.queries.findDocumentKeys(shown, kinds, expiresBefore, decodeCursor(cursor),
				limit + 1);
		boolean more = keys.size() > limit;
		List<DocumentKey> page = more ? keys.subList(0, limit) : keys;
		Map<UUID, ProviderDocumentEntity> byId = this.documents.findByIdIn(page.stream().map(DocumentKey::id).toList())
			.stream()
			.collect(Collectors.toMap(ProviderDocumentEntity::id, Function.identity()));
		List<ProviderDocumentEntity> ordered = page.stream().map(key -> byId.get(key.id())).filter(Objects::nonNull).toList();
		Map<UUID, ProviderEntity> owners = this.providers
			.findAllById(ordered.stream().map(ProviderDocumentEntity::getProviderId).distinct().toList())
			.stream()
			.collect(Collectors.toMap(ProviderEntity::id, Function.identity()));
		String next = more ? encodeCursor(page.get(page.size() - 1)) : null;
		return new ProviderDocumentList(views(ordered, owners, access, viewer), next, withheldFromLists(access));
	}

	/** One document; a vetting document is not found without the vetting permission. */
	@Transactional
	public ProviderDocumentView get(UUID documentId, ProviderAccess access, Actor viewer) {
		ProviderDocumentEntity document = visible(documentId, access);
		return view(document, access, viewer);
	}

	// Creating and uploading

	/**
	 * A new document in AWAITING_FILES. {@code idTypeCode} must be one of the market's ID types.
	 * @throws ProviderStateConflictException for a closed or offboarded record
	 */
	@Transactional
	public ProviderDocumentView create(UUID providerId, NewProviderDocument input, Actor actor,
			ProviderAccess access) {
		if (!access.mayHandle(input.kind())) {
			throw new ProviderActionForbiddenException(
					input.kind().isVetting() ? "provider.manage-vetting" : "provider.manage-pipeline");
		}
		ProviderEntity provider = this.records.find(providerId);
		if (!provider.getStatus().isOpen()) {
			throw new ProviderStateConflictException("The record is " + provider.getStatus());
		}
		List<InputError> errors = new ArrayList<>();
		requireVettingProcessing(input.kind(), "/kind", errors);
		if (input.idTypeCode() != null && this.markets.findActiveIdTypes()
			.stream()
			.map(IdTypeView::code)
			.noneMatch(input.idTypeCode()::equals)) {
			errors.add(new InputError("/idTypeCode", "unknown_id_type"));
		}
		ProviderService.throwIfAny(errors);
		ProviderDocumentEntity document = this.documents.save(new ProviderDocumentEntity(providerId, input.kind(),
				input.idTypeCode(), input.documentNumber(), input.issuedOn(), input.expiresOn(), ProviderActor.of(actor)));
		this.records.recordCreated(DocumentLifecycle.RECORD_TYPE, document.id(), ProviderDocumentStatus.AWAITING_FILES,
				"create", actor, ProviderRecords.STAFF_SOURCE, null);
		this.documents.flush();
		return view(document, access, actor);
	}

	/**
	 * A presigned upload for a new file of the document, only while it is AWAITING_FILES. Not
	 * transactional: storage is called between two transactions.
	 * @throws ProviderInvalidInputException {@code too_many_files}, or the storage rules
	 * ({@code file_too_large}, {@code content_type_not_allowed})
	 */
	public FileUploadView requestUpload(UUID documentId, FileDeclaration declaration, Actor actor,
			ProviderAccess access) {
		ProviderDocumentKind kind = inTransaction(() -> {
			ProviderDocumentEntity document = handled(documentId, access);
			requireAwaitingFiles(document);
			long open = this.files.findByDocumentIdOrderByCreatedAtAscIdAsc(documentId)
				.stream()
				.filter(file -> file.getStatus() != DocumentFileStatus.REJECTED)
				.count();
			if (open >= MAX_FILES) {
				throw new ProviderInvalidInputException("", "too_many_files");
			}
			return document.getKind();
		});
		UploadSlot slot;
		try {
			slot = this.storage.requestUpload(new NewFile(new OwnerReference(FILE_OWNER_TYPE, documentId),
					kind.purpose(), FileClassification.SENSITIVE, declaration.contentType()), declaration.sizeBytes(),
					declaration.sha256());
		}
		catch (UploadRejectedException ex) {
			throw new ProviderInvalidInputException(pointerOf(ex.reason()), codeOf(ex.reason()));
		}
		try {
			DocumentFileEntity file = inTransaction(() -> {
				requireAwaitingFiles(handled(documentId, access));
				return this.files.save(new DocumentFileEntity(documentId, slot.fileId(), declaration.contentType(),
						declaration.sizeBytes(), slot.url().expiresAt()));
			});
			return new FileUploadView(fileView(file), slot.url().uri(), slot.requiredHeaders(), slot.url().expiresAt());
		}
		catch (RuntimeException ex) {
			deleteQuietly(slot.fileId());
			throw ex;
		}
	}

	/**
	 * Checks an uploaded file's content (P0.16) and makes it AVAILABLE, only while the document is
	 * AWAITING_FILES (409 otherwise, and the content is discarded). Completing an AVAILABLE file
	 * again changes nothing.
	 * @throws ProviderDocumentNotFoundException if the file is not one of this document's
	 * @throws ProviderInvalidInputException if the content failed the storage checks (the file is
	 * then REJECTED), or nothing was uploaded yet or the upload window passed (it stays PENDING)
	 */
	public ProviderDocumentView completeUpload(UUID documentId, UUID fileId, Actor actor, ProviderAccess access) {
		DocumentFileEntity pending = inTransaction(() -> {
			ProviderDocumentEntity document = handled(documentId, access);
			DocumentFileEntity file = fileOf(document, fileId);
			if (file.getStatus() == DocumentFileStatus.PENDING && document.getStatus() != ProviderDocumentStatus.AWAITING_FILES) {
				file.markRejected();
			}
			return file;
		});
		if (pending.getStatus() == DocumentFileStatus.REJECTED) {
			deleteQuietly(pending.getStoredFileId());
			return inTransaction(() -> {
				ProviderDocumentEntity document = handled(documentId, access);
				requireAwaitingFiles(document);
				throw new ProviderInvalidInputException("", "file_rejected");
			});
		}
		if (pending.getStatus() == DocumentFileStatus.AVAILABLE) {
			return inTransaction(() -> view(handled(documentId, access), access, actor));
		}
		StoredFile stored;
		try {
			stored = this.storage.completeUpload(pending.getStoredFileId());
		}
		catch (UploadRejectedException ex) {
			boolean stillPending = ex.reason() == UploadRejectedException.Reason.NOT_UPLOADED
					|| ex.reason() == UploadRejectedException.Reason.UPLOAD_EXPIRED;
			if (!stillPending) {
				inTransaction(() -> {
					fileOf(handled(documentId, access), fileId).markRejected();
					return null;
				});
			}
			throw new ProviderInvalidInputException("", codeOf(ex.reason()));
		}
		ProviderDocumentView completed = inTransaction(() -> {
			ProviderDocumentEntity document = handled(documentId, access);
			DocumentFileEntity file = fileOf(document, fileId);
			if (document.getStatus() != ProviderDocumentStatus.AWAITING_FILES) {
				file.markRejected();
				return null;
			}
			if (file.getStatus() == DocumentFileStatus.PENDING) {
				file.markAvailable(this.records.now());
			}
			this.files.flush();
			return view(document, access, actor);
		});
		if (completed == null) {
			deleteQuietly(stored.id());
			throw new ProviderStateConflictException("The document no longer takes files");
		}
		return completed;
	}

	// Review

	/**
	 * AWAITING_FILES to PENDING_REVIEW: needs at least one AVAILABLE file and no open upload.
	 */
	@Transactional
	public ProviderDocumentView submit(UUID documentId, long lockVersion, Actor actor, ProviderAccess access) {
		ProviderDocumentEntity document = handled(documentId, access);
		ProviderRecords.requireVersion(document, lockVersion);
		List<DocumentFileEntity> documentFiles = this.files.findByDocumentIdOrderByCreatedAtAscIdAsc(documentId);
		boolean pending = documentFiles.stream().anyMatch(file -> file.getStatus() == DocumentFileStatus.PENDING);
		boolean available = documentFiles.stream().anyMatch(file -> file.getStatus() == DocumentFileStatus.AVAILABLE);
		DocumentLifecycle.Context context = new DocumentLifecycle.Context(available, pending, true);
		if (document.getStatus() == ProviderDocumentStatus.AWAITING_FILES && (pending || !available)) {
			throw new ProviderInvalidInputException("", pending ? "file_pending" : "file_required");
		}
		this.transitions.apply(document, Event.SUBMIT, actor, context, ProviderRecords.STAFF_SOURCE, null);
		document.submit(this.records.now());
		this.documents.flush();
		return view(document, access, actor);
	}

	/**
	 * PENDING_REVIEW to VERIFIED, under the provider lock. When the provider has another VERIFIED
	 * document of the kind, the one with the later {@code expiresOn} is kept (Q6): the other becomes
	 * SUPERSEDED, and verifying one that expires earlier is refused (409). With an
	 * {@code expiresOn}, both expiry timers are scheduled. A stage is not moved onto the document.
	 * @param issuedOn the date as printed, replacing the one entered at upload when given
	 * @param expiresOn likewise
	 * @throws ProviderInvalidInputException {@code expiry_passed}, {@code vetting_processing_disabled}
	 */
	@Transactional
	public ProviderDocumentView verify(UUID documentId, long lockVersion, @Nullable LocalDate issuedOn,
			@Nullable LocalDate expiresOn, @Nullable String note, Actor actor, ProviderAccess access) {
		ProviderDocumentEntity document = reviewed(documentId, access);
		this.records.lock(document.getProviderId());
		ProviderRecords.requireVersion(document, lockVersion);
		LocalDate newIssuedOn = (issuedOn != null) ? issuedOn : document.getIssuedOn();
		LocalDate newExpiresOn = (expiresOn != null) ? expiresOn : document.getExpiresOn();
		boolean expiryNotPassed = newExpiresOn == null || !newExpiresOn.isBefore(this.records.today());
		List<InputError> errors = new ArrayList<>();
		if (document.getStatus() == ProviderDocumentStatus.PENDING_REVIEW) {
			requireVettingProcessing(document.getKind(), "", errors);
			if (!expiryNotPassed) {
				errors.add(new InputError("/expiresOn", "expiry_passed"));
			}
		}
		ProviderService.throwIfAny(errors);
		DocumentLifecycle.Context context = new DocumentLifecycle.Context(true, false, expiryNotPassed);
		ProviderRecords.apply(DocumentLifecycle.TABLE, document.getStatus(), Event.VERIFY, actor, context);
		ProviderDocumentEntity current = this.documents
			.findByProviderIdAndKindAndStatus(document.getProviderId(), document.getKind(), ProviderDocumentStatus.VERIFIED)
			.orElse(null);
		if (current != null) {
			if (expiryKey(newExpiresOn).isBefore(expiryKey(current.getExpiresOn()))) {
				throw new ProviderStateConflictException("A verified document of the kind expires later");
			}
			// Supersede first: the unique index allows one VERIFIED document per kind.
			this.transitions.apply(current, Event.SUPERSEDE, Actor.system(ProviderRecords.SYSTEM_NAME),
					DocumentLifecycle.Context.READY, ProviderRecords.SYSTEM_SOURCE, null);
			this.documents.flush();
			this.transitions.releaseTimersIfUnused(current.id());
		}
		document.changeDates(newIssuedOn, newExpiresOn);
		this.transitions.apply(document, Event.VERIFY, actor, context, ProviderRecords.STAFF_SOURCE, null);
		document.review(ProviderActor.of(actor), this.records.now(), note, null);
		this.timers.schedule(document, this.records.settings().documentExpiryWarningDays(), this.records.timeZone(),
				this.records.now());
		this.records.recordAction(actor, "provider.document.verified", DocumentLifecycle.RECORD_TYPE, document.id(),
				Map.of("kind", document.getKind().name()));
		this.documents.flush();
		return view(document, access, actor);
	}

	/**
	 * PENDING_REVIEW to REJECTED, with an internal reason and a message the provider sees, and
	 * publishes {@link ProviderDocumentRejected} for the notification.
	 */
	@Transactional
	public ProviderDocumentView reject(UUID documentId, long lockVersion, String reason, String messageToProvider,
			Actor actor, ProviderAccess access) {
		ProviderDocumentEntity document = reviewed(documentId, access);
		ProviderRecords.requireVersion(document, lockVersion);
		this.transitions.apply(document, Event.REJECT, actor, DocumentLifecycle.Context.READY,
				ProviderRecords.STAFF_SOURCE, reason);
		document.review(ProviderActor.of(actor), this.records.now(), reason, messageToProvider);
		this.records.recordAction(actor, "provider.document.rejected", DocumentLifecycle.RECORD_TYPE, document.id(),
				Map.of("kind", document.getKind().name()));
		this.records.publish(new ProviderDocumentRejected(UuidV7.next(), MarketScope.require(), document.getProviderId(),
				document.id()));
		this.documents.flush();
		return view(document, access, actor);
	}

	/**
	 * AWAITING_FILES or PENDING_REVIEW to WITHDRAWN, under the provider lock; its files are deleted
	 * from storage after the commit. Not transactional itself.
	 */
	public ProviderDocumentView withdraw(UUID documentId, long lockVersion, String reason, Actor actor,
			ProviderAccess access) {
		record Withdrawn(ProviderDocumentView view, List<UUID> storedFiles) {
		}
		Withdrawn withdrawn = inTransaction(() -> {
			ProviderDocumentEntity document = handled(documentId, access);
			this.records.lock(document.getProviderId());
			ProviderRecords.requireVersion(document, lockVersion);
			this.transitions.apply(document, Event.WITHDRAW, actor, DocumentLifecycle.Context.READY,
					ProviderRecords.STAFF_SOURCE, reason);
			document.review(ProviderActor.of(actor), this.records.now(), reason, null);
			List<UUID> storedFiles = this.transitions.discardFiles(document.id());
			this.timers.cancel(document.id());
			this.documents.flush();
			return new Withdrawn(view(document, access, actor), storedFiles);
		});
		withdrawn.storedFiles().forEach(this::deleteQuietly);
		return withdrawn.view();
	}

	/**
	 * VERIFIED to REVOKED, final, under the provider lock: every stage resting on it is no longer
	 * satisfied, its timers are cancelled, and {@link ProviderEligibilityChanged} is published.
	 * OPEN-QUESTION (P1.B0-C, Q28; https://github.com/zekariass/home-service/pull/44): what the
	 * provider is told is not settled. Placeholder: no notification, no message to the provider.
	 */
	@Transactional
	public ProviderDocumentView revoke(UUID documentId, long lockVersion, String reason, Actor actor,
			ProviderAccess access) {
		ProviderDocumentEntity document = reviewed(documentId, access);
		ProviderEntity provider = this.records.lock(document.getProviderId());
		ProviderRecords.requireVersion(document, lockVersion);
		this.transitions.apply(document, Event.REVOKE, actor, DocumentLifecycle.Context.READY,
				ProviderRecords.STAFF_SOURCE, reason);
		document.review(ProviderActor.of(actor), this.records.now(), reason, null);
		this.timers.cancel(document.id());
		this.records.recordAction(actor, "provider.document.revoked", DocumentLifecycle.RECORD_TYPE, document.id(),
				Map.of("kind", document.getKind().name()));
		this.records.publishEligibilityChanged(provider);
		this.documents.flush();
		return view(document, access, actor);
	}

	/**
	 * Applies a system event (SUPERSEDE, EXPIRE) to a document, as the module's own reactions do.
	 * For tests of the transition table.
	 */
	@Transactional
	ProviderDocumentView applySystemEvent(UUID documentId, Event event, Actor actor) {
		ProviderDocumentEntity document = this.documents.findById(documentId)
			.orElseThrow(() -> new ProviderDocumentNotFoundException(documentId));
		this.transitions.apply(document, event, actor, DocumentLifecycle.Context.READY, ProviderRecords.SYSTEM_SOURCE,
				null);
		this.documents.flush();
		return view(document, ProviderAccess.BACKEND, null);
	}

	// Access

	private ProviderDocumentEntity visible(UUID documentId, ProviderAccess access) {
		ProviderDocumentEntity document = this.documents.findById(documentId)
			.orElseThrow(() -> new ProviderDocumentNotFoundException(documentId));
		if (!access.maySee(document.getKind())) {
			throw new ProviderDocumentNotFoundException(documentId);
		}
		return document;
	}

	/** A document the caller may create, upload to, submit or withdraw. */
	private ProviderDocumentEntity handled(UUID documentId, ProviderAccess access) {
		ProviderDocumentEntity document = visible(documentId, access);
		if (!access.mayHandle(document.getKind())) {
			throw new ProviderActionForbiddenException(
					document.getKind().isVetting() ? "provider.manage-vetting" : "provider.manage-pipeline");
		}
		return document;
	}

	/** A document the caller may verify, reject or revoke. */
	private ProviderDocumentEntity reviewed(UUID documentId, ProviderAccess access) {
		ProviderDocumentEntity document = visible(documentId, access);
		if (!access.mayReview(document.getKind())) {
			throw new ProviderActionForbiddenException(
					document.getKind().isVetting() ? "provider.manage-vetting" : "provider.view-identity-documents");
		}
		return document;
	}

	private DocumentFileEntity fileOf(ProviderDocumentEntity document, UUID fileId) {
		return this.files.findById(fileId)
			.filter(file -> file.getDocumentId().equals(document.id()))
			.orElseThrow(() -> new ProviderDocumentNotFoundException(fileId));
	}

	private static void requireAwaitingFiles(ProviderDocumentEntity document) {
		if (document.getStatus() != ProviderDocumentStatus.AWAITING_FILES) {
			throw new ProviderStateConflictException("The document is " + document.getStatus());
		}
	}

	/** OPEN-QUESTION (P1.B0-C, Q27): vetting documents are refused unless processing is enabled. */
	private void requireVettingProcessing(ProviderDocumentKind kind, String pointer, List<InputError> errors) {
		if (kind.isVetting() && !this.properties.vettingProcessingEnabled()) {
			errors.add(new InputError(pointer, "vetting_processing_disabled"));
		}
	}

	private static LocalDate expiryKey(@Nullable LocalDate expiresOn) {
		return (expiresOn == null) ? LocalDate.MAX : expiresOn;
	}

	// Views

	private static List<WithheldSection> withheldFromLists(ProviderAccess access) {
		List<WithheldSection> withheld = new ArrayList<>();
		if (!access.viewVettingDetails()) {
			withheld.add(WithheldSection.VETTING_DETAILS);
		}
		if (!access.viewIdentityDocuments()) {
			withheld.add(WithheldSection.IDENTITY_DOCUMENT_NUMBERS);
		}
		return withheld;
	}

	private ProviderDocumentView view(ProviderDocumentEntity document, ProviderAccess access, @Nullable Actor viewer) {
		ProviderEntity provider = this.records.find(document.getProviderId());
		return views(List.of(document), Map.of(provider.id(), provider), access, viewer).get(0);
	}

	private List<ProviderDocumentView> views(List<ProviderDocumentEntity> rows, Map<UUID, ProviderEntity> owners,
			ProviderAccess access, @Nullable Actor viewer) {
		Map<UUID, List<DocumentFileView>> filesByDocument = new LinkedHashMap<>();
		if (!rows.isEmpty()) {
			this.files.findByDocumentIdInOrderByCreatedAtAscIdAsc(rows.stream().map(ProviderDocumentEntity::id).toList())
				.forEach(file -> filesByDocument.computeIfAbsent(file.getDocumentId(), id -> new ArrayList<>())
					.add(fileView(file)));
		}
		List<ProviderDocumentView> views = new ArrayList<>();
		for (ProviderDocumentEntity document : rows) {
			boolean identity = document.getKind() == ProviderDocumentKind.IDENTITY_DOCUMENT;
			boolean numberWithheld = identity && !access.viewIdentityDocuments();
			String number = numberWithheld ? null : document.getDocumentNumber();
			if (viewer != null && (document.getKind().isVetting() || number != null)) {
				this.records.recordAccess(viewer,
						document.getKind().isVetting() ? "provider.vetting-details.read"
								: "provider.identity-document-number.read",
						DocumentLifecycle.RECORD_TYPE, document.id(), Map.of("kind", document.getKind().name()));
			}
			views.add(new ProviderDocumentView(document.id(), document.getProviderId(),
					ProviderRecords.required(owners.get(document.getProviderId())).getReference(), document.getKind(),
					document.getIdTypeCode(), number, document.getIssuedOn(), document.getExpiresOn(),
					document.getStatus(), filesByDocument.getOrDefault(document.id(), List.of()), document.getCreatedBy(),
					ProviderRecords.required(document.getCreatedAt()), document.getSubmittedAt(), document.getReviewedBy(),
					document.getReviewedAt(), document.getReviewNote(), document.getMessageToProvider(),
					document.getExpiryWarningAt(),
					numberWithheld ? List.of(WithheldSection.IDENTITY_DOCUMENT_NUMBERS) : List.of(),
					document.getVersion()));
		}
		return views;
	}

	private static DocumentFileView fileView(DocumentFileEntity file) {
		boolean rejected = file.getStatus() == DocumentFileStatus.REJECTED;
		return new DocumentFileView(file.id(), file.getStatus(), rejected ? null : file.getContentType(),
				rejected ? null : file.getSizeBytes(), file.getUploadedAt());
	}

	// Plumbing

	private <T> T inTransaction(java.util.function.Supplier<T> work) {
		return this.transactions.execute(status -> work.get());
	}

	private void deleteQuietly(UUID storedFileId) {
		try {
			this.storage.delete(storedFileId);
		}
		catch (RuntimeException ex) {
			// The retention job deletes abandoned files; only the exception class is logged.
			log.warn("Could not delete a provider document file: {}", ex.getClass().getName());
		}
	}

	private static String codeOf(UploadRejectedException.Reason reason) {
		return switch (reason) {
			case TOO_LARGE -> "file_too_large";
			case CONTENT_TYPE_NOT_ALLOWED -> "content_type_not_allowed";
			case NOT_UPLOADED -> "file_not_uploaded";
			case UPLOAD_EXPIRED -> "upload_expired";
			default -> "file_rejected";
		};
	}

	private static String pointerOf(UploadRejectedException.Reason reason) {
		return switch (reason) {
			case TOO_LARGE, SIZE_MISMATCH, EMPTY -> "/sizeBytes";
			case CONTENT_TYPE_NOT_ALLOWED -> "/contentType";
			case INVALID_CHECKSUM -> "/sha256";
			default -> "";
		};
	}

	static String encodeCursor(DocumentKey key) {
		String raw = ((key.sortKey() == null) ? "" : key.sortKey()) + "|" + key.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable DocumentCursor decodeCursor(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			int bar = raw.lastIndexOf('|');
			if (bar < 0) {
				throw new InvalidCursorException();
			}
			String sortKey = raw.substring(0, bar);
			return new DocumentCursor(sortKey.isEmpty() ? null : sortKey, UUID.fromString(raw.substring(bar + 1)));
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidCursorException();
		}
	}

}
