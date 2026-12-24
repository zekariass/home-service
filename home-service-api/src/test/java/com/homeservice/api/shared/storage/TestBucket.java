package com.homeservice.api.shared.storage;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Creates the test bucket in the RustFS test container. Production buckets are provisioned. */
final class TestBucket {

	private TestBucket() {
	}

	static void ensureExists(StorageProperties properties) {
		try (S3Client client = S3Client.builder()
			.endpointOverride(properties.endpoint())
			.region(Region.of(properties.region()))
			.forcePathStyle(true)
			.credentialsProvider(StaticCredentialsProvider
				.create(AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
			.build()) {
			try {
				client.headBucket(request -> request.bucket(properties.bucket()));
			}
			catch (S3Exception ex) {
				if (ex.statusCode() != 404) {
					throw ex;
				}
				client.createBucket(request -> request.bucket(properties.bucket()));
			}
		}
	}

}
