package com.homeservice.api.shared.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

/**
 * {@link ObjectStore} on any S3-compatible service (AWS S3, or RustFS locally and in tests),
 * through the AWS SDK for Java v2.
 * <p>
 * When {@code serverSideEncryption} is set, every upload asks for it explicitly (and a presigned
 * upload signs the header, so the client can't drop it). Production also sets default encryption
 * on the bucket, so an object can't end up unencrypted even if a request omits the header.
 */
class S3ObjectStore implements ObjectStore, AutoCloseable {

	private static final int NOT_FOUND = 404;

	private final S3Client client;

	private final S3Presigner presigner;

	private final String bucket;

	private final @Nullable ServerSideEncryption serverSideEncryption;

	private final @Nullable String kmsKeyId;

	S3ObjectStore(S3Client client, S3Presigner presigner, String bucket,
			@Nullable ServerSideEncryption serverSideEncryption, @Nullable String kmsKeyId) {
		this.client = client;
		this.presigner = presigner;
		this.bucket = bucket;
		this.serverSideEncryption = serverSideEncryption;
		this.kmsKeyId = kmsKeyId;
	}

	@Override
	public void put(String key, byte[] content, FileContentType contentType, byte[] sha256) {
		PutObjectRequest request = putRequest(key, contentType, content.length)
			.checksumSHA256(Base64.getEncoder().encodeToString(sha256))
			.build();
		this.client.putObject(request, RequestBody.fromBytes(content));
	}

	@Override
	public Optional<ObjectMetadata> metadata(String key) {
		try {
			HeadObjectResponse head = this.client.headObject(request -> request.bucket(this.bucket).key(key));
			return Optional.of(new ObjectMetadata(head.contentLength(), head.contentType(),
					Optional.ofNullable(head.serverSideEncryptionAsString())));
		}
		catch (NoSuchKeyException ex) {
			return Optional.empty();
		}
		catch (S3Exception ex) {
			if (ex.statusCode() == NOT_FOUND) {
				return Optional.empty();
			}
			throw ex;
		}
	}

	@Override
	public Optional<byte[]> read(String key, long maxBytes) {
		GetObjectRequest request = GetObjectRequest.builder().bucket(this.bucket).key(key).build();
		try (ResponseInputStream<GetObjectResponse> object = this.client.getObject(request)) {
			Long length = object.response().contentLength();
			if (length != null && length > maxBytes) {
				object.abort();
				throw new ObjectTooLargeException();
			}
			byte[] content = object.readNBytes(Math.toIntExact(maxBytes + 1));
			if (content.length > maxBytes) {
				object.abort();
				throw new ObjectTooLargeException();
			}
			return Optional.of(content);
		}
		catch (NoSuchKeyException ex) {
			return Optional.empty();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Override
	public void delete(String key) {
		this.client.deleteObject(request -> request.bucket(this.bucket).key(key));
	}

	@Override
	public PresignedUrl presignGet(String key, Duration expiry, FileContentType contentType, String downloadName) {
		PresignedGetObjectRequest presigned = this.presigner.presignGetObject(presign -> presign
			.signatureDuration(expiry)
			.getObjectRequest(get -> get.bucket(this.bucket)
				.key(key)
				.responseContentType(contentType.mediaType())
				.responseContentDisposition("attachment; filename=\"" + downloadName + "\"")
				.responseCacheControl("private, no-store")));
		return new PresignedUrl(toUri(presigned.url()), presigned.expiration());
	}

	@Override
	public PresignedUpload presignPut(String key, Duration expiry, FileContentType contentType, long contentLength,
			byte[] sha256) {
		PutObjectRequest put = putRequest(key, contentType, contentLength)
			.checksumSHA256(Base64.getEncoder().encodeToString(sha256))
			.build();
		PresignedPutObjectRequest presigned = this.presigner
			.presignPutObject(presign -> presign.signatureDuration(expiry).putObjectRequest(put));
		Map<String, List<String>> headers = presigned.signedHeaders()
			.entrySet()
			.stream()
			// The client's HTTP library sets Host from the URL itself.
			.filter(header -> !header.getKey().equalsIgnoreCase("host"))
			.collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, header -> List.copyOf(header.getValue())));
		return new PresignedUpload(new PresignedUrl(toUri(presigned.url()), presigned.expiration()), headers);
	}

	private PutObjectRequest.Builder putRequest(String key, FileContentType contentType, long contentLength) {
		PutObjectRequest.Builder builder = PutObjectRequest.builder()
			.bucket(this.bucket)
			.key(key)
			.contentType(contentType.mediaType())
			.contentLength(contentLength);
		if (this.serverSideEncryption != null) {
			builder.serverSideEncryption(this.serverSideEncryption);
			if (this.serverSideEncryption == ServerSideEncryption.AWS_KMS && this.kmsKeyId != null) {
				builder.ssekmsKeyId(this.kmsKeyId);
			}
		}
		return builder;
	}

	@Override
	public void close() {
		this.presigner.close();
		this.client.close();
	}

	private static java.net.URI toUri(java.net.URL url) {
		try {
			return url.toURI();
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException("Presigner returned an invalid URL", ex);
		}
	}

}
