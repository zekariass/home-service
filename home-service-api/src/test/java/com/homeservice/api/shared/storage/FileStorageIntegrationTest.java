package com.homeservice.api.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.storage.FileAccessEvent.Outcome;
import com.homeservice.api.shared.storage.UploadRejectedException.Reason;

/**
 * File storage against a real S3-compatible store (RustFS in a container) and the real database.
 * Every test runs in the Ethiopia market's scope ({@link InEthiopia}). Tests that need a different
 * access policy or recorder build their own {@link FileStorageService} from the context's
 * repository, object store and clock, so the shared test context is unchanged.
 */
@IntegrationTest
@ExtendWith({ OutputCaptureExtension.class, InEthiopia.class })
class FileStorageIntegrationTest {

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final HttpClient http = HttpClient.newHttpClient();

	@Autowired
	FileStorageService storage;

	@Autowired
	StoredFileRepository repository;

	@Autowired
	ObjectStore objectStore;

	@Autowired
	StorageProperties properties;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	OwnerReference provider;

	@BeforeEach
	void setUp() {
		TestBucket.ensureExists(this.properties);
		this.provider = new OwnerReference("provider", UUID.randomUUID());
	}

	@AfterEach
	void cleanUp() {
		this.clock.useSystemTime();
		this.jdbc.sql("delete from stored_files where owner_id = :id").param("id", this.provider.id()).update();
	}

	@Test
	void storesTheSha256ChecksumOfTheContent() throws Exception {
		byte[] content = TestFiles.pdf();

		StoredFile stored = this.storage.store(newFile(FilePurpose.POLICE_CLEARANCE, FileClassification.SENSITIVE,
				"application/pdf"), new ByteArrayInputStream(content));

		String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		assertThat(stored.sha256()).isEqualTo(expected);
		assertThat(stored.status()).isEqualTo(FileStatus.AVAILABLE);
		assertThat(stored.contentType()).isEqualTo(FileContentType.PDF);
		assertThat(stored.sizeBytes()).isEqualTo(content.length);
		assertThat(this.jdbc.sql("select checksum_sha256 from stored_files where id = :id")
			.param("id", stored.id())
			.query(String.class)
			.single()).isEqualTo(expected);
	}

	@Test
	void storesTheObjectEncryptedUnderARandomKey() {
		StoredFile stored = storeNormalPhoto();

		String key = storageKey(stored.id());
		assertThat(key).startsWith("normal/")
			.doesNotContain(stored.id().toString())
			.doesNotContain(this.provider.id().toString());
		assertThat(this.objectStore.metadata(key)).hasValueSatisfying(metadata -> {
			assertThat(metadata.contentType()).isEqualTo("image/jpeg");
			assertThat(metadata.serverSideEncryption()).contains("AES256");
		});
	}

	@Test
	void theBucketIsNotPubliclyReadable() throws Exception {
		StoredFile stored = storeNormalPhoto();

		URI unsigned = URI.create(this.properties.endpoint() + "/" + this.properties.bucket() + "/"
				+ storageKey(stored.id()));

		assertThat(get(unsigned).statusCode()).isEqualTo(403);
	}

	@Test
	void theOwnerDownloadsANormalFileWithAShortLivedAttachmentUrl() throws Exception {
		byte[] content = TestFiles.jpeg();
		StoredFile stored = this.storage.store(newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL,
				"image/jpeg"), new ByteArrayInputStream(content));

		PresignedUrl url = this.storage.issueDownloadUrl(new FileAccessRequest(this.provider), stored.id());

