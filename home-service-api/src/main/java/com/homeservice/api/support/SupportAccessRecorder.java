package com.homeservice.api.support;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.access.SensitiveDetailsAccessRecorder;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.support.persistence.SensitiveDetailsAccessEntity;
import com.homeservice.api.support.persistence.SensitiveDetailsAccessRepository;

/**
 * The access log's writer (support.yaml ACCESS LOG; shared {@link SensitiveDetailsAccessRecorder}):
 * one append-only row per access, in the current market, with the time from the {@link Clock} and
 * the request's correlation ID. It joins the caller's read-write transaction, or runs its own when
 * there is none (REQUIRED, never REQUIRES_NEW). IDs and codes only.
 */
@Component
class SupportAccessRecorder implements SensitiveDetailsAccessRecorder {

	/** The MDC key of the request's correlation ID (the same as the StatusHistory's). */
	static final String CORRELATION_ID_MDC_KEY = "correlationId";

	static final String CLASSIFICATION = "CHILD_OR_ELDERLY";

	private static final Pattern CORRELATION_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

	private final SensitiveDetailsAccessRepository entries;

	private final Clock clock;

	SupportAccessRecorder(SensitiveDetailsAccessRepository entries, Clock clock) {
		this.entries = entries;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void record(List<SensitiveDetailsAccess> accesses) {
		MarketScope.require();
		Instant now = this.clock.instant();
		String correlationId = correlationId(MDC.get(CORRELATION_ID_MDC_KEY));
		this.entries.saveAllAndFlush(accesses.stream()
			.map(access -> new SensitiveDetailsAccessEntity(now, access.accessor().type().name(),
					access.accessor().id(), access.basis().kind().name(), access.basis().permission(),
					access.basis().assignmentId(), access.customerId(), access.recordType(), access.recordId(),
					access.sections(), CLASSIFICATION, access.purpose(), access.operationId(), access.outcome().name(),
					correlationId))
			.toList());
	}

	/** The request's correlation ID, or a new one when there is none or it is not of the log's form. */
	static String correlationId(@Nullable String fromMdc) {
		return (fromMdc != null && CORRELATION_ID.matcher(fromMdc).matches()) ? fromMdc : UuidV7.next().toString();
	}

}
