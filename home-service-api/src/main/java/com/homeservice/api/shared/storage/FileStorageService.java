package com.homeservice.api.shared.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;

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
 * URL, after which {@link #completeUpload} validates the object and only then makes it available.
 * <p>
 * No method holds a database transaction open across a call to the object store. Each write to
 * {@code stored_file} is its own transaction, ordered so that a failure leaves at worst an object
 * the retention job deletes, never a downloadable file that wasn't validated.
 */
public class FileStorageService {

	private static final Logger log = LoggerFactory.getLogger(FileStorageService.class);

	private final StoredFileRepository files;

	private final ObjectStore objects;

	private final StorageProperties properties;

	private final Clock clock;

	private final FileAccessPolicy accessPolicy;

	private final FileAccessRecorder accessRecorder;

	FileStorageService(StoredFileRepository files, ObjectStore objects, StorageProperties properties, Clock clock,
			FileAccessPolicy accessPolicy, FileAccessRecorder accessRecorder) {
		this.files = files;
		this.objects = objects;
		this.properties = properties;
		this.clock = clock;
		this.accessPolicy = accessPolicy;
		this.accessRecorder = accessRecorder;
	}

	/**
	 * Validates and stores a file uploaded through the API. At most the purpose's maximum size is
	 * read from {@code content}.
	 * @throws UploadRejectedException if the file breaks the purpose's rules; nothing is stored
	 */
	public StoredFile store(NewFile file, InputStream content) {
		MarketScope.require();
		PurposeRules rules = this.properties.rulesFor(file.purpose());
		FileContentType declared = checkDeclaration(file, rules);
		byte[] bytes = readAtMost(file, content, rules.maxSize().toBytes());
		FileContentType detected = checkContent(file, declared, bytes);
		byte[] sha256 = sha256(bytes);

		// The row is written first, as pending, so that an object never exists without a row that
		// the retention job can find. If the upload or the final update fails, the file stays
		// pending and is purged as an abandoned upload.
		StoredFileEntity entity = this.files.saveAndFlush(newEntity(file, detected, bytes.length));
		try {
			this.objects.put(entity.storageKey(), bytes, detected, sha256);
		}
		catch (RuntimeException ex) {
			markDeletedQuietly(entity);
			throw ex;
		}
		entity.markAvailable(detected, bytes.length, HexFormat.of().formatHex(sha256));
		entity = this.files.saveAndFlush(entity);
		log.info("Stored file {} (purpose {}, classification {}, {} bytes)", entity.getId(), file.purpose(),
				file.classification(), bytes.length);
		return entity.toStoredFile();
	}

	/**
	 * Creates a pending file and a presigned URL the client uploads it to. The signature fixes the
	 * declared content type and exact size.
	 * @throws UploadRejectedException if the declaration breaks the purpose's rules
	 */
	public UploadSlot requestUpload(NewFile file, long sizeBytes) {
		MarketScope.require();
		PurposeRules rules = this.properties.rulesFor(file.purpose());
		FileContentType declared = checkDeclaration(file, rules);
		if (sizeBytes <= 0) {
			throw reject(file, Reason.EMPTY);
		}
		if (sizeBytes > rules.maxSize().toBytes()) {
			throw reject(file, Reason.TOO_LARGE);
		}
		StoredFileEntity entity = this.files.saveAndFlush(newEntity(file, declared, sizeBytes));
		PresignedUpload upload = this.objects.presignPut(entity.storageKey(), this.properties.uploadUrlExpiry(),
				declared, sizeBytes);
		log.info("Issued upload URL for file {} (purpose {}, classification {})", entity.getId(), file.purpose(),
				file.classification());
		return new UploadSlot(entity.toStoredFile().id(), upload.url(), upload.signedHeaders());
	}

	/**
	 * Validates a file uploaded with {@link #requestUpload} and makes it available. Calling it
	 * again for an available file returns it unchanged.
	 * @throws StoredFileNotFoundException if there is no pending or available file with this ID
	 * in the current market
	 * @throws UploadRejectedException if the content breaks the purpose's rules (the object is
	 * deleted and the file rejected), or nothing was uploaded yet ({@link Reason#NOT_UPLOADED},
	 * the file stays pending)
	 */
	public StoredFile completeUpload(UUID fileId) {
		MarketScope.require();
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
		PurposeRules rules = this.properties.rulesFor(entity.purpose());
		try {
			byte[] bytes = this.objects.read(entity.storageKey(), rules.maxSize().toBytes())
				.orElseThrow(() -> reject(declaration, Reason.NOT_UPLOADED));
			if (bytes.length != entity.sizeBytes()) {
				throw reject(declaration, Reason.SIZE_MISMATCH);
			}
			FileContentType detected = checkContent(declaration, entity.contentType(), bytes);
			entity.markAvailable(detected, bytes.length, HexFormat.of().formatHex(sha256(bytes)));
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

	/** The file's metadata, if it exists in the current market. */
	public Optional<StoredFile> find(UUID fileId) {
		MarketScope.require();
		return this.files.findById(fileId).map(StoredFileEntity::toStoredFile);
	}

	/**
	 * A short-lived download URL, if the {@link FileAccessPolicy} allows it. For a sensitive or
	 * child-or-elderly file, the request is recorded with the {@link FileAccessRecorder} whether it
	 * is granted or denied, and a granted URL is returned only after it was recorded.
	 * @throws StoredFileNotFoundException if there is no available file with this ID in the
	 * current market
	 * @throws FileAccessDeniedException if the policy refuses
	 */
	public PresignedUrl issueDownloadUrl(FileAccessRequest request, UUID fileId) {
		MarketScope.require();
		StoredFileEntity entity = this.files.findById(fileId)
			.filter(candidate -> candidate.status() == FileStatus.AVAILABLE)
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

	/** Deletes the file's object and marks it deleted. Deleting a deleted file does nothing. */
	public void delete(UUID fileId) {
		MarketScope.require();
		StoredFileEntity entity = this.files.findById(fileId).orElseThrow(() -> new StoredFileNotFoundException(fileId));
		if (entity.deletedAt() != null) {
			return;
		}
		this.objects.delete(entity.storageKey());
		entity.markDeleted(this.clock.instant());
		this.files.saveAndFlush(entity);
		log.info("Deleted file {}", fileId);
	}

	/**
	 * Retention (Design §15.5): in the current market, deletes the objects of up to {@code limit}
	 * files whose retention date has passed, and of presigned uploads abandoned for longer than
	 * {@code abandoned-upload-after}, and marks them deleted. The metadata row is kept, without
	 * the content. Not scheduled here: the durable timers of P0.10 call it once per market, inside
	 * that market's scope (AGENTS.md section 6). A file that fails is logged and retried on the
	 * next run.
	 * @return how many files were deleted
	 */
	public int purgeExpired(int limit) {
		MarketScope.require();
		Instant now = this.clock.instant();
		List<StoredFileEntity> due = this.files.findDueForDeletion(now,
				now.minus(this.properties.abandonedUploadAfter()), FileStatus.PENDING, Limit.of(limit));
		int deleted = 0;
		for (StoredFileEntity entity : due) {
			try {
				this.objects.delete(entity.storageKey());
				entity.markDeleted(now);
				this.files.saveAndFlush(entity);
				deleted++;
			}
			catch (RuntimeException ex) {
				log.warn("Could not purge file {}; it is retried on the next run", entity.getId(), ex);
			}
		}
		if (deleted > 0) {
			log.info("Retention purge deleted {} files", deleted);
		}
		return deleted;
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

	private StoredFileEntity newEntity(NewFile file, FileContentType contentType, long sizeBytes) {
		Instant now = this.clock.instant();
		Instant retentionUntil = now.plus(this.properties.retention().periodFor(file.classification()));
		return new StoredFileEntity(file, contentType, sizeBytes, newStorageKey(file.classification()),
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
	private void markDeletedQuietly(StoredFileEntity entity) {
		try {
			this.objects.delete(entity.storageKey());
			entity.markDeleted(this.clock.instant());
			this.files.saveAndFlush(entity);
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
