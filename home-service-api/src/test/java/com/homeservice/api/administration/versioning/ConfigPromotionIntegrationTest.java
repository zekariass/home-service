package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.homeservice.api.HomeServiceApiApplication;
import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * Promotion between environments (Design §5.6) with two real databases: the test's own
 * ("staging") and a second database in the same PostgreSQL container ("production"), migrated
 * from scratch by a second application context. Only the bundle's JSON text passes between them,
 * as it would between two deployments.
 */
@IntegrationTest
class ConfigPromotionIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final ConfigType RULES = TestConfigTypes.RULES;

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-maker"), "admin-console");

	static final ConfigAction IMPORTER = ConfigAction.by(Actor.staff("staff-importer"), "config-import");

	static final ConfigAction APPROVER = ConfigAction.by(Actor.staff("staff-approver"), "admin-console");

	/** Illustrative values only (Design §5.2); Amharic text to prove UTF-8 survives the trip. */
	static final ConfigContent RULES_V2 = ConfigContent.parse("""
			{"currency": "ETB", "label": {"en": "Deep cleaning", "am": "ጥልቅ ጽዳት"},
			 "rules": [{"type": "base", "amount": "800.00"}, {"type": "per-unit", "dimension": "bedrooms",
			 "amount": "150.50"}], "minimumHours": 4, "factor": 1.250}""");

	@Autowired
	ConfigVersions versions;

	@Autowired
	ConfigPromotion promotion;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PostgreSQLContainer postgres;

	@Autowired
	@Qualifier("redisContainer")
	GenericContainer<?> redis;

	@Test
	void exportFromOneDatabaseAndImportIntoAnotherProducesAnIdenticalVersion() {
		String key = "test-" + UuidV7.next();
		ConfigVersion source = inEthiopia(() -> {
			publish(this.versions, key, ConfigContent.parse("{\"rules\": [], \"currency\": \"ETB\"}"));
			return publish(this.versions, key, RULES_V2);
		});
		String bundleJson = inEthiopia(() -> this.promotion.export(RULES, source.id())).toJson();

		String targetDatabase = "config_target_" + HexFormat.of().toHexDigits(UuidV7.next().getLeastSignificantBits());
		this.jdbc.sql("create database " + targetDatabase).update();
		try (ConfigurableApplicationContext target = startTargetEnvironment(targetDatabase)) {
			ConfigVersions targetVersions = target.getBean(ConfigVersions.class);
			ConfigPromotion targetPromotion = target.getBean(ConfigPromotion.class);
			ConfigBundle received = ConfigBundle.fromJson(bundleJson);

			ConfigImportPreview preview = inEthiopia(() -> targetPromotion.preview(RULES, received));
			assertThat(preview.compareWith()).isNull();
			assertThat(preview.diff().changes()).extracting(ConfigDiff.Change::path)
				.containsExactly("/currency", "/factor", "/label", "/minimumHours", "/rules");

			ConfigVersion imported = inEthiopia(
					() -> targetPromotion.importForApproval(RULES, received, null, IMPORTER));
			assertThat(imported.status()).isEqualTo(Status.PENDING_APPROVAL);
			// The source's makers are shown to the approver, and neither they nor the importer may approve.
			assertThat(imported.imported().sourceMakers().createdBy()).isEqualTo(MAKER.actor());
			assertThat(imported.imported().sourceMakers().editors()).containsExactly(MAKER.actor());
			assertThat(imported.imported().sourceMakers().publishedBy()).isEqualTo(MAKER.actor());
			assertThat(inEthiopia(() -> targetVersions.makers(RULES, imported.id())))
				.containsExactlyInAnyOrder(IMPORTER.actor(), MAKER.actor());
			assertThatExceptionOfType(TransitionRejectedException.class)
				.isThrownBy(() -> inEthiopia(() -> targetVersions.approve(RULES, imported.id(), IMPORTER)));
			assertThatExceptionOfType(TransitionRejectedException.class)
				.isThrownBy(() -> inEthiopia(() -> targetVersions.approve(RULES, imported.id(), MAKER)));
			ConfigVersion approved = inEthiopia(() -> targetVersions.approve(RULES, imported.id(), APPROVER));

			// The same version: type, key, schema version, content and hash.
			assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
			assertThat(approved.type()).isEqualTo(source.type());
			assertThat(approved.key()).isEqualTo(source.key());
			assertThat(approved.schemaVersion()).isEqualTo(source.schemaVersion());
			assertThat(approved.content()).isEqualTo(source.content());
			assertThat(approved.content().hash()).isEqualTo(source.content().hash());
			assertThat(approved.content().read(Map.class)).isEqualTo(source.content().read(Map.class));
			assertThat(approved.imported().sourceEnvironment()).isEqualTo("test");
			assertThat(approved.imported().sourceVersionId()).isEqualTo(source.id());
			assertThat(approved.imported().sourceVersionNumber()).isEqualTo(source.number());
			// Numbers are per environment: the target had no version of this key yet.
			assertThat(approved.number()).isEqualTo(1);

			// Stored byte for byte the same in both databases.
			JdbcClient targetJdbc = target.getBean(JdbcClient.class);
			assertThat(storedContent(targetJdbc, approved.id())).isEqualTo(storedContent(this.jdbc, source.id()));

			// Exporting it again from the target gives the same content, and nothing left to import.
			ConfigBundle reExported = inEthiopia(() -> targetPromotion.export(RULES, approved.id()));
			assertThat(reExported.content()).isEqualTo(received.content());
			assertThat(reExported.contentHash()).isEqualTo(received.contentHash());
			assertThat(reExported.sourceEnvironment()).isEqualTo("promotion-target");
			assertThat(inEthiopia(() -> targetPromotion.preview(RULES, received)).unchanged()).isTrue();
			// A bundle is imported once.
			assertThatExceptionOfType(ConfigVersionConflictException.class)
				.isThrownBy(() -> inEthiopia(() -> targetPromotion.importForApproval(RULES, received, null, IMPORTER)));

			// The import and its approval are recorded in the target environment.
			assertThat(inEthiopia(() -> targetVersions.timeline(RULES, approved.id())))
				.extracting(StatusHistoryEntry::event)
				.containsExactly("IMPORT", "APPROVE");
			AuditLog targetAudit = target.getBean(AuditLog.class);
			assertThat(inEthiopia(() -> targetAudit.entriesFor(ETHIOPIA, ConfigVersionLifecycle.RECORD_TYPE,
					approved.id().toString())))
				.extracting(AuditEntry::action)
				.containsExactly("config.version.imported", "config.version.approved");
			assertThat(inEthiopia(() -> targetAudit.verifyChain(ETHIOPIA)).valid()).isTrue();
		}
		finally {
			this.jdbc.sql("drop database if exists " + targetDatabase + " with (force)").update();
		}
	}

	@Test
	void aBundleForAnotherTypeOrAnUnpublishedVersionIsRefused() {
		String key = "test-" + UuidV7.next();
		ConfigVersion published = inEthiopia(() -> publish(this.versions, key, RULES_V2));
		ConfigBundle bundle = inEthiopia(() -> this.promotion.export(RULES, published.id()));
		ConfigBundle newerSchema = new ConfigBundle(bundle.sourceEnvironment(), bundle.exportedAt(), bundle.marketId(),
				bundle.type(), bundle.key(), bundle.sourceVersionId(), bundle.sourceVersionNumber(), 2,
				bundle.sourceEffectiveFrom(), bundle.changeSummary(), bundle.sourceMakers(), bundle.content());

		assertThatExceptionOfType(InvalidConfigBundleException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.preview(TestConfigTypes.OTHER, bundle)));
		assertThatExceptionOfType(InvalidConfigBundleException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.importForApproval(RULES, newerSchema, null, IMPORTER)));
		// Its content is what is in effect here already: nothing to import.
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.importForApproval(RULES, bundle, null, IMPORTER)));
		assertThat(inEthiopia(() -> this.promotion.preview(RULES, bundle)).unchanged()).isTrue();
		assertThatExceptionOfType(InvalidConfigBundleException.class).isThrownBy(() -> MarketScope.call(
				UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db"), () -> this.promotion.preview(RULES, bundle)));

		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(RULES, key, RULES_V2, null, MAKER));
		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.export(RULES, draft.id())));
		// The key now has an open draft, so an import has to wait.
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.importForApproval(RULES, bundle, null, IMPORTER)));
	}

	/**
	 * A second application, as another environment would run it: same code and profile, its own
	 * empty database (Flyway migrates it on start-up), no web traffic.
	 */
	private ConfigurableApplicationContext startTargetEnvironment(String database) {
		String url = "jdbc:postgresql://%s:%d/%s".formatted(this.postgres.getHost(),
				this.postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT), database);
		return new SpringApplicationBuilder(HomeServiceApiApplication.class)
			.initializers(context -> context.getBeanFactory()
				.registerSingleton("excludeTestComponents", new ExcludeTestComponents()))
			.run("--spring.profiles.active=test",
				"--spring.datasource.url=" + url, "--spring.datasource.username=" + this.postgres.getUsername(),
				"--spring.datasource.password=" + this.postgres.getPassword(),
				"--spring.data.redis.host=" + this.redis.getHost(),
				"--spring.data.redis.port=" + this.redis.getMappedPort(6379), "--server.port=0",
				"--home-service.environment=promotion-target",
				"--spring.main.banner-mode=off");
	}

	/**
	 * Keeps test-only configuration ({@code @TestConfiguration}, such as the Testcontainers and
	 * test-clock set-up) out of the second application, as {@code @SpringBootTest} does for the
	 * first: it gets its database from the arguments above, and the system clock.
	 */
	static final class ExcludeTestComponents extends TypeExcludeFilter {

		@Override
		public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
			return reader.getAnnotationMetadata().isAnnotated(TestComponent.class.getName());
		}

		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof ExcludeTestComponents;
		}

		@Override
		public int hashCode() {
			return ExcludeTestComponents.class.hashCode();
		}

	}

	private static String storedContent(JdbcClient jdbc, UUID id) {
		return jdbc.sql("select content || ' ' || content_hash from config_versions where id = :id")
			.param("id", id)
			.query(String.class)
			.single();
	}

	private static ConfigVersion publish(ConfigVersions versions, String key, ConfigContent content) {
		ConfigVersion draft = versions.createDraft(RULES, key, content, "Illustrative change", MAKER);
		return versions.publish(RULES, draft.id(), null, MAKER);
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
