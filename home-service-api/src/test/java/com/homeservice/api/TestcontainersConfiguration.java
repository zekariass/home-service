package com.homeservice.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * PostgreSQL with PostGIS, Redis, and RustFS (S3-compatible object storage), in containers for
 * integration tests. The images match docker-compose.yml, so tests run against the same versions
 * as local development.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	static final String POSTGIS_IMAGE = "postgis/postgis:18-3.6";

	static final String REDIS_IMAGE = "redis:8-alpine";

	static final String OBJECT_STORAGE_IMAGE = "rustfs/rustfs:1.1.0";

	static final String OBJECT_STORAGE_ACCESS_KEY = "test-access";

	static final String OBJECT_STORAGE_SECRET_KEY = "test-secret-key";

	/** Test-only SSE-S3 master key: base64 of the 32 ASCII bytes "test-only-not-a-secret-sse-key!!". */
	static final String OBJECT_STORAGE_SSE_MASTER_KEY = "dGVzdC1vbmx5LW5vdC1hLXNlY3JldC1zc2Uta2V5ISE=";

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(
				DockerImageName.parse(POSTGIS_IMAGE).asCompatibleSubstituteFor("postgres"));
	}

	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE)).withExposedPorts(6379);
	}

	@Bean
	ObjectStorageContainer objectStorageContainer() {
		return new ObjectStorageContainer();
	}

	/** Points file storage at the container. Tests create the bucket they use. */
	@Bean
	DynamicPropertyRegistrar objectStorageProperties(ObjectStorageContainer container) {
		return registry -> {
			registry.add("home-service.storage.endpoint", container::endpoint);
			registry.add("home-service.storage.access-key", () -> OBJECT_STORAGE_ACCESS_KEY);
			registry.add("home-service.storage.secret-key", () -> OBJECT_STORAGE_SECRET_KEY);
		};
	}

	/** RustFS with static test credentials and SSE-S3 enabled. */
	public static class ObjectStorageContainer extends GenericContainer<ObjectStorageContainer> {

		static final int PORT = 9000;

		ObjectStorageContainer() {
			super(DockerImageName.parse(OBJECT_STORAGE_IMAGE));
			withExposedPorts(PORT);
			withEnv("RUSTFS_ACCESS_KEY", OBJECT_STORAGE_ACCESS_KEY);
			withEnv("RUSTFS_SECRET_KEY", OBJECT_STORAGE_SECRET_KEY);
			withEnv("RUSTFS_SSE_S3_MASTER_KEY", OBJECT_STORAGE_SSE_MASTER_KEY);
			waitingFor(Wait.forHttp("/health").forPort(PORT));
		}

		public String endpoint() {
			return "http://" + getHost() + ":" + getMappedPort(PORT);
		}

	}

}
