package com.homeservice.api.fulfilment.persistence;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.shared.market.MarketScope;

/**
 * The rating rows JPA does not map: aspect scores, the providers a rating counts for, and the
 * providers' published summaries with their contributors. Plain JDBC, so every statement binds
 * {@code market_id = :marketId} itself ({@link MarketScope#require()}). Never reads or writes feedback.
 */
@Repository
public class RatingQueries {

	/** The overall average's aspect code in the summary tables. */
	public static final String OVERALL = "";

	private final JdbcClient jdbc;

	RatingQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** One aspect's score. */
	public record AspectScore(String code, int score) {
	}

	/** A published average: its contributors' count and score sum, and the slot it was published at. */
	public record SummaryRow(String aspectCode, int count, long sum, LocalDate publishedOn) {
	}

	/** A position in the newest-first list of ratings. */
	public record Position(Instant submittedAt, UUID id) {
	}

	public void insertAspects(UUID ratingId, List<AspectScore> aspects) {
		for (AspectScore aspect : aspects) {
			this.jdbc.sql("""
					insert into fulfilment_rating_aspects (rating_id, market_id, aspect_code, score)
					values (:ratingId, :marketId, :code, :score)""")
				.param("ratingId", ratingId)
				.param("marketId", MarketScope.require())
				.param("code", aspect.code())
				.param("score", aspect.score())
				.update();
		}
	}

	public void insertProviders(UUID ratingId, Collection<UUID> providerIds) {
		for (UUID providerId : providerIds) {
			this.jdbc.sql("""
					insert into fulfilment_rating_providers (rating_id, market_id, provider_id)
					values (:ratingId, :marketId, :providerId)""")
				.param("ratingId", ratingId)
				.param("marketId", MarketScope.require())
				.param("providerId", providerId)
				.update();
		}
	}

	/** Each rating's aspect scores, in code order. */
	public Map<UUID, List<AspectScore>> aspectsOf(Collection<UUID> ratingIds) {
		Map<UUID, List<AspectScore>> aspects = new HashMap<>();
		if (ratingIds.isEmpty()) {
			return aspects;
		}
		this.jdbc.sql("""
				select rating_id, aspect_code, score from fulfilment_rating_aspects
				where market_id = :marketId and rating_id in (:ids) order by aspect_code""")
			.param("marketId", MarketScope.require())
			.param("ids", ratingIds)
			.query((rs, n) -> {
				aspects.computeIfAbsent(rs.getObject("rating_id", UUID.class), id -> new ArrayList<>())
					.add(new AspectScore(rs.getString("aspect_code"), rs.getInt("score")));
				return 1;
			})
			.list();
		return aspects;
	}

	/** Each rating's providers, in ID order. */
	public Map<UUID, List<UUID>> providersOf(Collection<UUID> ratingIds) {
		Map<UUID, List<UUID>> providers = new HashMap<>();
		if (ratingIds.isEmpty()) {
			return providers;
		}
		this.jdbc.sql("""
				select rating_id, provider_id from fulfilment_rating_providers
				where market_id = :marketId and rating_id in (:ids) order by provider_id""")
			.param("marketId", MarketScope.require())
			.param("ids", ratingIds)
			.query((rs, n) -> {
				providers.computeIfAbsent(rs.getObject("rating_id", UUID.class), id -> new ArrayList<>())
					.add(rs.getObject("provider_id", UUID.class));
				return 1;
			})
			.list();
		return providers;
	}

	/**
	 * The IDs of a page of ratings, newest first, after {@code after}, with the filters given: one
	 * more than {@code limit} tells the caller there is a next page.
	 */
	public List<UUID> page(@Nullable UUID providerId, @Nullable Integer maxOverall, @Nullable String visibility,
			@Nullable Position after, int limit) {
		StringBuilder sql = new StringBuilder("select r.id from fulfilment_ratings r where r.market_id = :marketId");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", MarketScope.require());
		if (providerId != null) {
			sql.append(" and exists (select 1 from fulfilment_rating_providers p where p.market_id = :marketId"
					+ " and p.rating_id = r.id and p.provider_id = :providerId)");
			params.put("providerId", providerId);
		}
		if (maxOverall != null) {
			sql.append(" and r.overall <= :maxOverall");
			params.put("maxOverall", maxOverall);
		}
		if (visibility != null) {
			sql.append(" and r.visibility = :visibility");
			params.put("visibility", visibility);
		}
		if (after != null) {
			sql.append(" and (r.submitted_at, r.id) < (:afterAt, :afterId)");
			params.put("afterAt", Timestamp.from(after.submittedAt()));
			params.put("afterId", after.id());
		}
		sql.append(" order by r.submitted_at desc, r.id desc limit :limit");
		params.put("limit", limit + 1);
		return this.jdbc.sql(sql.toString()).params(params).query(UUID.class).list();
	}

	// The provider's summary (RATINGS AND FEEDBACK: batches, slots, bands and the minimum)

