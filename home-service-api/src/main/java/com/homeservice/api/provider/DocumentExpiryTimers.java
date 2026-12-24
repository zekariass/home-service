package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.provider.persistence.ProviderDocumentEntity;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The two timers of a verified document with an {@code expiresOn} (provider.yaml, "Document
 * expiry"; Design §8.3): the warning, at the start of the day {@code documentExpiryWarningDays}
 * before {@code expiresOn} (immediately if that has passed), and the expiry, at the start of the
 * day after {@code expiresOn}. Days are in the market's time zone. Scheduled and cancelled in the
 * caller's transaction.
 */
@Component
class DocumentExpiryTimers {

	static final String TARGET_TYPE = "provider.document";

	static final String WARNING_ACTION = "provider.document-expiry-warning";

	static final String EXPIRY_ACTION = "provider.document-expiry";

	private final Timers timers;

	DocumentExpiryTimers(Timers timers) {
		this.timers = timers;
	}

	/** When the warning is due: the start of the window's first day, or now if that has passed. */
	static Instant warningDue(LocalDate expiresOn, int warningDays, ZoneId zone, Instant now) {
		Instant due = expiresOn.minusDays(warningDays).atStartOfDay(zone).toInstant();
		return due.isBefore(now) ? now : due;
	}

	/** When the document expires: the start of the day after {@code expiresOn}. */
	static Instant expiryDue(LocalDate expiresOn, ZoneId zone) {
		return expiresOn.plusDays(1).atStartOfDay(zone).toInstant();
	}

	/**
	 * Schedules both timers of a document just verified, and stores the warning's due time on it, so
	 * a repeated request compares the same time. Nothing for a document without an expiry.
	 */
	void schedule(ProviderDocumentEntity document, int warningDays, ZoneId zone, Instant now) {
		LocalDate expiresOn = document.getExpiresOn();
		if (expiresOn == null) {
			document.warnAt(null);
			return;
		}
		Instant warning = TimerRequest.of(target(document.id()), WARNING_ACTION, warningDue(expiresOn, warningDays,
				zone, now)).dueAt();
		document.warnAt(warning);
		this.timers.schedule(TimerRequest.of(target(document.id()), WARNING_ACTION, warning)
			.withIdempotencyKey(WARNING_ACTION + ":" + document.id()));
		this.timers.schedule(TimerRequest.of(target(document.id()), EXPIRY_ACTION, expiryDue(expiresOn, zone))
			.withIdempotencyKey(EXPIRY_ACTION + ":" + document.id()));
	}

	/** Cancels the document's scheduled timers. */
	void cancel(UUID documentId) {
		for (Timer timer : this.timers.findByTarget(target(documentId))) {
			if (timer.status() == TimerStatus.SCHEDULED) {
				this.timers.cancel(timer.id());
			}
		}
	}

	static TimerTarget target(UUID documentId) {
		return TimerTarget.of(TARGET_TYPE, documentId);
	}

}
