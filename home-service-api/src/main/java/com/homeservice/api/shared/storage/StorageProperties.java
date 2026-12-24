package com.homeservice.api.shared.storage;

import java.net.URI;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

/**
 * File storage settings, {@code home-service.storage.*} in {@code application.yaml}. Invalid
 * values stop the application at startup.
 *
 * @param endpoint the S3-compatible endpoint; empty for AWS S3 itself
 * @param presignEndpoint the endpoint written into presigned URLs, when clients reach the store
 * by a different address than the API (for example a phone on the local network); defaults to
 * {@code endpoint}
 * @param region the signing region
 * @param bucket the private bucket holding every file
 * @param pathStyleAccess {@code true} for {@code endpoint/bucket/key} URLs (local RustFS),
 * {@code false} for virtual-hosted {@code bucket.endpoint/key} URLs
 * @param accessKey static credentials, for local development and tests only. When empty, the
 * AWS SDK's default credentials chain is used (environment, workload identity, instance role).
 * @param secretKey see {@code accessKey}
 * @param serverSideEncryption the encryption every upload asks for
 * @param kmsKeyId the KMS key for {@code aws-kms}; empty for the bucket's default key
 * @param requireServerSideEncryption refuse to start when {@code serverSideEncryption} is
 * {@code none}. Set in staging and production.
 * @param downloadUrlExpiry how long a download URL works, at most {@link #MAX_URL_EXPIRY}
 * @param uploadUrlExpiry how long an upload URL works, at most {@link #MAX_URL_EXPIRY}
 * @param abandonedUploadAfter when a presigned upload that was never completed is purged
 * @param retention retention period per classification
 * @param purposes upload rules per purpose; every {@link FilePurpose} must have one
 */