	/**
	 * Step (R) of the lock order: the provider's rating-summary lock, a transaction-scoped advisory
	 * lock taken by every change to a rating that counts for them (in ascending provider ID order),
	 * so two changes count their batches one after the other. Released when the transaction ends.
	 */
	public void lockSummary(UUID providerId) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", summaryLockKey(providerId))
			.query((rs, n) -> 1)
			.single();
	}

	/**
	 * The publication handler's form of {@link #lockSummary}: never waits, so it never waits on a
	 * request that holds the lock. False when another transaction holds it.
	 */
	public boolean tryLockSummary(UUID providerId) {
		return Boolean.TRUE.equals(this.jdbc.sql("select pg_try_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", summaryLockKey(providerId))
			.query(Boolean.class)
			.single());
	}

	private static String summaryLockKey(UUID providerId) {
		return "fulfilment.rating-summary:" + providerId;
	}

	/**
	 * Each average's net changes since its last publication: the ratings that count in it now but did
	 * not, plus the ones that did but no longer count (hidden, or their visit completed before
	 * {@code periodStart}). Averages without a change are left out.
	 */
	public Map<String, Integer> netChanges(UUID providerId, Instant periodStart) {
		Map<String, Integer> changes = new HashMap<>();
		this.jdbc.sql("with current_contributors as (" + CURRENT + """
				), published as (
				    select rating_id, aspect_code from fulfilment_rating_summary_contributors
				    where market_id = :marketId and provider_id = :providerId)
				select coalesce(c.aspect_code, p.aspect_code) as aspect_code, count(*) as changes
				from current_contributors c
				full join published p on p.rating_id = c.rating_id and p.aspect_code = c.aspect_code
				where c.rating_id is null or p.rating_id is null
				group by 1""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("periodStart", Timestamp.from(periodStart))
			.query((rs, n) -> {
				changes.put(rs.getString("aspect_code"), rs.getInt("changes"));
				return 1;
			})
			.list();
		return changes;
	}

	/**
	 * Publishes one average: its contributors become the ones that count now, and its count and sum
	 * theirs, published at {@code slotDate}.
	 */
	public void publish(UUID providerId, String aspectCode, Instant periodStart, LocalDate slotDate, Instant now) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("""
				delete from fulfilment_rating_summary_contributors
				where market_id = :marketId and provider_id = :providerId and aspect_code = :code""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("code", aspectCode)
			.update();
		this.jdbc.sql("insert into fulfilment_rating_summary_contributors (market_id, provider_id, aspect_code, "
				+ "rating_id) select :marketId, :providerId, aspect_code, rating_id from (" + CURRENT
				+ ") c where c.aspect_code = :code")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("periodStart", Timestamp.from(periodStart))
			.param("code", aspectCode)
			.update();
		this.jdbc.sql("insert into fulfilment_rating_summaries (market_id, provider_id, aspect_code, "
				+ "contributor_count, score_sum, published_on, created_at, updated_at) "
				+ "select :marketId, :providerId, :code, count(*), coalesce(sum(score), 0), :slotDate, :now, :now from ("
				+ CURRENT + ") c where c.aspect_code = :code "
				+ "on conflict (market_id, provider_id, aspect_code) do update set contributor_count = "
				+ "excluded.contributor_count, score_sum = excluded.score_sum, published_on = excluded.published_on, "
				+ "updated_at = excluded.updated_at")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("periodStart", Timestamp.from(periodStart))
			.param("code", aspectCode)
			.param("slotDate", Date.valueOf(slotDate))
			.param("now", Timestamp.from(now))
			.update();
	}

	/** The provider's published averages. */
	public List<SummaryRow> summaries(UUID providerId) {
		return this.jdbc.sql("""
				select aspect_code, contributor_count, score_sum, published_on from fulfilment_rating_summaries
				where market_id = :marketId and provider_id = :providerId order by aspect_code""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.query((rs, n) -> new SummaryRow(rs.getString("aspect_code"), rs.getInt("contributor_count"),
					rs.getLong("score_sum"), rs.getObject("published_on", LocalDate.class)))
			.list();
	}

	/**
	 * The contributions that count now for {@code :providerId}: each VISIBLE rating of theirs whose
	 * visit completed after {@code :periodStart}, once overall and once per aspect it scores.
	 */
	private static final String CURRENT = """
			select r.id as rating_id, '' as aspect_code, r.overall as score
			from fulfilment_ratings r
			join fulfilment_rating_providers rp on rp.rating_id = r.id and rp.market_id = :marketId
			where r.market_id = :marketId and rp.provider_id = :providerId and r.visibility = 'VISIBLE'
			    and r.visit_completed_at > :periodStart
			union all
			select r.id, a.aspect_code, a.score
			from fulfilment_ratings r
			join fulfilment_rating_providers rp on rp.rating_id = r.id and rp.market_id = :marketId
			join fulfilment_rating_aspects a on a.rating_id = r.id and a.market_id = :marketId
			where r.market_id = :marketId and rp.provider_id = :providerId and r.visibility = 'VISIBLE'
			    and r.visit_completed_at > :periodStart""";

}
