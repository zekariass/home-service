package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** The bound on concurrent candidate searches, and the start-up check of the connection pool. */
class SearchAdmissionTests {

	@Test
	void aSearchBeyondTheBoundWaitsBrieflyAndIsThenRefusedWith503() {
		SearchAdmission admission = new SearchAdmission(
				new AssignmentProperties(Set.of("standard"), 2, Duration.ofMillis(200), false, Duration.ofHours(24),
						Duration.ofMinutes(2),
						Map.of()));
		SearchAdmission.Turn first = admission.enter();
		SearchAdmission.Turn second = admission.enter();
		assertThat(admission.running()).isEqualTo(2);

		long started = System.nanoTime();
		assertThatThrownBy(admission::enter).isInstanceOfSatisfying(CandidateSearchBusyException.class, ex -> {
			assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
			assertThat(ex.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
			assertThat(ex.getBody().getType()).isEqualTo(CandidateSearchBusyException.TYPE);
		});
		assertThat(Duration.ofNanos(System.nanoTime() - started)).as("it waited").isGreaterThanOrEqualTo(
				Duration.ofMillis(150));

		first.close();
		try (SearchAdmission.Turn third = admission.enter()) {
			assertThat(admission.running()).isEqualTo(2);
		}
		second.close();
		assertThat(admission.running()).isZero();
	}

	@Test
	void startUpRefusesAPoolWithoutRoomForTheSearches() {
		// 3 searches: up to 2 connections each plus 4 check threads, 10, at most half the pool.
		assertThatNoException().isThrownBy(() -> AssignmentConfiguration.requirePoolRoom(20, 3));
		assertThatThrownBy(() -> AssignmentConfiguration.requirePoolRoom(19, 3))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> AssignmentConfiguration.requirePoolRoom(10, 3))
			.isInstanceOf(IllegalStateException.class);
	}

}
