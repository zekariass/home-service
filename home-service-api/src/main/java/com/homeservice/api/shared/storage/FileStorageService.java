package com.homeservice.api.shared.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.storage.FileAccessEvent.Outcome;
import com.homeservice.api.shared.storage.ObjectStore.ObjectTooLargeException;
import com.homeservice.api.shared.storage.ObjectStore.PresignedUpload;
import com.homeservice.api.shared.storage.StorageProperties.PurposeRules;
import com.homeservice.api.shared.storage.UploadRejectedException.Reason;

/**
 * Stores files in the private bucket, validates them, issues short-lived download URLs through
 * the {@link FileAccessPolicy}, and deletes them when their retention ends.
 * <p>
 * Works in the caller's market scope ({@link MarketScope}) and never enters one: every method
 * throws {@link MarketScopeRequiredException} without a current market, and files of other
 * markets are never found.
 * <p>
 * Two ways in: {@link #store} takes the bytes through the API and validates them before anything
 * is written; {@link #requestUpload} lets a client upload straight to the store with a presigned
 * URL bound to the declared SHA-256, after which {@link #completeUpload} validates the object
 * and only then makes it available.
 * <p>
 * No method holds a database transaction open across a call to the object store. Each write to
 * {@code stored_files} is its own transaction, guarded by the row's optimistic-lock version, and
 * the writes are ordered so that a failure leaves at worst an object the retention job deletes,
 * never a downloadable file that wasn't validated, nor an available file without its object:
 * deletion first claims the row ({@link FileStatus#DELETING}), and only then deletes the object.
 * <p>
 * <b>Never call it inside a transaction.</b> Those guarantees rest on each row write committing
 * on its own: inside a caller's transaction that rolls back, {@link #store} would lose the row but
 * keep the object (an orphaned document no job finds), and {@link #delete} would leave an
 * available file whose object is gone. So every method except {@link #find} throws
 * {@link IllegalStateException} when a transaction is active. Call it before or after your own
 * transaction, and keep the returned file ID in your own records.
 */
public class FileStorageService {

	/** Metric: files the retention job failed to purge (they are retried with back-off). */
	static final String PURGE_FAILURES_METRIC = "home_service.storage.purge.failures";

	/** Metric: files the retention job purged. */
	static final String PURGED_METRIC = "home_service.storage.purge.deleted";

	/** First retry delay after a failed purge; it doubles per attempt, up to {@link #MAX_PURGE_BACKOFF}. */
	static final Duration FIRST_PURGE_BACKOFF = Duration.ofMinutes(15);

	static final Duration MAX_PURGE_BACKOFF = Duration.ofDays(1);

