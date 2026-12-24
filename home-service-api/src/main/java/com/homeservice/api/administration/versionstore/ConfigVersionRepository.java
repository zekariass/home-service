package com.homeservice.api.administration.versionstore;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.administration.versioning.ConfigBundle;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersion.ImportProvenance;
import com.homeservice.api.administration.versioning.ConfigVersion.SourceMakers;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Plain SQL on {@code config_versions} (Design §15.3): versions are inserted and moved through
 * their lifecycle with explicit, guarded updates, which the table's trigger checks again. Every
 * query filters on the market it is given; the services pass the current market.
 */
@Repository
class ConfigVersionRepository {

	/** First key of the advisory locks this class takes ('CNFV'), to keep them apart from others. */
	private static final int LOCK_CLASS = 0x434E4656;

	private static final String COLUMNS = """
			id, market_id, config_type, config_key, version_number, status, approval_required, schema_version, content,
			content_hash, based_on_number, change_summary, revision, source_environment, source_version_id,
			source_version_number, source_makers::text as source_makers,
			created_by_type, created_by_id, created_at, updated_by_type, updated_by_id, updated_at,
			requested_effective_from, submitted_by_type, submitted_by_id, submitted_at,
			effective_from, published_by_type, published_by_id, published_at,
			closed_by_type, closed_by_id, closed_at, closed_reason""";

	private static final JsonMapper MAKERS_MAPPER = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	ConfigVersionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Serialises changes to one key's versions (numbering, open drafts, publication order) until
	 * the transaction ends.
	 */
	void lockKey(UUID marketId, String type, String key) {
		this.jdbc.sql("select pg_advisory_xact_lock(:lockClass, hashtext(:lockKey))")
			.param("lockClass", LOCK_CLASS)
			.param("lockKey", marketId + "|" + type + "|" + key)
			.query((rs, rowNum) -> 1)
			.single();
	}

	Optional<ConfigVersion> find(UUID marketId, UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from config_versions where market_id = :marketId and id = :id")
			.param("marketId", marketId)
			.param("id", id)
			.query(ConfigVersionRepository::version)
			.optional();
	}

	/** The version, locked until the transaction ends. */
	Optional<ConfigVersion> findForUpdate(UUID marketId, UUID id) {
		return this.jdbc
			.sql("select " + COLUMNS + " from config_versions where market_id = :marketId and id = :id for update")
			.param("marketId", marketId)
			.param("id", id)
			.query(ConfigVersionRepository::version)
			.optional();
	}

