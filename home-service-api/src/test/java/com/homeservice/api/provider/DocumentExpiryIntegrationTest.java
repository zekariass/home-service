package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.time.TestClock;

/**
 * Acceptance criterion 2 of P1.B1: verifying a document with an expiry schedules its warning timer
 * 30 days (the illustrative Ethiopian setting) before the expiry, and its expiry timer, which
 * expires the document when it fires.
 */
@IntegrationTest
class DocumentExpiryIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	ProviderFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void verifyingADocumentSchedulesAWarningThirtyDaysBeforeItExpires() {
		UUID providerId = this.fixtures.applicant().id();

		ProviderDocumentView document = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				LocalDate.of(2027, 3, 31));

		// 1 March 2027 00:00 and 1 April 2027 00:00 in Addis Ababa (UTC+3).
		Instant warningDue = Instant.parse("2027-02-28T21:00:00Z");
		assertThat(document.expiryWarningAt()).isEqualTo(warningDue);
		assertThat(this.fixtures.timersOf(document.id())).extracting(Timer::action, Timer::dueAt, Timer::status,
				Timer::idempotencyKey)
			.containsExactlyInAnyOrder(
					tuple(DocumentExpiryTimers.WARNING_ACTION, warningDue,
							TimerStatus.SCHEDULED, DocumentExpiryTimers.WARNING_ACTION + ":" + document.id()),
					tuple(DocumentExpiryTimers.EXPIRY_ACTION,
							Instant.parse("2027-03-31T21:00:00Z"), TimerStatus.SCHEDULED,
							DocumentExpiryTimers.EXPIRY_ACTION + ":" + document.id()));
	}

	@Test
	void aDocumentWithoutAnExpiryHasNoTimers() {
		UUID providerId = this.fixtures.applicant().id();

		ProviderDocumentView document = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				null);

		assertThat(document.expiryWarningAt()).isNull();
		assertThat(this.fixtures.timersOf(document.id())).isEmpty();
	}

	@Test
	void aDocumentInsideTheWindowIsWarnedAboutAtOnce() {
		UUID providerId = this.fixtures.applicant().id();

		ProviderDocumentView document = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				LocalDate.of(2027, 1, 20));

		assertThat(document.expiryWarningAt()).isEqualTo(NOW);
		assertThat(this.fixtures.timersOf(document.id())).filteredOn(timer -> timer.action().equals(DocumentExpiryTimers.WARNING_ACTION))
			.singleElement()
			.satisfies(timer -> assertThat(timer.dueAt()).isEqualTo(NOW));
	}

	@Test
	void theExpiryTimerExpiresTheDocumentAndEndsEligibility() {
		UUID providerId = this.fixtures.activeCleaner(LocalDate.of(2027, 1, 20)).id();
		UUID document = identityDocument(providerId);
		assertThat(inEthiopia(() -> this.fixtures.eligibility.check(providerId, "house-cleaning")).eligible()).isTrue();

		this.clock.fixAt(Instant.parse("2027-01-20T21:00:01Z"));

		await().atMost(TIMEOUT).untilAsserted(() -> {
			assertThat(this.fixtures.statusOf(document)).isEqualTo("EXPIRED");
			assertThat(statuses(document)).containsOnly(TimerStatus.FIRED);
		});
		assertThat(inEthiopia(() -> this.fixtures.eligibility.check(providerId, "house-cleaning")).eligible())
			.isFalse();
	}

	@Test
	void revokingADocumentCancelsItsTimers() {
		UUID providerId = this.fixtures.applicant().id();
		ProviderDocumentView document = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				LocalDate.of(2027, 3, 31));

		inEthiopia(() -> this.fixtures.documents.revoke(document.id(), document.lockVersion(), "Test reason", STAFF,
				ALL));

		assertThat(this.fixtures.timersOf(document.id())).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));
	}

	@Test
	void offboardingCancelsTheTimersOfItsVerifiedDocuments() {
		UUID providerId = this.fixtures.activeCleaner(LocalDate.of(2027, 3, 31)).id();
		UUID document = verifiedIdentityDocument(providerId);
		assertThat(this.fixtures.timersOf(document)).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.SCHEDULED));

		inEthiopia(() -> this.fixtures.providers.offboard(providerId, this.fixtures.lockVersion(providerId),
				"Test reason", STAFF, ALL));

		// A VERIFIED document is not withdrawn; only ending the record cancels its timers.
		assertThat(this.fixtures.statusOf(document)).isEqualTo("VERIFIED");
		assertThat(this.fixtures.timersOf(document)).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));
	}

	@Test
	void closingAnApplicationCancelsTheTimersOfItsVerifiedDocuments() {
		UUID providerId = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(providerId, LocalDate.of(2027, 3, 31));
		UUID document = verifiedIdentityDocument(providerId);
		assertThat(this.fixtures.timersOf(document)).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.SCHEDULED));

		inEthiopia(() -> this.fixtures.providers.closeApplication(providerId, this.fixtures.lockVersion(providerId),
				"Test reason", STAFF, ALL));

		assertThat(this.fixtures.statusOf(document)).isEqualTo("VERIFIED");
		assertThat(this.fixtures.timersOf(document)).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));
	}

	private UUID verifiedIdentityDocument(UUID providerId) {
		return inEthiopia(() -> this.fixtures.documents.listForProvider(providerId, ALL, STAFF))
			.items()
			.stream()
			.filter(document -> document.kind() == ProviderDocumentKind.IDENTITY_DOCUMENT
					&& document.status() == ProviderDocumentStatus.VERIFIED)
			.map(ProviderDocumentView::id)
			.findFirst()
			.orElseThrow();
	}

	@Test
	void aReplacedDocumentKeepsItsTimersUntilTheCheckRestsOnItsReplacement() {
		UUID providerId = this.fixtures.applicant().id();
		ProviderDocumentView first = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				LocalDate.of(2027, 3, 31));
		this.fixtures.record(providerId, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, StageOutcome.PASSED,
				first.id(), null);

		ProviderDocumentView second = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId,
				LocalDate.of(2029, 3, 31));

		assertThat(this.fixtures.statusOf(first.id())).isEqualTo("SUPERSEDED");
		assertThat(statuses(first.id())).containsOnly(TimerStatus.SCHEDULED);
		assertThat(statuses(second.id())).containsExactly(TimerStatus.SCHEDULED, TimerStatus.SCHEDULED);

		this.fixtures.record(providerId, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, StageOutcome.PASSED,
				second.id(), "Test note: re-verified");

		assertThat(statuses(first.id())).containsOnly(TimerStatus.CANCELLED);
		assertThat(statuses(second.id())).containsOnly(TimerStatus.SCHEDULED);
	}

	private List<TimerStatus> statuses(UUID documentId) {
		return this.fixtures.timersOf(documentId).stream().map(Timer::status).toList();
	}

	private UUID identityDocument(UUID providerId) {
		return this.fixtures.jdbc
			.sql("select id from provider_documents where provider_id = :id and kind = 'IDENTITY_DOCUMENT'")
			.param("id", providerId)
			.query(UUID.class)
			.single();
	}

}