	private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-fA-F]{64}");

	private static final Logger log = LoggerFactory.getLogger(FileStorageService.class);

	private final StoredFileRepository files;

	private final ObjectStore objects;

	private final StorageProperties properties;

	private final Clock clock;

	private final FileAccessPolicy accessPolicy;

	private final FileAccessRecorder accessRecorder;

	private final Counter purgeFailures;

	private final Counter purged;

	FileStorageService(StoredFileRepository files, ObjectStore objects, StorageProperties properties, Clock clock,
			FileAccessPolicy accessPolicy, FileAccessRecorder accessRecorder, MeterRegistry meters) {
		this.files = files;
		this.objects = objects;
		this.properties = properties;
		this.clock = clock;
		this.accessPolicy = accessPolicy;
		this.accessRecorder = accessRecorder;
		this.purgeFailures = Counter.builder(PURGE_FAILURES_METRIC)
			.description("Stored files the retention job failed to purge")
			.register(meters);
		this.purged = Counter.builder(PURGED_METRIC).description("Stored files the retention job purged").register(meters);
	}

	/**
	 * Validates and stores a file uploaded through the API. At most the purpose's maximum size is
	 * read from {@code content}.
	 * @throws UploadRejectedException if the file breaks the purpose's rules; nothing is stored
	 */
	public StoredFile store(NewFile file, InputStream content) {
		requireScopeOutsideTransaction();
		PurposeRules rules = this.properties.rulesFor(file.purpose());
		FileContentType declared = checkDeclaration(file, rules);
		byte[] bytes = readAtMost(file, content, rules.maxSize().toBytes());
		FileContentType detected = checkContent(file, declared, bytes);
		byte[] sha256 = sha256(bytes);
		String sha256Hex = HexFormat.of().formatHex(sha256);

		// The row is written first, as pending, so that an object never exists without a row that
		// the retention job can find. If the upload or the final update fails, the file stays
		// pending and is purged as an abandoned upload.
		StoredFileEntity entity = this.files.saveAndFlush(newEntity(file, detected, bytes.length, sha256Hex));
		try {
			this.objects.put(entity.storageKey(), bytes, detected, sha256);
		}
		catch (RuntimeException ex) {
			deleteQuietly(entity);
			throw ex;
		}
		entity.markAvailable(detected, bytes.length, sha256Hex);
		entity = this.files.saveAndFlush(entity);
		log.info("Stored file {} (purpose {}, classification {}, {} bytes)", entity.getId(), file.purpose(),
				file.classification(), bytes.length);
		return entity.toStoredFile();
	}

	/**
	 * Creates a pending file and a presigned URL the client uploads it to. The signature fixes the
	 * declared content type, exact size and SHA-256, so the URL can only ever write that content.
	 * @param sha256Hex the SHA-256 of the content the client will upload, hex
	 * @throws UploadRejectedException if the declaration breaks the purpose's rules
	 */
	public UploadSlot requestUpload(NewFile file, long sizeBytes, String sha256Hex) {
		requireScopeOutsideTransaction();
		PurposeRules rules = this.properties.rulesFor(file.purpose());
		FileContentType declared = checkDeclaration(file, rules);
		if (sizeBytes <= 0) {
			throw reject(file, Reason.EMPTY);
		}
		if (sizeBytes > rules.maxSize().toBytes()) {
			throw reject(file, Reason.TOO_LARGE);
		}
		if (!SHA256_HEX.matcher(sha256Hex).matches()) {
			throw reject(file, Reason.INVALID_CHECKSUM);
		}
		String checksum = sha256Hex.toLowerCase(Locale.ROOT);
		StoredFileEntity entity = this.files.saveAndFlush(newEntity(file, declared, sizeBytes, checksum));
		PresignedUpload upload = this.objects.presignPut(entity.storageKey(), this.properties.uploadUrlExpiry(),
				declared, sizeBytes, HexFormat.of().parseHex(checksum));
		log.info("Issued upload URL for file {} (purpose {}, classification {})", entity.getId(), file.purpose(),
				file.classification());
		return new UploadSlot(entity.toStoredFile().id(), upload.url(), upload.signedHeaders());
	}

	/**
	 * Validates a file uploaded with {@link #requestUpload} and makes it available. Calling it
	 * again for an available file returns it unchanged.
	 * @throws StoredFileNotFoundException if there is no pending or available file with this ID
	 * in the current market
	 * @throws UploadRejectedException if the content breaks the purpose's rules or doesn't match
	 * the declared checksum (the object is deleted and the file rejected), if the upload window
	 * ({@code abandoned-upload-after}) has passed ({@link Reason#UPLOAD_EXPIRED}), or if nothing
	 * was uploaded yet ({@link Reason#NOT_UPLOADED}; in both cases the file stays pending)
	 * @throws OptimisticLockingFailureException if the file was claimed for deletion meanwhile;
	 * it is then never made available
	 */
	public StoredFile completeUpload(UUID fileId) {
		requireScopeOutsideTransaction();
		StoredFileEntity entity = this.files.findById(fileId).orElseThrow(() -> new StoredFileNotFoundException(fileId));
		if (entity.status() == FileStatus.AVAILABLE) {
			return entity.toStoredFile();
		}
		if (entity.status() != FileStatus.PENDING) {
			throw new StoredFileNotFoundException(fileId);
		}
		StoredFile pending = entity.toStoredFile();
		NewFile declaration = new NewFile(pending.owner(), pending.purpose(), pending.classification(),
				entity.contentType().mediaType());
		Instant abandonedBefore = this.clock.instant().minus(this.properties.abandonedUploadAfter());
		if (!pending.createdAt().isAfter(abandonedBefore)) {
			throw reject(declaration, Reason.UPLOAD_EXPIRED);
		}
		PurposeRules rules = this.properties.rulesFor(entity.purpose());
		try {
			byte[] bytes = this.objects.read(entity.storageKey(), rules.maxSize().toBytes())
				.orElseThrow(() -> reject(declaration, Reason.NOT_UPLOADED));
			if (bytes.length != entity.sizeBytes()) {
				throw reject(declaration, Reason.SIZE_MISMATCH);
			}
			FileContentType detected = checkContent(declaration, entity.contentType(), bytes);
			String sha256Hex = HexFormat.of().formatHex(sha256(bytes));
			if (!sha256Hex.equals(entity.checksumSha256())) {
				throw reject(declaration, Reason.CHECKSUM_MISMATCH);
			}
			entity.markAvailable(detected, bytes.length, sha256Hex);
			// Fails on the version check if a purge or delete claimed the file meanwhile.
			StoredFileEntity saved = this.files.saveAndFlush(entity);
			log.info("Completed upload of file {} ({} bytes)", fileId, bytes.length);
			return saved.toStoredFile();
		}
		catch (ObjectTooLargeException ex) {
			rejectUploaded(entity);
			throw reject(declaration, Reason.TOO_LARGE);
		}
		catch (UploadRejectedException ex) {
			if (ex.reason() != Reason.NOT_UPLOADED) {
				rejectUploaded(entity);
			}
			throw ex;
		}
	}

	/**
	 * The file's metadata, if it exists in the current market. The only method that may be called
	 * inside a transaction: it reads, and touches neither the object store nor any row.
	 */
	public Optional<StoredFile> find(UUID fileId) {
		MarketScope.require();
		return this.files.findById(fileId).map(StoredFileEntity::toStoredFile);
	}

	/**
	 * A short-lived download URL, if the {@link FileAccessPolicy} allows it. For a sensitive or
	 * child-or-elderly file, the request is recorded with the {@link FileAccessRecorder} whether it
	 * is granted or denied, and a granted URL is returned only after it was recorded.
	 * @throws StoredFileNotFoundException if there is no available file with this ID in the
	 * current market, or its retention date has passed
	 * @throws FileAccessDeniedException if the policy refuses
	 */
	public PresignedUrl issueDownloadUrl(FileAccessRequest request, UUID fileId) {
		requireScopeOutsideTransaction();
		Instant now = this.clock.instant();
		StoredFileEntity entity = this.files.findById(fileId)
			.filter(candidate -> candidate.status() == FileStatus.AVAILABLE)
			.filter(candidate -> candidate.retentionUntil().isAfter(now))
			.orElseThrow(() -> new StoredFileNotFoundException(fileId));
		StoredFile file = entity.toStoredFile();
		boolean recorded = file.classification().isAccessRecorded();

		if (!this.accessPolicy.mayIssueDownloadUrl(file, request)) {
			if (recorded) {
				this.accessRecorder.record(accessEvent(file, request, Outcome.DENIED, null));
			}
			log.info("Refused download URL for file {} (classification {})", fileId, file.classification());
			throw new FileAccessDeniedException(fileId);
		}
		PresignedUrl url = this.objects.presignGet(entity.storageKey(), this.properties.downloadUrlExpiry(),
				entity.contentType(), downloadName(entity));
		if (recorded) {
			this.accessRecorder.record(accessEvent(file, request, Outcome.GRANTED, url.expiresAt()));
		}
		return url;
	}

	/**
	 * Deletes the file's object and marks it deleted. Deleting a deleted file does nothing.
	 * @throws OptimisticLockingFailureException if the file changed meanwhile (for example an
	 * upload was just completed); retry
	 */
	public void delete(UUID fileId) {
		requireScopeOutsideTransaction();
		StoredFileEntity entity = this.files.findById(fileId).orElseThrow(() -> new StoredFileNotFoundException(fileId));
		if (entity.deletedAt() != null) {
			return;
		}
		deleteClaimed(claim(entity));
		log.info("Deleted file {}", fileId);
	}

	/**
	 * Retention (Design §15.5): in the current market, deletes the objects of up to {@code limit}
	 * files whose retention date has passed, of presigned uploads abandoned for longer than
	 * {@code abandoned-upload-after}, and of deletions left unfinished, and marks them deleted.
	 * The metadata row is kept, without the content. Not scheduled here: the durable timers of
	 * P0.10 call it once per market, inside that market's scope (AGENTS.md section 6).
	 * <p>
	 * A file that fails is logged, counted ({@value #PURGE_FAILURES_METRIC}) and skipped until its
	 * next attempt, with back-off from {@link #FIRST_PURGE_BACKOFF} to {@link #MAX_PURGE_BACKOFF},
	 * so a file that keeps failing can't block the others.
	 * @return how many files were deleted
	 */
	public int purgeExpired(int limit) {
		requireScopeOutsideTransaction();
		Instant now = this.clock.instant();
		List<StoredFileEntity> due = this.files.findDueForDeletion(now,
				now.minus(this.properties.abandonedUploadAfter()), FileStatus.PENDING, FileStatus.DELETING,
				Limit.of(limit));
		int deleted = 0;
		for (StoredFileEntity entity : due) {
			try {
				deleteClaimed(claim(entity));
				deleted++;
			}
			catch (OptimisticLockingFailureException ex) {
				// Changed meanwhile (for example an upload was completed): re-evaluated next run.
				log.info("File {} changed during the retention purge; it is re-evaluated on the next run",
						entity.getId());
			}
			catch (RuntimeException ex) {
				this.purgeFailures.increment();
				log.warn("Could not purge file {}; it is retried later", entity.getId(), ex);
				recordPurgeFailure(Objects.requireNonNull(entity.getId()), now);
			}
		}
		this.purged.increment(deleted);
		if (deleted > 0) {
			log.info("Retention purge deleted {} files", deleted);
		}
		return deleted;
	}

	/**
	 * Every entry point except {@link #find}: a market scope is required, and no transaction may be
	 * active (see the class documentation).
	 */
	private static void requireScopeOutsideTransaction() {
		MarketScope.require();
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("FileStorageService must not be called inside a transaction: its "
					+ "database writes must commit independently of the caller's so that a rollback can never "
					+ "orphan an object or leave an available file without its object");
		}
	}

	/**
	 * Claims the file for deletion before its object is touched. The save checks the row's
	 * version, so a concurrent {@link #completeUpload} either finished first (and the claim fails
	 * here) or fails itself: an available file never loses its object.
	 */
	private StoredFileEntity claim(StoredFileEntity entity) {
		if (entity.status() == FileStatus.DELETING) {
			return entity;
		}
		entity.markDeleting();
		return this.files.saveAndFlush(entity);
	}

	private void deleteClaimed(StoredFileEntity claimed) {
		this.objects.delete(claimed.storageKey());
		claimed.markDeleted(this.clock.instant());
		this.files.saveAndFlush(claimed);
	}

	private void recordPurgeFailure(UUID fileId, Instant now) {
		try {
			this.files.findById(fileId).ifPresent(current -> {
				Duration backoff = FIRST_PURGE_BACKOFF.multipliedBy(1L << Math.min(current.purgeAttempts(), 16));
				current.recordPurgeFailure(now.plus(backoff.compareTo(MAX_PURGE_BACKOFF) > 0 ? MAX_PURGE_BACKOFF : backoff));
				this.files.saveAndFlush(current);
			});
		}
		catch (RuntimeException ex) {
			log.warn("Could not record the failed purge of file {}", fileId, ex);
		}
	}

	private FileContentType checkDeclaration(NewFile file, PurposeRules rules) {
		if (!file.classification().isAtLeast(rules.minimumClassification())) {
			throw reject(file, Reason.CLASSIFICATION_TOO_LOW);
		}
		return FileContentType.fromMediaType(file.declaredContentType())
			.filter(rules.allowedContentTypes()::contains)
			.orElseThrow(() -> reject(file, Reason.CONTENT_TYPE_NOT_ALLOWED));
	}

	/** Detects the type from the bytes; it must be the declared one, and allowed. */
	private FileContentType checkContent(NewFile file, FileContentType declared, byte[] bytes) {
		if (bytes.length == 0) {
			throw reject(file, Reason.EMPTY);
		}
		FileContentType detected;
		try {
			detected = ContentInspector.inspect(bytes);
		}
		catch (UploadRejectedException ex) {
			throw reject(file, ex.reason());
		}
		if (detected != declared) {
			throw reject(file, Reason.CONTENT_TYPE_MISMATCH);
		}
		return detected;
	}

	private StoredFileEntity newEntity(NewFile file, FileContentType contentType, long sizeBytes, String sha256Hex) {
		Instant retentionUntil = this.clock.instant().plus(this.properties.retention().periodFor(file.classification()));
		return new StoredFileEntity(file, contentType, sizeBytes, sha256Hex, newStorageKey(file.classification()),
				retentionUntil);
	}

	/**
	 * A random key, unrelated to the file ID, its owner or anything the client sent. The
	 * classification prefix lets bucket lifecycle and access rules differ per classification.
	 */
	private static String newStorageKey(FileClassification classification) {
		return classification.name().toLowerCase(Locale.ROOT).replace('_', '-') + "/" + UUID.randomUUID();
	}

	/** A neutral name for the downloaded file, for example {@code police-clearance-<id>.pdf}. */
	private static String downloadName(StoredFileEntity entity) {
		return entity.purpose().name().toLowerCase(Locale.ROOT).replace('_', '-') + "-" + entity.getId() + "."
				+ entity.contentType().extension();
	}

	private void rejectUploaded(StoredFileEntity entity) {
		// The object goes first: a rejected row must never point at content that still exists.
		this.objects.delete(entity.storageKey());
		entity.markRejected(this.clock.instant());
		this.files.saveAndFlush(entity);
	}

	/** After a failed upload; if even this fails, the pending file is purged as abandoned. */
	private void deleteQuietly(StoredFileEntity entity) {
		try {
			deleteClaimed(claim(entity));
		}
		catch (RuntimeException ex) {
			log.warn("Could not clean up file {} after a failed upload; it is purged as abandoned", entity.getId(), ex);
		}
	}

	private static UploadRejectedException reject(NewFile file, Reason reason) {
		log.info("Rejected file (purpose {}, classification {}): {}", file.purpose(), file.classification(), reason);
		return new UploadRejectedException(reason);
	}

	private FileAccessEvent accessEvent(StoredFile file, FileAccessRequest request, Outcome outcome,
			@Nullable Instant urlExpiresAt) {
		return new FileAccessEvent(file.id(), file.marketId(), file.purpose(), file.classification(), file.owner(),
				request.actingAs(), outcome, this.clock.instant(), urlExpiresAt);
	}

	private static byte[] readAtMost(NewFile file, InputStream content, long maxBytes) {
		try {
			byte[] bytes = content.readNBytes(Math.toIntExact(maxBytes + 1));
			if (bytes.length > maxBytes) {
				throw reject(file, Reason.TOO_LARGE);
			}
			return bytes;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static byte[] sha256(byte[] bytes) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(bytes);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is required on every Java platform", ex);
		}
	}

}