	Optional<ConfigVersion> findByNumber(UUID marketId, String type, String key, int number) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key
				  and version_number = :number""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.param("number", number)
			.query(ConfigVersionRepository::version)
			.optional();
	}

	/**
	 * The version in effect at {@code at}: published with the latest effective time at or before
	 * it (the higher number on a tie), counting versions archived only after {@code at}.
	 */
	Optional<ConfigVersion> activeAt(UUID marketId, String type, String key, Instant at) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key
				  and effective_from <= :at
				  and (status = 'PUBLISHED' or (status = 'ARCHIVED' and closed_at > :at))
				order by effective_from desc, version_number desc
				limit 1""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.param("at", utc(at))
			.query(ConfigVersionRepository::version)
			.optional();
	}

	/** The published version that takes effect last, scheduled ones included. */
	Optional<ConfigVersion> latestPublished(UUID marketId, String type, String key) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key and status = 'PUBLISHED'
				order by effective_from desc, version_number desc
				limit 1""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.query(ConfigVersionRepository::version)
			.optional();
	}

	boolean hasOpenVersion(UUID marketId, String type, String key) {
		return this.jdbc.sql("""
				select count(*) from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key
				  and status in ('DRAFT', 'PENDING_APPROVAL')""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.query(Long.class)
			.single() > 0;
	}

	int nextNumber(UUID marketId, String type, String key) {
		return this.jdbc.sql("""
				select coalesce(max(version_number), 0) + 1 from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.query(Integer.class)
			.single();
	}

	List<ConfigVersion> history(UUID marketId, String type, String key) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key
				order by version_number""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.query(ConfigVersionRepository::version)
			.list();
	}

	/**
	 * Inserts a new version.
	 * @throws ConfigVersionConflictException if the key already has an open version or the
	 * number is taken (a concurrent insert that bypassed the key lock)
	 */
	void insert(NewVersion version) {
		try {
			this.jdbc.sql("insert into config_versions (" + """
					id, market_id, config_type, config_key, version_number, status, approval_required, schema_version,
					content, content_hash, based_on_number, change_summary, revision, source_environment,
					source_version_id, source_version_number, source_makers, created_by_type, created_by_id,
					created_at, updated_by_type, updated_by_id, updated_at, requested_effective_from,
					submitted_by_type, submitted_by_id, submitted_at)
					values (:id, :marketId, :type, :key, :number, :status, :approvalRequired, :schemaVersion,
					:content, :contentHash, :basedOnNumber, :changeSummary, 0, :sourceEnvironment,
					:sourceVersionId, :sourceVersionNumber, cast(:sourceMakers as jsonb), :actorType, :actorId,
					:at, :actorType, :actorId, :at, :requestedEffectiveFrom,
					:submittedByType, :submittedById, :submittedAt)""")
				.param("id", version.id())
				.param("marketId", version.marketId())
				.param("type", version.type())
				.param("key", version.key())
				.param("number", version.number())
				.param("status", version.status().name())
				.param("approvalRequired", version.approvalRequired())
				.param("schemaVersion", version.schemaVersion())
				.param("content", version.content().json())
				.param("contentHash", version.content().hash())
				.param("basedOnNumber", version.basedOnNumber())
				.param("changeSummary", version.changeSummary())
				.param("sourceEnvironment",
						(version.imported() != null) ? version.imported().sourceEnvironment() : null)
				.param("sourceVersionId", (version.imported() != null) ? version.imported().sourceVersionId() : null)
				.param("sourceVersionNumber",
						(version.imported() != null) ? version.imported().sourceVersionNumber() : null)
				.param("sourceMakers",
						(version.imported() != null) ? makersJson(version.imported().sourceMakers()) : null)
				.param("actorType", version.actor().type().name())
				.param("actorId", version.actor().id())
				.param("at", utc(version.at()))
				.param("requestedEffectiveFrom", utcOrNull(version.requestedEffectiveFrom()))
				.param("submittedByType", version.submitted() ? version.actor().type().name() : null)
				.param("submittedById", version.submitted() ? version.actor().id() : null)
				.param("submittedAt", version.submitted() ? utc(version.at()) : null)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw new ConfigVersionConflictException(("Config %s/%s already has an open version (a draft or one "
					+ "awaiting approval): finish or discard it first").formatted(version.type(), version.key()), ex);
		}
	}

	/** Replaces a draft's content if it is still a draft at {@code expectedRevision}. */
	boolean updateDraft(UUID marketId, UUID id, long expectedRevision, ConfigContent content,
			@Nullable String changeSummary, Actor actor, Instant at) {
		return this.jdbc.sql("""
				update config_versions
				   set content = :content, content_hash = :contentHash, change_summary = :changeSummary,
				       revision = revision + 1, updated_by_type = :actorType, updated_by_id = :actorId, updated_at = :at
				 where market_id = :marketId and id = :id and status = 'DRAFT' and revision = :expectedRevision""")
			.param("content", content.json())
			.param("contentHash", content.hash())
			.param("changeSummary", changeSummary)
			.param("actorType", actor.type().name())
			.param("actorId", actor.id())
			.param("at", utc(at))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedRevision", expectedRevision)
			.update() == 1;
	}

	void markSubmitted(UUID marketId, UUID id, @Nullable Instant requestedEffectiveFrom, Actor actor, Instant at) {
		single(this.jdbc.sql("""
				update config_versions
				   set status = 'PENDING_APPROVAL', requested_effective_from = :requested,
				       submitted_by_type = :actorType, submitted_by_id = :actorId, submitted_at = :at, updated_at = :at
				 where market_id = :marketId and id = :id and status = 'DRAFT'""")
			.param("requested", utcOrNull(requestedEffectiveFrom))
			.param("actorType", actor.type().name())
			.param("actorId", actor.id())
			.param("at", utc(at))
			.param("marketId", marketId)
			.param("id", id)
			.update(), id);
	}

	void markPublished(UUID marketId, UUID id, Status from, Instant effectiveFrom, Actor actor, Instant at) {
		single(this.jdbc.sql("""
				update config_versions
				   set status = 'PUBLISHED', effective_from = :effectiveFrom,
				       published_by_type = :actorType, published_by_id = :actorId, published_at = :at, updated_at = :at
				 where market_id = :marketId and id = :id and status = :from""")
			.param("effectiveFrom", utc(effectiveFrom))
			.param("actorType", actor.type().name())
			.param("actorId", actor.id())
			.param("at", utc(at))
			.param("marketId", marketId)
			.param("id", id)
			.param("from", from.name())
			.update(), id);
	}

	void markClosed(UUID marketId, UUID id, Status from, Status to, Actor actor, Instant at, @Nullable String reason) {
		single(this.jdbc.sql("""
				update config_versions
				   set status = :to, closed_by_type = :actorType, closed_by_id = :actorId, closed_at = :at,
				       closed_reason = :reason, updated_at = :at
				 where market_id = :marketId and id = :id and status = :from""")
			.param("to", to.name())
			.param("actorType", actor.type().name())
			.param("actorId", actor.id())
			.param("at", utc(at))
			.param("reason", reason)
			.param("marketId", marketId)
			.param("id", id)
			.param("from", from.name())
			.update(), id);
	}

	private static void single(int updated, UUID id) {
		if (updated != 1) {
			throw new ConfigVersionConflictException("Config version " + id + " changed while it was being updated");
		}
	}

	/** PostgreSQL keeps microseconds; truncating first makes what is returned equal what is stored. */
	static Instant micros(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS);
	}

	private static OffsetDateTime utc(Instant instant) {
		return micros(instant).atOffset(ZoneOffset.UTC);
	}

	private static @Nullable OffsetDateTime utcOrNull(@Nullable Instant instant) {
		return (instant != null) ? utc(instant) : null;
	}

	private static ConfigVersion version(ResultSet rs, int rowNum) throws SQLException {
		UUID id = rs.getObject("id", UUID.class);
		// Kept as stored: the database checks that content_hash is its hash, and re-canonicalising
		// it here would tie old versions to the current code's canonical form.
		ConfigContent content = ConfigContent.ofStored(rs.getString("content"));
		String sourceEnvironment = rs.getString("source_environment");
		ImportProvenance imported = (sourceEnvironment != null)
				? new ImportProvenance(sourceEnvironment, rs.getObject("source_version_id", UUID.class),
						rs.getInt("source_version_number"), makers(rs.getString("source_makers")))
				: null;
		return new ConfigVersion(id, rs.getObject("market_id", UUID.class), rs.getString("config_type"),
				rs.getString("config_key"), rs.getInt("version_number"), Status.valueOf(rs.getString("status")),
				rs.getBoolean("approval_required"), rs.getInt("schema_version"), content,
				rs.getObject("based_on_number", Integer.class),
				rs.getString("change_summary"), rs.getLong("revision"),
				Objects.requireNonNull(actor(rs, "created_by")), instant(rs, "created_at"),
				Objects.requireNonNull(actor(rs, "updated_by")), instant(rs, "updated_at"),
				instantOrNull(rs, "requested_effective_from"), actor(rs, "submitted_by"),
				instantOrNull(rs, "submitted_at"), instantOrNull(rs, "effective_from"), actor(rs, "published_by"),
				instantOrNull(rs, "published_at"), actor(rs, "closed_by"), instantOrNull(rs, "closed_at"),
				rs.getString("closed_reason"), imported);
	}

	private static @Nullable Actor actor(ResultSet rs, String prefix) throws SQLException {
		String type = rs.getString(prefix + "_type");
		return (type != null) ? new Actor(ActorType.valueOf(type), rs.getString(prefix + "_id")) : null;
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		return Objects.requireNonNull(instantOrNull(rs, column), column);
	}

	private static @Nullable Instant instantOrNull(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return (value != null) ? value.toInstant() : null;
	}

	/** Everyone who created or edited the version, in the order of their first revision. */
	List<Actor> editors(UUID marketId, UUID versionId) {
		return this.jdbc.sql("""
				select actor_type, actor_id from config_version_edits
				where market_id = :marketId and version_id = :versionId
				group by actor_type, actor_id
				order by min(revision)""")
			.param("marketId", marketId)
			.param("versionId", versionId)
			.query((rs, rowNum) -> new Actor(ActorType.valueOf(rs.getString("actor_type")), rs.getString("actor_id")))
			.list();
	}

	/** Whether the source version was already imported for this key, and not rejected. */
	boolean alreadyImported(UUID marketId, String type, String key, UUID sourceVersionId) {
		return this.jdbc.sql("""
				select count(*) from config_versions
				where market_id = :marketId and config_type = :type and config_key = :key
				  and source_version_id = :sourceVersionId and status <> 'REJECTED'""")
			.param("marketId", marketId)
			.param("type", type)
			.param("key", key)
			.param("sourceVersionId", sourceVersionId)
			.query(Long.class)
			.single() > 0;
	}

	private static String makersJson(SourceMakers makers) {
		ObjectNode json = MAKERS_MAPPER.createObjectNode();
		json.put("createdBy", ConfigBundle.actorText(makers.createdBy()));
		ArrayNode editors = json.putArray("editors");
		makers.editors().forEach(editor -> editors.add(ConfigBundle.actorText(editor)));
		json.put("publishedBy", ConfigBundle.actorText(makers.publishedBy()));
		return MAKERS_MAPPER.writeValueAsString(json);
	}

	private static SourceMakers makers(String json) {
		JsonNode node = MAKERS_MAPPER.readTree(json);
		List<Actor> editors = new ArrayList<>();
		node.get("editors").values().forEach(editor -> editors.add(ConfigBundle.parseActor(editor.asString())));
		return new SourceMakers(ConfigBundle.parseActor(node.get("createdBy").asString()), editors,
				ConfigBundle.parseActor(node.get("publishedBy").asString()));
	}

	/**
	 * A version to insert: a draft, or an import awaiting approval ({@code submitted}).
	 */
	record NewVersion(UUID id, UUID marketId, String type, String key, int number, Status status,
			boolean approvalRequired, int schemaVersion,
			ConfigContent content, @Nullable Integer basedOnNumber, @Nullable String changeSummary,
			@Nullable ImportProvenance imported, Actor actor, Instant at, boolean submitted,
			@Nullable Instant requestedEffectiveFrom) {

	}

}
