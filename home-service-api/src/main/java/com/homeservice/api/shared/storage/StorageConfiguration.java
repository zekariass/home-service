package com.homeservice.api.shared.storage;

import java.time.Clock;

import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Wires file storage. The S3 client and presigner are deliberately not beans: only
 * {@link S3ObjectStore} holds them, so no other code can reach the bucket around
 * {@link FileStorageService}.
 * <p>
 * The {@link FileAccessPolicy} and {@link FileAccessRecorder} defaults apply only while no other
 * bean of that type exists; P0.12 and P0.11 replace them by defining one.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties.class)
class StorageConfiguration {

	private static final Logger log = LoggerFactory.getLogger(StorageConfiguration.class);

	@Bean(destroyMethod = "close")
	S3ObjectStore objectStore(StorageProperties properties) {
		AwsCredentialsProvider credentials = credentials(properties);
		Region region = Region.of(properties.region());
		S3ClientBuilder client = S3Client.builder()
			.region(region)
			.credentialsProvider(credentials)
			.forcePathStyle(properties.pathStyleAccess())
			// Checksums only where the API requires them; uploads send their own SHA-256.
			.requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
			.responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
		S3Presigner.Builder presigner = S3Presigner.builder()
			.region(region)
			.credentialsProvider(credentials)
			.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(properties.pathStyleAccess()).build());
		if (properties.endpoint() != null) {
			client.endpointOverride(properties.endpoint());
		}
		if (properties.effectivePresignEndpoint() != null) {
			presigner.endpointOverride(properties.effectivePresignEndpoint());
		}
		return new S3ObjectStore(client.build(), presigner.build(), properties.bucket(),
				serverSideEncryption(properties.serverSideEncryption()), blankToNull(properties.kmsKeyId()));
	}

	@Bean
	FileStorageService fileStorageService(StoredFileRepository files, ObjectStore objectStore,
			StorageProperties properties, Clock clock, ObjectProvider<FileAccessPolicy> accessPolicy,
			ObjectProvider<FileAccessRecorder> accessRecorder, MeterRegistry meters) {
		FileAccessPolicy policy = accessPolicy.getIfAvailable(OwnerOnlyFileAccessPolicy::new);
		FileAccessRecorder recorder = accessRecorder.getIfAvailable(LoggingFileAccessRecorder::new);
		// Which policy decides who gets sensitive files is a security fact operators must see.
		log.info("File storage uses access policy {} and access recorder {}", policy.getClass().getName(),
				recorder.getClass().getName());
		return new FileStorageService(files, objectStore, properties, clock, policy, recorder, meters);
	}

	private static AwsCredentialsProvider credentials(StorageProperties properties) {
		if (properties.accessKey() != null && !properties.accessKey().isBlank() && properties.secretKey() != null) {
			return StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
		}
		return DefaultCredentialsProvider.builder().build();
	}

	private static @Nullable ServerSideEncryption serverSideEncryption(StorageProperties.EncryptionMode mode) {
		return switch (mode) {
			case NONE -> null;
			case AES256 -> ServerSideEncryption.AES256;
			case AWS_KMS -> ServerSideEncryption.AWS_KMS;
		};
	}

	private static @Nullable String blankToNull(@Nullable String value) {
		return (value == null || value.isBlank()) ? null : value;
	}

}
