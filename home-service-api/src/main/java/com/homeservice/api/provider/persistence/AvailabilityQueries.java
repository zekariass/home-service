package com.homeservice.api.provider.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.LeaveRequestStatus;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The provider module's JDBC reads of availability and leave: the bulk reads of the availability
 * query for assignment and the keyset pages of leave requests. JDBC is not market-scoped, so every
 * statement binds {@code :marketId} from {@link MarketScope#require()}. They return IDs, codes,
 * dates and times only, never personal data.
 * <p>
 * The bulk reads take the market's rows, or only those of {@code providerIds} when it is given,
 * and are index-backed: weekly slots by {@code (market_id, weekday)}, exceptions by
 * {@code (market_id, exception_date)} and approved leave by the partial index on
 * {@code (market_id, ends_on)} (V20261225_2000). They do not join {@code providers}: the caller
 * reads the ACTIVE providers first ({@link #findActiveProviders}) and ignores the rows of others,
 * so each statement is a plain index range, whatever the planner's statistics. The caller bounds
 * the dates.
 */
@Component
public class AvailabilityQueries {

	private final JdbcClient jdbc;

	AvailabilityQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** An ACTIVE provider: its home zone and, when it has an availability, the zone stored with it. */
	public record ActiveProviderRow(UUID providerId, @Nullable UUID homeZoneId, @Nullable ZoneId availabilityZone) {
	}

	public record WeeklySlotRow(UUID providerId, DayOfWeek day, LocalTime startTime, LocalTime endTime) {
	}

	/** An exception, with one of its slots when it is CHANGED_HOURS ({@code null} times otherwise). */
	public record ExceptionRow(UUID providerId, LocalDate date, ExceptionKind kind, @Nullable LocalTime startTime,
			@Nullable LocalTime endTime) {
	}

	public record LeaveRow(UUID providerId, LocalDate startsOn, LocalDate endsOn) {
	}

	/** A leave request's position in the staff queue (soonest start first). */
	public record LeaveKey(UUID id, LocalDate startsOn) {
	}

	/** The most provider IDs one statement takes; callers with more read them in chunks. */
	public static final int MAX_IDS = 1_000;

	/** The market's ACTIVE providers, or those of {@code providerIds} that are ACTIVE. */
	public List<ActiveProviderRow> findActiveProviders(@Nullable Collection<UUID> providerIds) {
		StringBuilder sql = new StringBuilder("""
				select p.id, p.home_zone_id, a.time_zone from providers p
				left join provider_availabilities a on a.provider_id = p.id and a.market_id = :marketId
				where p.market_id = :marketId and p.status = 'ACTIVE'""");
		Map<String, Object> parameters = parameters(providerIds, sql, "p.id");
		sql.append(" order by p.id");
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new ActiveProviderRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
					(rs.getString(3) == null) ? null : ZoneId.of(rs.getString(3))))
			.list();
	}

	/** The market's weekly slots on these weekdays. */
	public List<WeeklySlotRow> findWeeklySlots(@Nullable Collection<UUID> providerIds, Collection<DayOfWeek> days) {
		StringBuilder sql = new StringBuilder("""
				select s.provider_id, s.weekday, s.start_time, s.end_time from provider_weekly_slots s
				where s.market_id = :marketId and s.weekday in (:days)""");
		Map<String, Object> parameters = parameters(providerIds, sql, "s.provider_id");
		parameters.put("days", days.stream().map(Enum::name).toList());
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new WeeklySlotRow(rs.getObject(1, UUID.class), DayOfWeek.valueOf(rs.getString(2)),
					time(rs, 3), time(rs, 4)))
			.list();
	}

	/** The market's exceptions dated {@code from} to {@code to}, with their slots. */
	public List<ExceptionRow> findExceptions(@Nullable Collection<UUID> providerIds, LocalDate from, LocalDate to) {
		StringBuilder sql = new StringBuilder("""
				select e.provider_id, e.exception_date, e.kind, x.start_time, x.end_time
				from provider_availability_exceptions e
				left join provider_exception_slots x on x.exception_id = e.id and x.market_id = :marketId
				where e.market_id = :marketId and e.exception_date between :from and :to""");
		Map<String, Object> parameters = parameters(providerIds, sql, "e.provider_id");
		parameters.put("from", from);
		parameters.put("to", to);
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new ExceptionRow(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
					ExceptionKind.valueOf(rs.getString(3)), nullableTime(rs, 4), nullableTime(rs, 5)))
			.list();
	}

	/** The market's APPROVED leave that shares a day with {@code from} to {@code to}. */
	public List<LeaveRow> findApprovedLeave(@Nullable Collection<UUID> providerIds, LocalDate from, LocalDate to) {
		StringBuilder sql = new StringBuilder("""
				select l.provider_id, l.starts_on, l.ends_on from provider_leave_requests l
				where l.market_id = :marketId and l.status = 'APPROVED' and l.ends_on >= :from and l.starts_on <= :to""");
		Map<String, Object> parameters = parameters(providerIds, sql, "l.provider_id");
		parameters.put("from", from);
		parameters.put("to", to);
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new LeaveRow(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
					rs.getObject(3, LocalDate.class)))
			.list();
	}

	/** A page of a provider's leave request IDs, newest first, after the cursor's ID. */
	public List<UUID> findLeaveIdsOfProvider(UUID providerId, @Nullable Collection<LeaveRequestStatus> statuses,
			@Nullable UUID after, int limit) {
		StringBuilder sql = new StringBuilder(
				"select l.id from provider_leave_requests l where l.market_id = :marketId and l.provider_id = :providerId");
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		parameters.put("providerId", providerId);
		if (statuses != null) {
			sql.append(" and l.status in (:statuses)");
			parameters.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		if (after != null) {
			sql.append(" and l.id < :after");
			parameters.put("after", after);
		}
		sql.append(" order by l.id desc limit :limit");
		parameters.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(parameters).query(UUID.class).list();
	}

	/** A page of the market's leave queue in these statuses, the soonest start first, after the cursor. */
	public List<LeaveKey> findLeaveQueue(Collection<LeaveRequestStatus> statuses, @Nullable LeaveKey after,
			int limit) {
		StringBuilder sql = new StringBuilder(
				"select l.id, l.starts_on from provider_leave_requests l where l.market_id = :marketId"
						+ " and l.status in (:statuses)");
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		parameters.put("statuses", statuses.stream().map(Enum::name).toList());
		if (after != null) {
			sql.append(" and (l.starts_on, l.id) > (:afterStartsOn, :afterId)");
			parameters.put("afterStartsOn", after.startsOn());
			parameters.put("afterId", after.id());
		}
		sql.append(" order by l.starts_on, l.id limit :limit");
		parameters.put("limit", limit);
		return this.jdbc.sql(sql.toString())
			.params(parameters)
			.query((rs, row) -> new LeaveKey(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class)))
			.list();
	}

	private static Map<String, Object> parameters(@Nullable Collection<UUID> providerIds, StringBuilder sql,
			String column) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("marketId", MarketScope.require());
		if (providerIds != null) {
			if (providerIds.size() > MAX_IDS) {
				throw new IllegalArgumentException("At most " + MAX_IDS + " provider IDs a statement");
			}
			sql.append(" and ").append(column).append(" in (:providerIds)");
			parameters.put("providerIds", List.copyOf(providerIds));
		}
		return parameters;
	}

	private static LocalTime time(ResultSet rs, int column) throws SQLException {
		return rs.getObject(column, LocalTime.class);
	}

	private static @Nullable LocalTime nullableTime(ResultSet rs, int column) throws SQLException {
		Time value = rs.getTime(column);
		return (value == null) ? null : rs.getObject(column, LocalTime.class);
	}

}
