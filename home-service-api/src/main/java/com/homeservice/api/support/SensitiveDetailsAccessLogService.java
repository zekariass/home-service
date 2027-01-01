package com.homeservice.api.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.support.persistence.SensitiveDetailsAccessEntity;
import com.homeservice.api.support.persistence.SensitiveDetailsAccessRepository;

/**
 * Reads the access log of sensitive household details (support.yaml
 * {@code listAdminSensitiveDetailsAccessLog}, Q12). Each read is itself recorded in the AuditLog
 * ({@code support.access-log.viewed}, with the filters, which are IDs and codes only). Works in the
 * caller's market scope.
 */
@Service
public class SensitiveDetailsAccessLogService {

	/** The AuditLog action of a read of the access log. */
	public static final String VIEWED_ACTION = "support.access-log.viewed";

	/** API limits, not business rules (support.yaml CONFIGURATION). */
	static final Duration DEFAULT_RANGE = Duration.ofDays(31);

	static final Duration MAX_RANGE = Duration.ofDays(366);

	private final SensitiveDetailsAccessRepository entries;

	private final AuditLog audit;

	private final Clock clock;

	SensitiveDetailsAccessLogService(SensitiveDetailsAccessRepository entries, AuditLog audit, Clock clock) {
		this.entries = entries;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * A page of entries, newest first.
	 * @throws InvalidSafeguardingInputException {@code ends_before_start} or {@code range_too_long}
	 * @throws SafeguardingBadRequestException for a {@code recordId} without a {@code recordType} or
	 * a cursor this API did not issue
	 */
	@Transactional
	public SensitiveDetailsAccessView.Page list(Actor staff, SensitiveDetailsAccessView.Filter filter,
			@Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		if (filter.recordId() != null && filter.recordType() == null) {
			throw new SafeguardingBadRequestException("recordId needs recordType");
		}
		int offset = SafeguardingCursor.decode(cursor);
		Instant to = (filter.to() != null) ? filter.to() : this.clock.instant();
		Instant from = (filter.from() != null) ? filter.from() : to.minus(DEFAULT_RANGE);
		if (to.isBefore(from)) {
			throw new InvalidSafeguardingInputException("The range ends before it starts.", "/to", "ends_before_start");
		}
		if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
			throw new InvalidSafeguardingInputException("The range is too long.", "/from", "range_too_long");
		}
		List<SensitiveDetailsAccessEntity> found = this.entries.findPage(from, to, filter.customerId(),
				filter.accessorId(), filter.recordType(), filter.recordId(), filter.purpose(), filter.outcome(),
				PageRequest.of(0, offset + limit + 1));
		List<SensitiveDetailsAccessEntity> page = found.stream().skip(offset).limit(limit).toList();
		boolean more = found.size() > offset + limit;
		this.audit.append(new AuditRecord(staff, VIEWED_ACTION, "support.access-log", marketId.toString(), marketId,
				details(filter, from, to)));
		return new SensitiveDetailsAccessView.Page(page.stream().map(SensitiveDetailsAccessLogService::view).toList(),
				more ? SafeguardingCursor.encode(offset + limit) : null);
	}

	private static Map<String, Object> details(SensitiveDetailsAccessView.Filter filter, Instant from, Instant to) {
		Map<String, Object> details = new LinkedHashMap<>();
		put(details, "customerId", filter.customerId());
		put(details, "accessorId", filter.accessorId());
		put(details, "recordType", filter.recordType());
		put(details, "recordId", filter.recordId());
		put(details, "purpose", filter.purpose());
		put(details, "outcome", filter.outcome());
		details.put("from", from.toString());
		details.put("to", to.toString());
		return details;
	}

	private static void put(Map<String, Object> details, String key, @Nullable Object value) {
		if (value != null) {
			details.put(key, value.toString());
		}
	}

	private static SensitiveDetailsAccessView view(SensitiveDetailsAccessEntity entry) {
		return new SensitiveDetailsAccessView(entry.id(), entry.getOccurredAt(), entry.getAccessorType(),
				entry.getAccessorId(), entry.getBasisKind(), entry.getBasisPermission(), entry.getBasisAssignmentId(),
				entry.getCustomerId(), entry.getRecordType(), entry.getRecordId(), entry.getSections(),
				entry.getClassification(), entry.getPurpose(), entry.getOperationId(), entry.getOutcome(),
				entry.getCorrelationId());
	}

}
