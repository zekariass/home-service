package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The per-staff-user log of candidate searches ({@code candidate_searches}), for the rate limit
 * (Q12): who and when only. Every statement binds {@code :marketId}. The caller {@link #lock}s
 * before it counts and records.
 */
@Component
public class CandidateSearchLog {

	private final JdbcClient jdbc;

	CandidateSearchLog(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Takes the staff user's rate-limit lock in this market until the transaction ends, so the count
	 * and the record of one search are not interleaved with another's (a transaction-scoped
	 * advisory lock; its key names the module, the market and the user).
	 */
	public void lock(UUID staffUserId) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", "assignment.candidate-search-rate:" + MarketScope.require() + ":" + staffUserId)
			.query((row, number) -> 1)
			.list();
	}

	/** The times of the staff user's searches after {@code since}, oldest first. */
	public List<Instant> searchesSince(UUID staffUserId, Instant since) {
		return this.jdbc.sql("""
				select searched_at from candidate_searches
				where market_id = :marketId and staff_user_id = :staffUserId and searched_at > :since
				order by searched_at""")
			.param("marketId", MarketScope.require())
			.param("staffUserId", staffUserId)
			.param("since", at(since))
			.query(OffsetDateTime.class)
			.list()
			.stream()
			.map(OffsetDateTime::toInstant)
			.toList();
	}

	/** Records a search, and deletes the user's records from {@code keepSince} and before. */
	public void record(UUID staffUserId, Instant searchedAt, Instant keepSince) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("""
				delete from candidate_searches
				where market_id = :marketId and staff_user_id = :staffUserId and searched_at <= :keepSince""")
			.param("marketId", marketId)
			.param("staffUserId", staffUserId)
			.param("keepSince", at(keepSince))
			.update();
		this.jdbc.sql("""
				insert into candidate_searches (id, market_id, staff_user_id, searched_at)
				values (:id, :marketId, :staffUserId, :searchedAt)""")
			.param("id", UuidV7.next())
			.param("marketId", marketId)
			.param("staffUserId", staffUserId)
			.param("searchedAt", at(searchedAt))
			.update();
	}

}
