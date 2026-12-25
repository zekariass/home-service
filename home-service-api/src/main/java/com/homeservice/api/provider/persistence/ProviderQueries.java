package com.homeservice.api.provider.persistence;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentStatus;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The provider module's JDBC reads: list filters and the market's seeded provider configuration.
 * JDBC is not market-scoped, so every query names {@code market_id} itself, from
 * {@link MarketScope#require()}. No query or parameter is logged here; names and phone numbers in
 * a search are bound as parameters, never written into the SQL.
 */
@Component
public class ProviderQueries {

	private final JdbcClient jdbc;

	ProviderQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The filters of the staff provider list; every one is a code, an ID or a status. */
	public record ProviderFilter(Collection<ProviderStatus> statuses, @Nullable PipelineStage stage,
			@Nullable String categoryCode, @Nullable String skillCode, @Nullable UUID zoneId,
			@Nullable String reference) {
	}

	/** The IDs of a page of providers, newest first, after the cursor's ID. */
	public List<UUID> findProviderIds(ProviderFilter filter, @Nullable UUID after, int limit) {
		StringBuilder sql = new StringBuilder("select p.id from providers p where p.market_id = :marketId"
				+ " and p.status in (:statuses)");
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		parameters.put("statuses", filter.statuses().stream().map(Enum::name).toList());
		if (filter.stage() != null) {
			sql.append(" and p.current_stage = :stage");
			parameters.put("stage", filter.stage().name());
		}
		if (filter.categoryCode() != null) {
			sql.append(" and exists (select 1 from provider_category_activations a where a.market_id = :marketId"
					+ " and a.provider_id = p.id and a.active and a.category_code = :categoryCode)");
			parameters.put("categoryCode", filter.categoryCode());
		}
		if (filter.skillCode() != null) {
			sql.append(" and exists (select 1 from provider_skills s where s.market_id = :marketId"
					+ " and s.provider_id = p.id and s.skill_code = :skillCode)");
			parameters.put("skillCode", filter.skillCode());
		}
		if (filter.zoneId() != null) {
			sql.append(" and exists (select 1 from provider_zones z where z.market_id = :marketId"
					+ " and z.provider_id = p.id and z.kind = 'COVERAGE' and z.coverage_zone_id = :zoneId)");
			parameters.put("zoneId", filter.zoneId());
		}
		if (filter.reference() != null) {
			sql.append(" and p.reference = :reference");
			parameters.put("reference", filter.reference());
		}
		return page(sql, parameters, after, limit);
	}

	/**
	 * The IDs of a page of providers whose phone number is {@code phoneNumber}, or whose full name
	 * contains {@code namePart} (case-insensitive), newest first.
	 */
	public List<UUID> searchProviderIds(@Nullable String phoneNumber, @Nullable String namePart,
			@Nullable Collection<ProviderStatus> statuses, @Nullable UUID after, int limit) {
		StringBuilder sql = new StringBuilder("select p.id from providers p where p.market_id = :marketId and (");
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		List<String> matches = new ArrayList<>();
		if (phoneNumber != null) {
			matches.add("p.phone_number = :phoneNumber");
			parameters.put("phoneNumber", phoneNumber);
		}
		if (namePart != null) {
			matches.add("lower(p.full_name) like :namePattern escape '\\'");
			parameters.put("namePattern", "%" + escapeLike(namePart.toLowerCase(java.util.Locale.ROOT)) + "%");
		}
		if (matches.isEmpty()) {
			return List.of();
		}
		sql.append(String.join(" or ", matches)).append(")");
		if (statuses != null) {
			sql.append(" and p.status in (:statuses)");
			parameters.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		return page(sql, parameters, after, limit);
	}

	private List<UUID> page(StringBuilder sql, Map<String, Object> parameters, @Nullable UUID after, int limit) {
		if (after != null) {
			sql.append(" and p.id < :after");
			parameters.put("after", after);
		}
		sql.append(" order by p.id desc limit :limit");
		parameters.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(parameters).query(UUID.class).list();
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	/** Where a page of the document queue starts: after this sort key and ID. */
	public record DocumentCursor(@Nullable String sortKey, UUID id) {
	}

	/** A document's ID with its sort key, for the next page's cursor. */
	public record DocumentKey(UUID id, @Nullable String sortKey) {
	}

	/**
	 * The keys of a page of the document queues: with {@code expiresBefore}, documents expiring
	 * before that date, soonest first; otherwise oldest submission first.
	 */
	public List<DocumentKey> findDocumentKeys(Collection<ProviderDocumentStatus> statuses,
			Collection<ProviderDocumentKind> kinds, @Nullable LocalDate expiresBefore, @Nullable DocumentCursor after,
			int limit) {
		if (statuses.isEmpty() || kinds.isEmpty()) {
			return List.of();
		}
		String key = (expiresBefore != null) ? "d.expires_on::text" : "to_char(d.submitted_at at time zone 'UTC',"
				+ " 'YYYY-MM-DD\"T\"HH24:MI:SS.US')";
		StringBuilder sql = new StringBuilder("select d.id, " + key + " as sort_key from provider_documents d"
				+ " where d.market_id = :marketId and d.status in (:statuses) and d.kind in (:kinds)");
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		parameters.put("statuses", statuses.stream().map(Enum::name).toList());
		parameters.put("kinds", kinds.stream().map(Enum::name).toList());
		if (expiresBefore != null) {
			sql.append(" and d.expires_on < :expiresBefore");
			parameters.put("expiresBefore", expiresBefore);
		}
		// Documents without a sort key (never submitted) come last, ordered by ID.
		String ordered = "coalesce(" + key + ", '~')";
		if (after != null) {
			sql.append(" and (" + ordered + ", d.id) > (:afterKey, :afterId)");
			parameters.put("afterKey", (after.sortKey() == null) ? "~" : after.sortKey());
			parameters.put("afterId", after.id());
		}
		sql.append(" order by " + ordered + ", d.id limit :limit");
		parameters.put("limit", limit);
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new DocumentKey(rs.getObject("id", UUID.class), rs.getString("sort_key")))
			.list();
	}

	/** The market's provider settings, if seeded. */
	public Optional<SettingsRow> findSettings() {
		return this.jdbc
			.sql("select document_expiry_warning_days, document_expiry_warning_days_illustrative"
					+ " from provider_settings where market_id = :marketId")
			.param("marketId", MarketScope.require())
			.query((rs, row) -> new SettingsRow(rs.getInt(1), rs.getBoolean(2)))
			.optional();
	}

	public record SettingsRow(int documentExpiryWarningDays, boolean illustrative) {
	}

	/** The market's requirement sets, by risk tier code. */
	public List<RequirementSetRow> findRequirementSets() {
		return this.jdbc
			.sql("select risk_tier_code, required_stages, vetting_approval_required, illustrative"
					+ " from provider_requirement_sets where market_id = :marketId order by risk_tier_code")
			.param("marketId", MarketScope.require())
			.query((rs, row) -> new RequirementSetRow(rs.getString(1),
					strings(rs, 2).stream().map(PipelineStage::valueOf).sorted().toList(), rs.getBoolean(3),
					rs.getBoolean(4)))
			.list();
	}

	public record RequirementSetRow(String riskTierCode, List<PipelineStage> requiredStages,
			boolean vettingApprovalRequired, boolean illustrative) {
	}

	/** The market's skills, in their order, with names and certification levels (lowest first). */
	public List<SkillDefinitionRow> findSkillDefinitions() {
		UUID marketId = MarketScope.require();
		Map<UUID, List<NameRow>> skillNames = names("select n.skill_definition_id, n.language_code, n.name,"
				+ " n.needs_review from provider_skill_definition_names n join provider_skill_definitions s"
				+ " on s.id = n.skill_definition_id where s.market_id = :marketId order by n.language_code", marketId);
		Map<UUID, List<NameRow>> levelNames = names("select n.certification_level_id, n.language_code, n.name,"
				+ " n.needs_review from provider_certification_level_names n join provider_certification_levels l"
				+ " on l.id = n.certification_level_id where l.market_id = :marketId order by n.language_code",
				marketId);
		Map<UUID, List<LevelRow>> levels = new LinkedHashMap<>();
		this.jdbc
			.sql("select id, skill_definition_id, code from provider_certification_levels where market_id = :marketId"
					+ " order by sort_order, code")
			.param("marketId", marketId)
			.query((rs, row) -> {
				UUID id = rs.getObject(1, UUID.class);
				levels.computeIfAbsent(rs.getObject(2, UUID.class), skill -> new ArrayList<>())
					.add(new LevelRow(rs.getString(3), levelNames.getOrDefault(id, List.of())));
				return id;
			})
			.list();
		return this.jdbc
			.sql("select id, code, category_code, illustrative from provider_skill_definitions"
					+ " where market_id = :marketId order by sort_order, code")
			.param("marketId", marketId)
			.query((rs, row) -> {
				UUID id = rs.getObject(1, UUID.class);
				return new SkillDefinitionRow(rs.getString(2), rs.getString(3), rs.getBoolean(4),
						skillNames.getOrDefault(id, List.of()), levels.getOrDefault(id, List.of()));
			})
			.list();
	}

	private Map<UUID, List<NameRow>> names(String sql, UUID marketId) {
		Map<UUID, List<NameRow>> names = new LinkedHashMap<>();
		this.jdbc.sql(sql).param("marketId", marketId).query((rs, row) -> {
			names.computeIfAbsent(rs.getObject(1, UUID.class), id -> new ArrayList<>())
				.add(new NameRow(rs.getString(2), rs.getString(3), rs.getBoolean(4)));
			return row;
		}).list();
		return names;
	}

	public record SkillDefinitionRow(String code, String categoryCode, boolean illustrative, List<NameRow> names,
			List<LevelRow> levels) {
	}

	public record LevelRow(String code, List<NameRow> names) {
	}

	public record NameRow(String languageCode, String name, boolean needsReview) {
	}

	private static List<String> strings(ResultSet rs, int column) throws SQLException {
		Array array = rs.getArray(column);
		if (array == null) {
			return List.of();
		}
		return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
	}

}