		assertThat(url.uri().getQuery()).contains("X-Amz-Expires=300");
		assertThat(url.expiresAt()).isBetween(Instant.now().plusSeconds(240), Instant.now().plusSeconds(310));
		HttpResponse<byte[]> response = get(url.uri());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(content);
		assertThat(response.headers().firstValue("Content-Type")).contains("image/jpeg");
		assertThat(response.headers().firstValue("Content-Disposition")).hasValueSatisfying(
				disposition -> assertThat(disposition).startsWith("attachment").doesNotContain(this.provider.id().toString()));
	}

	@Test
	void anExpiredPresignedUrlIsRefused() throws Exception {
		StoredFile stored = storeNormalPhoto();
		// The signing time (X-Amz-Date) is truncated to the second, so a very short expiry can lapse
		// before the first request on a slow machine; 5 seconds leaves room for it.
		PresignedUrl url = this.objectStore.presignGet(storageKey(stored.id()), Duration.ofSeconds(5),
				FileContentType.JPEG, "file.jpg");
		assertThat(get(url.uri()).statusCode()).as("before expiry").isEqualTo(200);

		Thread.sleep(Duration.between(Instant.now(), url.expiresAt()).plusMillis(1500));

		HttpResponse<byte[]> response = get(url.uri());
		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(new String(response.body())).contains("expired");
	}

	@Test
	void aSensitiveFileGetsNoUrlWithoutPermissionAndTheAttemptIsLogged(CapturedOutput output) {
		StoredFile stored = this.storage.store(
				newFile(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png"),
				new ByteArrayInputStream(TestFiles.png()));

		// Even the owner: the default policy grants no sensitive file until P0.12 adds permissions.
		assertThatExceptionOfType(FileAccessDeniedException.class)
			.isThrownBy(() -> this.storage.issueDownloadUrl(new FileAccessRequest(this.provider), stored.id()));
		assertThat(output).contains("File access DENIED: file=" + stored.id());
	}

	@Test
	void aChildOrElderlyFileGetsNoUrlWithoutPermission() {
		StoredFile stored = this.storage.store(
				newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.CHILD_OR_ELDERLY, "image/jpeg"),
				new ByteArrayInputStream(TestFiles.jpeg()));

		assertThatExceptionOfType(FileAccessDeniedException.class)
			.isThrownBy(() -> this.storage.issueDownloadUrl(new FileAccessRequest(this.provider), stored.id()));
	}

	@Test
	void aPermittedSensitiveDownloadIsRecordedBeforeTheUrlIsReturned() throws Exception {
		List<FileAccessEvent> events = new ArrayList<>();
		OwnerReference staff = new OwnerReference("staff_user", UUID.randomUUID());
		FileStorageService permitting = service((file, request) -> true, events::add);
		StoredFile stored = permitting.store(newFile(FilePurpose.POLICE_CLEARANCE, FileClassification.SENSITIVE,
				"application/pdf"), new ByteArrayInputStream(TestFiles.pdf()));

		PresignedUrl url = permitting.issueDownloadUrl(new FileAccessRequest(staff), stored.id());

		assertThat(get(url.uri()).statusCode()).isEqualTo(200);
		assertThat(events).singleElement().satisfies(event -> {
			assertThat(event.fileId()).isEqualTo(stored.id());
			assertThat(event.outcome()).isEqualTo(Outcome.GRANTED);
			assertThat(event.actingAs()).isEqualTo(staff);
			assertThat(event.owner()).isEqualTo(this.provider);
			assertThat(event.urlExpiresAt()).isEqualTo(url.expiresAt());
		});
	}

	@Test
	void noUrlIsIssuedWhenTheAccessCannotBeRecorded() {
		FileStorageService unrecordable = service((file, request) -> true, event -> {
			throw new IllegalStateException("audit log unavailable");
		});
		StoredFile stored = unrecordable.store(newFile(FilePurpose.POLICE_CLEARANCE, FileClassification.SENSITIVE,
				"application/pdf"), new ByteArrayInputStream(TestFiles.pdf()));

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> unrecordable.issueDownloadUrl(new FileAccessRequest(this.provider), stored.id()));
	}

	@Test
	void aFileOfAnotherMarketIsNotFound() {
		StoredFile stored = storeNormalPhoto();
		assertThat(stored.marketId()).isEqualTo(InEthiopia.ETHIOPIA);

		MarketScope.run(UGANDA, () -> {
			assertThat(this.storage.find(stored.id())).isEmpty();
			assertThatExceptionOfType(StoredFileNotFoundException.class)
				.isThrownBy(() -> this.storage.issueDownloadUrl(new FileAccessRequest(this.provider), stored.id()));
			assertThatExceptionOfType(StoredFileNotFoundException.class)
				.isThrownBy(() -> this.storage.delete(stored.id()));
			assertThat(this.storage.purgeExpired(100)).isZero();
		});
		assertThat(this.objectStore.metadata(storageKey(stored.id()))).isPresent();
	}

	@Test
	void everyOperationNeedsAMarketScope() throws Exception {
		StoredFile stored = storeNormalPhoto();

		Thread outside = new Thread(() -> {
			assertThat(MarketScope.current()).isEmpty();
			assertThatExceptionOfType(MarketScopeRequiredException.class)
				.isThrownBy(() -> this.storage.find(stored.id()));
			assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> this.storage
				.store(newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg"),
						new ByteArrayInputStream(TestFiles.jpeg())));
			assertThatExceptionOfType(MarketScopeRequiredException.class)
				.isThrownBy(() -> this.storage.purgeExpired(100));
		});
		Throwable[] failure = new Throwable[1];
		outside.setUncaughtExceptionHandler((thread, ex) -> failure[0] = ex);
		outside.start();
		outside.join();
		assertThat(failure[0]).isNull();
	}

	@Test
	void aSpoofedContentTypeIsRejected() {
		assertRejected(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png",
				TestFiles.html(), Reason.UNRECOGNISED_CONTENT);
		assertRejected(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "application/pdf",
				TestFiles.windowsExecutable(), Reason.UNRECOGNISED_CONTENT);
		assertRejected(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/jpeg",
				TestFiles.png(), Reason.CONTENT_TYPE_MISMATCH);
		assertRejected(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg",
				TestFiles.concat(TestFiles.jpeg(), TestFiles.zip()), Reason.SUSPICIOUS_CONTENT);

		assertThat(filesOf(this.provider)).isZero();
	}

	@Test
	void aContentTypeThePurposeDoesNotAllowIsRejected() {
		assertRejected(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "application/pdf", TestFiles.pdf(),
				Reason.CONTENT_TYPE_NOT_ALLOWED);
		assertRejected(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "application/x-msdownload",
				TestFiles.windowsExecutable(), Reason.CONTENT_TYPE_NOT_ALLOWED);
	}

	@Test
	void aClassificationBelowThePurposeMinimumIsRejected() {
		assertRejected(FilePurpose.POLICE_CLEARANCE, FileClassification.NORMAL, "application/pdf", TestFiles.pdf(),
				Reason.CLASSIFICATION_TOO_LOW);
	}

	@Test
	void theSizeLimitIsEnforced() {
		long limit = this.properties.rulesFor(FilePurpose.COMPLETION_PHOTO).maxSize().toBytes();
		byte[] tooLarge = new byte[Math.toIntExact(limit + 1)];
		tooLarge[0] = (byte) 0xFF;

		assertRejected(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg", tooLarge,
				Reason.TOO_LARGE);
		assertThatExceptionOfType(UploadRejectedException.class)
			.isThrownBy(() -> this.storage.requestUpload(
					newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg"), limit + 1))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(Reason.TOO_LARGE));
		assertRejected(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg", new byte[0],
				Reason.EMPTY);
		assertThat(filesOf(this.provider)).isZero();
	}

	@Test
	void aPresignedUploadBecomesAvailableOnlyAfterValidation() throws Exception {
		byte[] content = TestFiles.png();
		UploadSlot slot = this.storage.requestUpload(
				newFile(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png"),
				content.length);
		assertThat(this.storage.find(slot.fileId())).hasValueSatisfying(
				file -> assertThat(file.status()).isEqualTo(FileStatus.PENDING));

		assertThat(put(slot, content).statusCode()).isEqualTo(200);
		StoredFile completed = this.storage.completeUpload(slot.fileId());

		assertThat(completed.status()).isEqualTo(FileStatus.AVAILABLE);
		assertThat(completed.sha256())
			.isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
		assertThat(slot.requiredHeaders()).containsKey("x-amz-server-side-encryption");
		assertThat(this.objectStore.metadata(storageKey(slot.fileId()))).hasValueSatisfying(
				metadata -> assertThat(metadata.serverSideEncryption()).contains("AES256"));
	}

	@Test
	void aSpoofedPresignedUploadIsRejectedAndDeleted() throws Exception {
		byte[] html = TestFiles.html();
		UploadSlot slot = this.storage.requestUpload(
				newFile(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png"), html.length);
		assertThat(put(slot, html).statusCode()).isEqualTo(200);

		assertThatExceptionOfType(UploadRejectedException.class)
			.isThrownBy(() -> this.storage.completeUpload(slot.fileId()))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(Reason.UNRECOGNISED_CONTENT));
		assertThat(this.storage.find(slot.fileId())).hasValueSatisfying(
				file -> assertThat(file.status()).isEqualTo(FileStatus.REJECTED));
		assertThat(this.objectStore.metadata(storageKey(slot.fileId()))).isEmpty();
		assertThatExceptionOfType(StoredFileNotFoundException.class).isThrownBy(
				() -> this.storage.issueDownloadUrl(new FileAccessRequest(this.provider), slot.fileId()));
	}

	@Test
	void aPresignedUploadRefusesADifferentSize() throws Exception {
		byte[] content = TestFiles.png();
		UploadSlot slot = this.storage.requestUpload(
				newFile(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png"),
				content.length);

		assertThat(put(slot, TestFiles.concat(content, content)).statusCode()).isEqualTo(403);
		assertThatExceptionOfType(UploadRejectedException.class)
			.isThrownBy(() -> this.storage.completeUpload(slot.fileId()))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_UPLOADED));
	}

	@Test
	void retentionDeletesOnlyTheFilesPastTheirRetentionDate() {
		// Far in the past, so no file created by other tests (at the real time) is due.
		TestClock clock = this.clock.fixAt(Instant.parse("2020-01-01T00:00:00Z"));
		FileStorageService service = this.storage;
		StoredFile normal = service.store(newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL,
				"image/jpeg"), new ByteArrayInputStream(TestFiles.jpeg()));
		StoredFile sensitive = service.store(newFile(FilePurpose.POLICE_CLEARANCE, FileClassification.SENSITIVE,
				"application/pdf"), new ByteArrayInputStream(TestFiles.pdf()));
		StoredFile child = service.store(newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.CHILD_OR_ELDERLY,
				"image/jpeg"), new ByteArrayInputStream(TestFiles.jpeg()));
		assertThat(child.retentionUntil()).isEqualTo(clock.instant().plus(Duration.ofDays(365)));

		clock.advance(Duration.ofDays(365).minusSeconds(1));
		assertThat(service.purgeExpired(100)).as("one second before the first retention date").isZero();

		clock.advance(Duration.ofSeconds(1));
		assertThat(service.purgeExpired(100)).isEqualTo(1);
		assertDeleted(child, clock.instant());
		assertAvailable(sensitive);
		assertAvailable(normal);

		clock.advance(Duration.ofDays(365));
		assertThat(service.purgeExpired(100)).isEqualTo(1);
		assertDeleted(sensitive, clock.instant());
		assertAvailable(normal);
	}

	@Test
	void retentionDeletesAbandonedPresignedUploads() throws Exception {
		TestClock clock = this.clock.fixAt(Instant.parse("2020-06-01T00:00:00Z"));
		FileStorageService service = this.storage;
		byte[] content = TestFiles.png();
		UploadSlot slot = service.requestUpload(
				newFile(FilePurpose.PROVIDER_IDENTITY_DOCUMENT, FileClassification.SENSITIVE, "image/png"),
				content.length);
		// The URL is signed with the real time, so the upload works although the clock is old.
		assertThat(put(slot, content).statusCode()).isEqualTo(200);

		clock.advance(this.properties.abandonedUploadAfter());
		assertThat(service.purgeExpired(100)).isEqualTo(1);

		assertThat(service.find(slot.fileId())).hasValueSatisfying(
				file -> assertThat(file.status()).isEqualTo(FileStatus.DELETED));
		assertThat(this.objectStore.metadata(storageKey(slot.fileId()))).isEmpty();
	}

	@Test
	void deletingAFileRemovesTheObjectAndKeepsTheRecord() {
		StoredFile stored = storeNormalPhoto();

		this.storage.delete(stored.id());
		this.storage.delete(stored.id());

		assertThat(this.objectStore.metadata(storageKey(stored.id()))).isEmpty();
		assertThat(this.storage.find(stored.id())).hasValueSatisfying(file -> {
			assertThat(file.status()).isEqualTo(FileStatus.DELETED);
			assertThat(file.deletedAt()).isNotNull();
		});
	}

	private void assertDeleted(StoredFile file, Instant at) {
		assertThat(this.storage.find(file.id())).hasValueSatisfying(found -> {
			assertThat(found.status()).isEqualTo(FileStatus.DELETED);
			assertThat(found.deletedAt()).isEqualTo(at);
		});
		assertThat(this.objectStore.metadata(storageKey(file.id()))).isEmpty();
	}

	private void assertAvailable(StoredFile file) {
		assertThat(this.storage.find(file.id())).hasValueSatisfying(found -> {
			assertThat(found.status()).isEqualTo(FileStatus.AVAILABLE);
			assertThat(found.deletedAt()).isNull();
		});
		assertThat(this.objectStore.metadata(storageKey(file.id()))).isPresent();
	}

	private void assertRejected(FilePurpose purpose, FileClassification classification, String declaredType,
			byte[] content, Reason reason) {
		assertThatExceptionOfType(UploadRejectedException.class)
			.isThrownBy(() -> this.storage.store(newFile(purpose, classification, declaredType),
					new ByteArrayInputStream(content)))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(reason));
	}

	private StoredFile storeNormalPhoto() {
		return this.storage.store(newFile(FilePurpose.COMPLETION_PHOTO, FileClassification.NORMAL, "image/jpeg"),
				new ByteArrayInputStream(TestFiles.jpeg()));
	}

	private NewFile newFile(FilePurpose purpose, FileClassification classification, String declaredType) {
		return new NewFile(this.provider, purpose, classification, declaredType);
	}

	private FileStorageService service(FileAccessPolicy policy, FileAccessRecorder recorder) {
		return new FileStorageService(this.repository, this.objectStore, this.properties, this.clock, policy,
				recorder);
	}

	private String storageKey(UUID fileId) {
		return this.repository.findById(fileId).orElseThrow().storageKey();
	}

	private long filesOf(OwnerReference owner) {
		return this.jdbc.sql("select count(*) from stored_files where owner_type = :type and owner_id = :id")
			.param("type", owner.type())
			.param("id", owner.id())
			.query(Long.class)
			.single();
	}

	private static HttpResponse<byte[]> get(URI uri) throws IOException, InterruptedException {
		return http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static HttpResponse<byte[]> put(UploadSlot slot, byte[] content) throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest.newBuilder(slot.url().uri())
			.PUT(HttpRequest.BodyPublishers.ofByteArray(content));
		for (Map.Entry<String, List<String>> header : slot.requiredHeaders().entrySet()) {
			// HttpClient sets Content-Length from the body itself.
			if (!header.getKey().equalsIgnoreCase("content-length")) {
				header.getValue().forEach(value -> request.header(header.getKey(), value));
			}
		}
		return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
	}

}
