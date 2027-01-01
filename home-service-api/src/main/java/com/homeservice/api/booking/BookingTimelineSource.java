package com.homeservice.api.booking;

import java.util.ArrayList;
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
 * Booking's records on timelines (communications.yaml THE TIMELINE): requests and offer versions,
 * which staff see with {@code booking.view-requests}. A request's related records are its offer
 * versions and the agreements they became. JDBC, so every query names the current market.
 */
@Component
class BookingTimelineSource implements TimelineSource {

	/** The permission staff see requests and offers with (booking.yaml). */
	static final String VIEW_REQUESTS = "booking.view-requests";

	static final String SCHEDULING_AGREEMENT = "scheduling.agreement";

	private final JdbcClient jdbc;

	private final MarketPermissions permissions;

	BookingTimelineSource(JdbcClient jdbc, MarketPermissions permissions) {
		this.jdbc = jdbc;
		this.permissions = permissions;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		String table = switch (record.recordType()) {
			case BookingRecords.REQUEST -> "service_requests";
			case BookingRecords.OFFER_VERSION -> "offer_versions";
			default -> null;
		};
		return table != null && this.permissions.staffUserHas(staffUserId, Permission.of(VIEW_REQUESTS)) && exists(table, record.recordId());
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		if (!record.recordType().equals(BookingRecords.REQUEST)) {
			return List.of();
		}
		UUID marketId = MarketScope.require();
		List<RecordRef> related = new ArrayList<>();
		this.jdbc.sql("""
				select v.id from offer_versions v join offers o on o.id = v.offer_id and o.market_id = v.market_id
				where v.market_id = :marketId and o.request_id = :requestId order by v.id desc limit :limit""")
			.param("marketId", marketId)
			.param("requestId", record.recordId())
			.param("limit", limit)
			.query(UUID.class)
			.list()
			.forEach(id -> related.add(RecordRef.of(BookingRecords.OFFER_VERSION, id)));
		this.jdbc.sql("""
				select distinct v.agreement_id from offer_versions v
				join offers o on o.id = v.offer_id and o.market_id = v.market_id
				where v.market_id = :marketId and o.request_id = :requestId and v.agreement_id is not null
				order by v.agreement_id desc limit :limit""")
			.param("marketId", marketId)
			.param("requestId", record.recordId())
			.param("limit", limit)
			.query(UUID.class)
			.list()
			.forEach(id -> related.add(RecordRef.of(SCHEDULING_AGREEMENT, id)));
		return related;
	}

	private boolean exists(String table, UUID id) {
		return this.jdbc.sql("select count(*) from " + table + " where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.query(Long.class)
			.single() > 0;
	}

}
