package com.homeservice.api.shared.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.homeservice.api.shared.market.MarketScope;

/**
 * The access log's facade fails closed (support.yaml ACCESS LOG): without a recorder, or when it
 * throws, the caller gets {@link AccessLogUnavailableException} (503) and shows nothing.
 */
class SensitiveDetailsAccessLogTests {

	static final UUID MARKET = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final SensitiveDetailsAccess ACCESS = SensitiveDetailsAccess.byStaff(
			UUID.fromString("01a2b000-0000-7000-8000-0000000ac001"), "booking.view-safeguarding-details",
			UUID.fromString("01a2b000-0000-7000-8000-0000000ac002"), "booking.request",
			UUID.fromString("01a2b000-0000-7000-8000-0000000ac003"), List.of("form-answers"), "request-review",
			"getAdminRequest");

	@Test
	void withoutARecorderNothingIsShown() {
		SensitiveDetailsAccessLog log = log(null);

		assertThatExceptionOfType(AccessLogUnavailableException.class)
			.isThrownBy(() -> MarketScope.run(MARKET, () -> log.record(ACCESS)))
			.satisfies(ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
	}

	@Test
	void aRecorderThatFailsShowsNothing() {
		SensitiveDetailsAccessLog log = log(accesses -> {
			throw new IllegalStateException("database down");
		});

		assertThatExceptionOfType(AccessLogUnavailableException.class)
			.isThrownBy(() -> MarketScope.run(MARKET, () -> log.record(ACCESS)));
	}

	@Test
	void theRecorderGetsEveryAccessAndNothingIsRecordedForNone() {
		List<SensitiveDetailsAccess> recorded = new ArrayList<>();
		SensitiveDetailsAccessLog log = log(recorded::addAll);

		MarketScope.run(MARKET, () -> log.record(ACCESS));
		log.record(List.of());

		assertThat(recorded).containsExactly(ACCESS);
	}

	private static SensitiveDetailsAccessLog log(@Nullable SensitiveDetailsAccessRecorder recorder) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory();
		if (recorder != null) {
			beans.addBean("recorder", recorder);
		}
		return new SensitiveDetailsAccessLog(beans.getBeanProvider(SensitiveDetailsAccessRecorder.class));
	}

}
