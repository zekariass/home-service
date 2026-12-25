package com.homeservice.api.assignment;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.assignment.persistence.CandidateTargetQueries;
import com.homeservice.api.assignment.persistence.CandidateTargetQueries.TargetRow;
import com.homeservice.api.assignment.persistence.CandidateTargetQueries.TargetValues;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The request targets of the candidate search (assignment.yaml, MODULE DEPENDENCIES, "A REQUEST
 * target"; CANDIDATE SEARCH): booking records what a search for one of its requests needs when staff
 * review or change the request, and forgets it when the request is closed or its offer accepted, so
 * assignment never calls booking. A target booking does not forget is deleted
 * {@code requestTargetRetentionDays} after it was last recorded (a timer).
 * <p>
 * Moving the map pin of a target that has been searched is recorded in the AuditLog (action
 * {@value #PIN_MOVED_ACTION}: the request ID, the staff actor, that the pin moved and how many
 * searches the target has had; never coordinates), in booking's transaction, so a search, move,
 * search series shows in the audit. That appends to the market's audit chain, which is taken last
 * (CONCURRENCY), so booking calls {@link #record} last in its transaction, after its other locks.
 * <p>
 * Works in the caller's market scope and never enters one.
 */
@Service
public class CandidateTargets {

	static final String PIN_MOVED_ACTION = "assignment.request-target-pin-moved";

	static final String TARGET_TYPE = "assignment.request-target";

	/** The timer action that deletes a target booking did not forget. */
	static final String PURGE_ACTION = "assignment.request-target.purge";

	private final CandidateTargetQueries targets;

	private final AuditLog audit;

	private final Timers timers;

	private final MarketSettings settings;

	private final Clock clock;

	CandidateTargets(CandidateTargetQueries targets, AuditLog audit, Timers timers, MarketSettings settings,
			Clock clock) {
		this.targets = targets;
		this.audit = audit;
		this.timers = timers;
		this.settings = settings;
		this.clock = clock;
	}

	/**
	 * Records (or replaces) the target of a request.
	 * @param changedBy the staff user who reviewed or changed the request (or the customer or system
	 * actor that changed it), named in the pin-move audit entry
	 */
	@Transactional
	public void record(NewCandidateTarget target, Actor changedBy) {
		Objects.requireNonNull(changedBy, "changedBy");
		Instant now = this.clock.instant();
		GeoPoint pin = target.pin();
		TargetValues values = new TargetValues(target.serviceCode(), target.variantCode(), target.riskTierCode(),
				(pin != null) ? pin.latitude() : null, (pin != null) ? pin.longitude() : null, target.coverageZoneId(),
				target.languageCodes(), target.customerId(), changedBy.type().name(), changedBy.id());
		Optional<TargetRow> existing = this.targets.findForUpdate(target.requestId());
		if (existing.isEmpty()) {
			TargetRow created = this.targets.insert(target.requestId(), values, now);
			schedulePurge(created.id(), created.recordedAt());
			return;
		}
		TargetRow current = existing.get();
		boolean pinMoved = !Objects.equals(current.pinLatitude(), values.pinLatitude())
				|| !Objects.equals(current.pinLongitude(), values.pinLongitude());
		this.targets.update(current.id(), values, now);
		if (pinMoved && current.searchCount() > 0) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("requestId", target.requestId().toString());
			details.put("pinMoved", true);
			details.put("searchesSoFar", current.searchCount());
			this.audit.append(new AuditRecord(changedBy, PIN_MOVED_ACTION, TARGET_TYPE, current.id().toString(),
					MarketScope.require(), details));
		}
	}

	/** Forgets the target of a request (closed, or its offer accepted). Nothing happens if there is none. */
	@Transactional
	public void forget(UUID requestId) {
		this.targets.findForUpdate(requestId).ifPresent(target -> this.targets.delete(target.id()));
	}

	/**
	 * The purge timer's work: deletes the target if it was last recorded at least the retention
	 * before now, or schedules the next check at its new deadline (a new key, from stored data).
	 */
	@Transactional
	void purgeIfExpired(UUID targetId) {
		this.targets.findById(targetId).ifPresent(target -> {
			Instant due = target.recordedAt().plus(this.settings.current().settings().requestTargetRetention());
			if (!this.clock.instant().isBefore(due)) {
				this.targets.delete(target.id());
			}
			else {
				schedulePurge(target.id(), target.recordedAt());
			}
		});
	}

	private void schedulePurge(UUID targetId, Instant recordedAt) {
		Instant due = recordedAt.plus(this.settings.current().settings().requestTargetRetention());
		this.timers.schedule(TimerRequest.of(TimerTarget.of(TARGET_TYPE, targetId), PURGE_ACTION, due)
			.withIdempotencyKey("assignment.request-target-retention:" + targetId + ":" + due.toEpochMilli()));
	}

}
