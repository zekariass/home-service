package com.homeservice.api.assignment;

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
 * Assignment's records on timelines (communications.yaml THE TIMELINE): provider assignments, which
 * staff see with {@code assignment.view-assignments}. An occurrence's related records are its
 * assignments. JDBC, so every query names the current market.
 */
@Component
class AssignmentTimelineSource implements TimelineSource {

	static final String VIEW_ASSIGNMENTS = "assignment.view-assignments";

	static final String SCHEDULING_OCCURRENCE = "scheduling.occurrence";

	private final JdbcClient jdbc;

	private final MarketPermissions permissions;

	AssignmentTimelineSource(JdbcClient jdbc, MarketPermissions permissions) {
		this.jdbc = jdbc;
		this.permissions = permissions;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		return record.recordType().equals(AssignmentLifecycle.RECORD_TYPE) && this.permissions.staffUserHas(staffUserId, Permission.of(VIEW_ASSIGNMENTS))
				&& this.jdbc.sql("select count(*) from assignments where market_id = :marketId and id = :id")
					.param("marketId", MarketScope.require())
					.param("id", record.recordId())
					.query(Long.class)
					.single() > 0;
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		if (!record.recordType().equals(SCHEDULING_OCCURRENCE)) {
			return List.of();
		}
		return this.jdbc.sql("""
				select id from assignments where market_id = :marketId and occurrence_id = :id
				order by id desc limit :limit""")
			.param("marketId", MarketScope.require())
			.param("id", record.recordId())
			.param("limit", limit)
			.query(UUID.class)
			.list()
			.stream()
			.map(id -> RecordRef.of(AssignmentLifecycle.RECORD_TYPE, id))
			.toList();
	}

}