@ConfigurationProperties("home-service.storage")
record StorageProperties(@Nullable URI endpoint, @Nullable URI presignEndpoint, String region, String bucket,
		boolean pathStyleAccess, @Nullable String accessKey, @Nullable String secretKey,
		EncryptionMode serverSideEncryption, @Nullable String kmsKeyId, boolean requireServerSideEncryption,
		Duration downloadUrlExpiry, Duration uploadUrlExpiry, Duration abandonedUploadAfter, Retention retention,
		Map<FilePurpose, PurposeRules> purposes) {

	/** Signed URLs are short-lived (Design §16); a longer setting is a mistake, not a choice. */
	static final Duration MAX_URL_EXPIRY = Duration.ofHours(1);

	/**
	 * How much later than an upload URL's expiry a pending upload may be purged: room for clock
	 * skew between the API and the store, and for a slow upload that started just before expiry.
	 */
	static final Duration UPLOAD_SKEW_MARGIN = Duration.ofMinutes(5);

	/** Files are validated in memory, so no purpose may allow more than this. */
	static final DataSize MAX_FILE_SIZE = DataSize.ofMegabytes(25);

	StorageProperties {
		// An unset ${STORAGE_ENDPOINT:} placeholder binds as an empty URI.
		endpoint = emptyToNull(endpoint);
		presignEndpoint = emptyToNull(presignEndpoint);
		requireText(region, "region");
		requireText(bucket, "bucket");
		Objects.requireNonNull(serverSideEncryption, "server-side-encryption");
		if (StringUtils.hasText(accessKey) != StringUtils.hasText(secretKey)) {
			throw new IllegalArgumentException("Set both access-key and secret-key, or neither");
		}
		if (requireServerSideEncryption && serverSideEncryption == EncryptionMode.NONE) {
			throw new IllegalArgumentException(
					"server-side-encryption must not be none when require-server-side-encryption is set");
		}
		requireUrlExpiry(downloadUrlExpiry, "download-url-expiry");
		requireUrlExpiry(uploadUrlExpiry, "upload-url-expiry");
		requirePositive(abandonedUploadAfter, "abandoned-upload-after");
		// A pending upload must not be purged (or refused completion) while its URL may still work.
		if (abandonedUploadAfter.compareTo(uploadUrlExpiry.plus(UPLOAD_SKEW_MARGIN)) <= 0) {
			throw new IllegalArgumentException("abandoned-upload-after must be longer than upload-url-expiry plus "
					+ UPLOAD_SKEW_MARGIN);
		}
		Objects.requireNonNull(retention, "retention");
		Objects.requireNonNull(purposes, "purposes");
		Set<FilePurpose> missing = EnumSet.allOf(FilePurpose.class);
		missing.removeAll(purposes.keySet());
		if (!missing.isEmpty()) {
			throw new IllegalArgumentException("purposes has no upload rules for " + missing);
		}
		purposes = Map.copyOf(purposes);
	}

	PurposeRules rulesFor(FilePurpose purpose) {
		return this.purposes.get(purpose);
	}

	@Nullable URI effectivePresignEndpoint() {
		return (this.presignEndpoint != null) ? this.presignEndpoint : this.endpoint;
	}

	private static @Nullable URI emptyToNull(@Nullable URI uri) {
		return (uri == null || uri.toString().isEmpty()) ? null : uri;
	}

	private static void requireText(@Nullable String value, String name) {
		if (!StringUtils.hasText(value)) {
			throw new IllegalArgumentException(name + " must be set");
		}
	}

	private static void requireUrlExpiry(@Nullable Duration value, String name) {
		requirePositive(value, name);
		if (value.compareTo(MAX_URL_EXPIRY) > 0) {
			throw new IllegalArgumentException(name + " must be at most " + MAX_URL_EXPIRY);
		}
	}

	private static void requirePositive(@Nullable Duration value, String name) {
		if (value == null || value.isNegative() || value.isZero()) {
			throw new IllegalArgumentException(name + " must be a positive duration");
		}
	}

	/** Server-side encryption requested on every upload. */
	enum EncryptionMode {

		/** No encryption header. Only for local development without encryption support. */
		NONE,

		/** SSE-S3: keys managed by the storage service. */
		AES256,

		/** SSE-KMS: keys in a key management service, with their own access policy and audit. */
		AWS_KMS

	}

	/**
	 * How long a file is kept after it is stored, per classification.
	 * <p>
	 * OPEN-QUESTION (P0.16, https://github.com/zekariass/home-service/pull/15): the retention
	 * periods are illustrative placeholders. Design §15.5 requires
	 * retention per classification and §13.1 and §16 make it market configuration under each
	 * market's data-protection law, to be confirmed by counsel. It is also open whether retention
	 * should run from upload (as here) or from an event such as the provider leaving.
	 */
	record Retention(Duration normal, Duration sensitive, Duration childOrElderly) {

		Retention {
			requirePositive(normal, "retention.normal");
			requirePositive(sensitive, "retention.sensitive");
			requirePositive(childOrElderly, "retention.child-or-elderly");
		}

		Duration periodFor(FileClassification classification) {
			return switch (classification) {
				case NORMAL -> this.normal;
				case SENSITIVE -> this.sensitive;
				case CHILD_OR_ELDERLY -> this.childOrElderly;
			};
		}

	}

	/**
	 * Upload rules for one purpose.
	 *
	 * @param allowedContentTypes the content types accepted, detected from the bytes
	 * @param maxSize the largest file accepted, at most {@link #MAX_FILE_SIZE}
	 * @param minimumClassification the lowest classification a file of this purpose may have
	 */
	record PurposeRules(Set<FileContentType> allowedContentTypes, DataSize maxSize,
			FileClassification minimumClassification) {

		PurposeRules {
			if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
				throw new IllegalArgumentException("allowed-content-types must not be empty");
			}
			if (maxSize == null || maxSize.toBytes() <= 0 || maxSize.compareTo(MAX_FILE_SIZE) > 0) {
				throw new IllegalArgumentException("max-size must be positive and at most " + MAX_FILE_SIZE);
			}
			Objects.requireNonNull(minimumClassification, "minimum-classification");
			allowedContentTypes = Set.copyOf(allowedContentTypes);
		}

	}

}
