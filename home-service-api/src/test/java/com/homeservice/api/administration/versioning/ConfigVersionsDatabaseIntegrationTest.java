package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigVersion.SourceMakers;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The database's own rules for {@code config_versions} and {@code config_version_edits}, through
 * plain SQL that bypasses the Java services: each attempt must fail with the trigger's
 * {@code restrict_violation} (SQLSTATE 23001) or the named check constraint (23514), not just
 * with any error.
 * <p>
 * Every statement that is expected to fail runs on its own (autocommit), so a failure changes
 * nothing; TRUNCATE runs inside a transaction that is always rolled back, so the shared test data
 * survives even if the trigger were missing.
 */
@IntegrationTest
class ConfigVersionsDatabaseIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final String RESTRICT_VIOLATION = "23001";

	static final String CHECK_VIOLATION = "23514";

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-maker"), "admin-console");

	static final ConfigAction EDITOR = ConfigAction.by(Actor.staff("staff-editor"), "admin-console");

	@Autowired
	ConfigVersions versions;

	@Autowired
	ConfigPromotion promotion;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	String key;

	@BeforeEach
	void freshKey() {
		this.key = "test-" + UuidV7.next();
	}

	@Test
	void everyChangeToAPublishedVersionExceptArchivingIsRefused() {
		ConfigVersion published = published(TestConfigTypes.POLICY, content("Illustrative v1"));
		ConfigContent other = content("Changed behind the API");
		Map<String, Object> id = Map.of("id", published.id());

		assertRestricted("update config_versions set content = :content, content_hash = :hash where id = :id",
				Map.of("content", other.json(), "hash", other.hash(), "id", published.id()));
		assertRestricted("update config_versions set change_summary = 'rewritten' where id = :id", id);
		assertRestricted("update config_versions set effective_from = effective_from + interval '1 day' where id = :id",
				id);
		assertRestricted("update config_versions set status = 'DRAFT' where id = :id", id);
		assertRestricted("update config_versions set version_number = 99 where id = :id", id);
		assertRestricted("update config_versions set approval_required = true where id = :id", id);
		assertRestricted("delete from config_versions where id = :id", id);
		// Archiving is allowed, but not together with any other change.
		assertRestricted("""
				update config_versions set status = 'ARCHIVED', closed_by_type = 'STAFF', closed_by_id = 'staff-x',
				  closed_at = now(), change_summary = 'rewritten while archiving' where id = :id""", id);

		assertThat(this.jdbc.sql("select content from config_versions where id = :id")
			.param("id", published.id())
			.query(String.class)
			.single()).isEqualTo(content("Illustrative v1").json());
	}

	@Test
	void aDraftEditMustIncreaseTheRevisionAndKeepItsHash() {
		ConfigVersion draft = draft(TestConfigTypes.POLICY, content("Illustrative v1"), MAKER);
		ConfigContent other = content("Edited in SQL");

		assertRestricted("update config_versions set content = :content, content_hash = :hash where id = :id",
				Map.of("content", other.json(), "hash", other.hash(), "id", draft.id()));
		assertCheckViolated("config_versions_hash_matches_content",
				"update config_versions set content = :content, revision = revision + 1 where id = :id",
				Map.of("content", other.json(), "id", draft.id()));
		assertRestricted("update config_versions set submitted_at = now() where id = :id", Map.of("id", draft.id()));
		assertRestricted("delete from config_versions where id = :id", Map.of("id", draft.id()));

		assertThat(this.jdbc.sql("""
				update config_versions set content = :content, content_hash = :hash, revision = revision + 1,
				  updated_by_id = 'staff-sql', updated_at = now() where id = :id""")
			.params(Map.of("content", other.json(), "hash", other.hash(), "id", draft.id()))
			.update()).isEqualTo(1);
		// The edit and its editor are recorded by the database itself.
		assertThat(this.jdbc.sql("select actor_id from config_version_edits where version_id = :id order by revision")
			.param("id", draft.id())
			.query(String.class)
			.list()).containsExactly("staff-maker", "staff-sql");
	}

	@Test
	void aVersionThatRequiresApprovalCannotBePublishedDirectly() {
		ConfigVersion draft = draft(TestConfigTypes.APPROVED, content("Illustrative v1"), MAKER);

		assertRestricted("""
				update config_versions set status = 'PUBLISHED', effective_from = now(), published_at = now(),
				  published_by_type = 'STAFF', published_by_id = 'staff-maker', updated_at = now() where id = :id""",
				Map.of("id", draft.id()));
	}

	@Test
	void aVersionCannotTakeEffectBeforeItWasPublished() {
		ConfigVersion draft = draft(TestConfigTypes.POLICY, content("Illustrative v1"), MAKER);

		assertCheckViolated("config_versions_not_retroactive", """
				update config_versions set status = 'PUBLISHED', effective_from = now() - interval '1 day',
				  published_at = now(), published_by_type = 'STAFF', published_by_id = 'staff-maker', updated_at = now()
				where id = :id""", Map.of("id", draft.id()));
	}

	@Test
	void noMakerCanApproveAndApprovalChangesNothingElse() {
		ConfigVersion draft = draft(TestConfigTypes.APPROVED, content("Illustrative v1"), MAKER);
		ConfigVersion edited = MarketScope.call(ETHIOPIA, () -> this.versions.updateDraft(TestConfigTypes.APPROVED,
				draft.id(), draft.revision(), content("Illustrative v1, edited"), null, EDITOR));
		ConfigVersion reEdited = MarketScope.call(ETHIOPIA, () -> this.versions.updateDraft(TestConfigTypes.APPROVED,
				draft.id(), edited.revision(), content("Illustrative v1, edited again"), null, MAKER));
		MarketScope.call(ETHIOPIA,
				() -> this.versions.submitForApproval(TestConfigTypes.APPROVED, reEdited.id(), null, MAKER));
		String approveAs = """
				update config_versions set status = 'PUBLISHED', effective_from = now(), published_at = now(),
				  published_by_type = 'STAFF', published_by_id = :approver, updated_at = now() where id = :id""";

		// The submitter and creator, and an earlier editor who is neither the last editor nor the submitter.
		assertRestricted(approveAs, Map.of("approver", "staff-maker", "id", draft.id()));
		assertRestricted(approveAs, Map.of("approver", "staff-editor", "id", draft.id()));
		// A checker, but with another change slipped in.
		assertRestricted("""
				update config_versions set status = 'PUBLISHED', effective_from = now(), published_at = now(),
				  published_by_type = 'STAFF', published_by_id = 'staff-checker', updated_at = now(),
				  change_summary = 'slipped in' where id = :id""", Map.of("id", draft.id()));

		assertThat(this.jdbc.sql(approveAs).params(Map.of("approver", "staff-checker", "id", draft.id())).update())
			.isEqualTo(1);
	}

	@Test
	void aNewRowMustBeAFreshDraftOrImport() {
		ConfigContent content = content("Inserted in SQL");
		String insert = """
				insert into config_versions (id, market_id, config_type, config_key, version_number, status,
				  approval_required, schema_version, content, content_hash, revision, created_by_type, created_by_id,
				  created_at, updated_by_type, updated_by_id, updated_at, effective_from, published_by_type,
				  published_by_id, published_at)
				values (:id, :market, 'administration.test-policy', :key, 1, :status, false, 1, :content, :hash,
				  :revision, 'STAFF', 'staff-sql', now(), 'STAFF', 'staff-sql', now(), :effective, :publishedType,
				  :publishedId, :publishedAt)""";
		Map<String, @Nullable Object> published = new java.util.HashMap<>(Map.of("id", UuidV7.next(), "market",
				ETHIOPIA, "key", this.key, "status", "PUBLISHED", "content", content.json(), "hash", content.hash(),
				"revision", 0, "publishedType", "STAFF", "publishedId", "staff-sql"));
		published.put("effective", java.time.OffsetDateTime.now());
		published.put("publishedAt", java.time.OffsetDateTime.now());

		assertRestricted(insert, published);

		Map<String, @Nullable Object> revised = new java.util.HashMap<>(published);
		revised.putAll(Map.of("id", UuidV7.next(), "status", "DRAFT", "revision", 3));
		revised.put("effective", null);
		revised.put("publishedType", null);
		revised.put("publishedId", null);
		revised.put("publishedAt", null);
		assertRestricted(insert, revised);

		Map<String, @Nullable Object> fresh = new java.util.HashMap<>(revised);
		fresh.putAll(Map.of("id", UuidV7.next(), "revision", 0));
		assertThat(this.jdbc.sql(insert).params(fresh).update()).isEqualTo(1);
	}

	@Test
	void theEditsAreAppendOnly() {
		ConfigVersion draft = draft(TestConfigTypes.POLICY, content("Illustrative v1"), MAKER);
		Map<String, Object> id = Map.of("id", draft.id());

		assertRestricted("update config_version_edits set actor_id = 'someone-else' where version_id = :id", id);
		assertRestricted("delete from config_version_edits where version_id = :id", id);
		// Only the config_versions trigger writes edits, so nobody can forge a revision's maker.
		assertRestricted("""
				insert into config_version_edits (version_id, market_id, revision, actor_type, actor_id,
				  content_hash, edited_at)
				select id, market_id, 99, 'STAFF', 'staff-forged', content_hash, now()
				from config_versions where id = :id""", id);
	}

	@Test
	void theSourceCreatorAndEditorsOfAnImportCannotApproveIt() {
		ConfigContent content = content("Imported");
		ConfigBundle bundle = new ConfigBundle("staging", Instant.parse("2026-12-01T00:00:00Z"), ETHIOPIA,
				TestConfigTypes.POLICY.name(), this.key, UuidV7.next(), 4, 1, Instant.parse("2026-12-01T00:00:00Z"),
				null, new SourceMakers(Actor.staff("staff-source-creator"),
						List.of(Actor.staff("staff-source-creator"), Actor.staff("staff-source-editor")),
						Actor.staff("staff-source-publisher")),
				content);
		ConfigVersion imported = inEthiopia(() -> this.promotion.importForApproval(TestConfigTypes.POLICY, bundle,
				null, ConfigAction.by(Actor.staff("staff-importer"), "admin-console")));
		String approveAs = """
				update config_versions set status = 'PUBLISHED', effective_from = now(), published_at = now(),
				  published_by_type = 'STAFF', published_by_id = :approver, updated_at = now() where id = :id""";

		assertRestricted(approveAs, Map.of("approver", "staff-importer", "id", imported.id()));
		assertRestricted(approveAs, Map.of("approver", "staff-source-creator", "id", imported.id()));
		assertRestricted(approveAs, Map.of("approver", "staff-source-editor", "id", imported.id()));
		assertThat(this.jdbc.sql(approveAs).params(Map.of("approver", "staff-checker", "id", imported.id())).update())
			.isEqualTo(1);
	}

	@Test
	void neitherTableCanBeTruncated() {
		assertTruncateRestricted("truncate config_version_edits");
		assertTruncateRestricted("truncate config_versions, config_version_edits");
	}

	private void assertTruncateRestricted(String sql) {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		Throwable failure = transaction.execute(status -> {
			status.setRollbackOnly();
			try {
				this.jdbc.sql(sql).update();
				return null;
			}
			catch (DataAccessException ex) {
				return ex;
			}
		});
		assertThat(failure).as(sql).isNotNull();
		assertThat(sqlState(failure)).as(sql).isEqualTo(RESTRICT_VIOLATION);
	}

	private void assertRestricted(String sql, Map<String, ? extends @Nullable Object> params) {
		assertThatExceptionOfType(DataAccessException.class).as(sql)
			.isThrownBy(() -> this.jdbc.sql(sql).params(params).update())
			.satisfies(ex -> assertThat(sqlState(ex)).as(sql).isEqualTo(RESTRICT_VIOLATION));
	}

	private void assertCheckViolated(String constraint, String sql, Map<String, ?> params) {
		assertThatExceptionOfType(DataAccessException.class).as(sql)
			.isThrownBy(() -> this.jdbc.sql(sql).params(params).update())
			.satisfies(ex -> {
				assertThat(sqlState(ex)).as(sql).isEqualTo(CHECK_VIOLATION);
				assertThat(ex.getMostSpecificCause().getMessage()).contains(constraint);
			});
	}

	private static @Nullable String sqlState(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql) {
				return sql.getSQLState();
			}
		}
		return null;
	}

	private ConfigVersion draft(ConfigType type, ConfigContent content, ConfigAction action) {
		return inEthiopia(() -> this.versions.createDraft(type, this.key, content, null, action));
	}

	private ConfigVersion published(ConfigType type, ConfigContent content) {
		return inEthiopia(() -> this.versions.publish(type, draft(type, content, MAKER).id(), null, MAKER));
	}

	private static ConfigContent content(String name) {
		return ConfigContent.parse("{\"name\": \"" + name + "\"}");
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
