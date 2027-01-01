package com.homeservice.api.scheduling.agreement;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.RecordRef;
import com.homeservice.api.communications.TimelineSource;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Scheduling's records on timelines (communications.yaml THE TIMELINE): agreements, occurrences and
 * change requests, which staff see with {@link #VIEW_AGREEMENTS}. An agreement's related records are
 * its occurrences and change requests; an occurrence's, its change requests. JDBC, so every query names
 * the current market.
 */
@Component
class SchedulingTimelineSource implements TimelineSource {

	/**
	 * Staff's view of agreements, occurrences and change requests (communications.yaml RECORDS, the
	 * permission that contract proposes). No migration grants it: permissions are granted by roles.
	 */
	static final String VIEW_AGREEMENTS = "scheduling.view-agreements";

	private final JdbcClient jdbc;

	private final MarketPermissions permissions;

	SchedulingTimelineSource(JdbcClient jdbc, MarketPermissions permissions) {
		this.jdbc = jdbc;
		this.permissions = permissions;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		String table = switch (record.recordType()) {
			case SchedulingRecords.AGREEMENT -> "agreements";
			case SchedulingRecords.OCCURRENCE -> "occurrences";
			case SchedulingRecords.CHANGE_REQUEST -> "change_requests";
			default -> null;
		};
		return table != null && this.permissions.staffUserHas(staffUserId, Permission.of(VIEW_AGREEMENTS))
				&& this.jdbc.sql("select count(*) from " + table + " where market_id = :marketId and id = :id")
					.param("marketId", MarketScope.require())
					.param("id", record.recordId())
					.query(Long.class)
					.single() > 0;
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		String sql = switch (record.recordType()) {
			case SchedulingRecords.AGREEMENT -> """
					select 'scheduling.occurrence' as record_type, id from occurrences
					where market_id = :marketId and agreement_id = :id
					union all
					select 'scheduling.change-request', id from change_requests
					where market_id = :marketId and agreement_id = :id
					order by id desc limit :limit""";
			case SchedulingRecords.OCCURRENCE -> """
					select 'scheduling.change-request' as record_type, id from change_requests
					where market_id = :marketId and occurrence_id = :id
					order by id desc limit :limit""";
			default -> null;
		};
		if (sql == null) {
			return List.of();
		}
		return this.jdbc.sql(sql)
			.param("marketId", MarketScope.require())
			.param("id", record.recordId())
			.param("limit", limit)
			.query((row, n) -> RecordRef.of(row.getString("record_type"), row.getObject("id", UUID.class)))
			.list();
	}

}
