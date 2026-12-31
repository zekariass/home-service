package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * The provider app's rules that need no database: what in the customer's notes is masked as a
 * phone number, how an assignment's status is shown as an offer's, how a refused answer is told
 * and kept, and the order the providers' locks are taken in.
 */
class ProviderJobTests {

	@Test
	void runsOfAtLeastTheMinimumDigitsAreMaskedDigitByDigit() {
		assertThat(JobDetailsRelease.maskPhoneNumbers("Ring +251 900-000/000 or (0900) 00.00.00 please", 7))
			.isEqualTo("Ring +*** ***-***/*** or (****) **.**.** please");
		assertThat(JobDetailsRelease.maskPhoneNumbers("Ring 0900000000.", 7)).isEqualTo("Ring **********.");
	}

	@Test
	void otherSeparatorsScriptsAndEmailAddressesAreMaskedToo() {
		assertThat(JobDetailsRelease.maskPhoneNumbers("Call 0911,234,567 or 0911_234_567", 7))
			.isEqualTo("Call ****,***,*** or ****_***_***");
		assertThat(JobDetailsRelease.maskPhoneNumbers("Call 0911\u2013234\u2014567 or 0911\u00a0234\u202f567", 7))
			.isEqualTo("Call ****\u2013***\u2014*** or ****\u00a0***\u202f***");
		assertThat(JobDetailsRelease.maskPhoneNumbers("\u0660\u0669\u0661\u0661 \u0662\u0663\u0664 \u0665\u0666\u0667", 7))
			.isEqualTo("**** *** ***");
		assertThat(JobDetailsRelease.maskPhoneNumbers("Write to someone.example@example.com first.", 7))
			.isEqualTo("Write to *******.*******@*******.*** first.");
	}

	@Test
	void shorterRunsAreKept() {
		assertThat(JobDetailsRelease.maskPhoneNumbers("Room 12, floor 3, gate 123456", 7))
			.isEqualTo("Room 12, floor 3, gate 123456");
		assertThat(JobDetailsRelease.maskPhoneNumbers("gate 1234567", 7)).isEqualTo("gate *******");
		assertThat(JobDetailsRelease.maskPhoneNumbers(null, 7)).isNull();
	}

	@Test
	void anOfferIsShownWithoutSayingWhyItEnded() {
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.OFFERED)).isEqualTo(MyJobOfferStatus.OPEN);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.AWAITING_RESPONSE)).isEqualTo(MyJobOfferStatus.OPEN);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.ACCEPTED)).isEqualTo(MyJobOfferStatus.ACCEPTED);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.DECLINED)).isEqualTo(MyJobOfferStatus.DECLINED);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.EXPIRED)).isEqualTo(MyJobOfferStatus.EXPIRED);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.CANCELLED))
			.isEqualTo(MyJobOfferStatus.NO_LONGER_AVAILABLE);
		assertThat(ProviderJobService.offerStatus(AssignmentStatus.RELEASED))
			.isEqualTo(MyJobOfferStatus.NO_LONGER_AVAILABLE);
	}

	@Test
	void aFinalRefusalIsToldAsUnavailableAndKept() {
		RuntimeException told = ProviderJobService.unavailable(new AssignmentStateConflictException());

		assertThat(told).isInstanceOf(JobOfferUnavailableException.class);
		assertThat(((JobOfferUnavailableException) told).kept()).isTrue();
		Optional<AssignmentIdempotency.Refusal> kept = AssignmentIdempotency.keptRefusal(told);
		assertThat(kept).get()
			.satisfies(refusal -> assertThat(refusal.type()).isEqualTo(JobOfferUnavailableException.TYPE));
	}

	@Test
	void aConcurrentChangeIsToldAsUnavailableButNotKept() {
		RuntimeException told = ProviderJobService.unavailable(new OptimisticLockingFailureException("changed"));

		assertThat(told).isInstanceOf(JobOfferUnavailableException.class);
		assertThat(AssignmentIdempotency.keptRefusal(told)).isEmpty();
	}

	@Test
	void otherFailuresPassThrough() {
		AssignmentNotFoundException notFound = new AssignmentNotFoundException(UUID.randomUUID());

		assertThat(ProviderJobService.unavailable(notFound)).isSameAs(notFound);
	}

	@Test
	void uuidsAreOrderedAsPostgresqlOrdersThem() {
		UUID low = UUID.fromString("01000000-0000-7000-8000-000000000000");
		UUID high = UUID.fromString("f1000000-0000-7000-8000-000000000000");
		UUID lowTail = UUID.fromString("01000000-0000-7000-8000-000000000001");
		UUID highTail = UUID.fromString("01000000-0000-7000-f000-000000000001");

		assertThat(AssignmentService.ascending(low, high)).isTrue();
		assertThat(AssignmentService.ascending(high, low)).isFalse();
		assertThat(AssignmentService.ascending(low, lowTail)).isTrue();
		assertThat(AssignmentService.ascending(lowTail, highTail)).isTrue();
		assertThat(AssignmentService.ascending(low, low)).isFalse();
	}

}
