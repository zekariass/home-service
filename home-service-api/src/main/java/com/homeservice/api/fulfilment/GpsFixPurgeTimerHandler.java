package com.homeservice.api.fulfilment;

import org.springframework.stereotype.Component;

import com.homeservice.api.fulfilment.persistence.GpsFixRepository;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import java.time.Clock;

/**
 * Erases one GPS fix's coordinates at its {@code retainedUntil} ({@code fulfilment.gps-fix-purge:<fixId>},
 * GPS FIXES), in the timer's market and transaction: the timer's row, then the fix's. The distance,
 * accuracy and times stay as check-in evidence.
 */
@Component
class GpsFixPurgeTimerHandler implements TimerHandler {

	private final GpsFixRepository fixes;

	private final EntityManager entityManager;

	private final Clock clock;

	GpsFixPurgeTimerHandler(GpsFixRepository fixes, EntityManager entityManager, Clock clock) {
		this.fixes = fixes;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	@Override
	public String action() {
		return VisitRecords.GPS_FIX_PURGE_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		this.fixes.findById(timer.target().id()).ifPresent(fix -> {
			this.entityManager.refresh(fix, LockModeType.PESSIMISTIC_WRITE);
			if (fix.coordinatesKept()) {
				fix.purge(this.clock.instant());
			}
		});
	}

}
