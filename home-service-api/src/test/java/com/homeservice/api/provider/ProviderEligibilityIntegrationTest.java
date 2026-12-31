package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

/**
 * Acceptance criterion 1 of P1.B1: a provider missing a mandatory check for a service is not
 * eligible for it. House cleaning is in the illustrative {@code standard} tier of the Ethiopian
 * seed data, whose checks are the interview, identity verification, reference checks and
 * training.
 */
@IntegrationTest
@RecordApplicationEvents
class ProviderEligibilityIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final String HOUSE_CLEANING = "house-cleaning";

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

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
	void aProviderWithEveryCheckIsEligibleUntilTheEarliestExpiry() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();

		ProviderEligibilityView eligibility = check(id);

		assertThat(eligibility.eligible()).isTrue();
		assertThat(eligibility.reasons()).isEmpty();
		assertThat(eligibility.categoryCode()).isEqualTo("cleaning");
		assertThat(eligibility.riskTierCode()).isEqualTo("standard");
		assertThat(eligibility.eligibleUntil()).isEqualTo(LocalDate.of(2027, 12, 31));
		assertThat(eligibility.checkedAt()).isEqualTo(NOW);
	}

	@Test
	void aProviderMissingAMandatoryCheckIsNotEligible() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();

		this.fixtures.record(id, PipelineStage.REFERENCE_CHECKS, StageOutcome.FAILED, null, "Test re-check note");

		ProviderEligibilityView eligibility = check(id);
		assertThat(eligibility.eligible()).isFalse();
		assertThat(eligibility.reasons()).containsExactly(
				new EligibilityReason(EligibilityReasonCode.CHECK_NOT_SATISFIED, PipelineStage.REFERENCE_CHECKS, null));
		assertThat(eligibility.eligibleUntil()).isNull();
		assertThat(this.events.stream(ProviderEligibilityChanged.class)
			.filter(event -> event.providerId().equals(id))).isNotEmpty();
	}

	@Test
	void aCheckThatWasNeverRecordedCannotBeSkippedByActivation() {
		UUID id = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(id, LocalDate.of(2027, 12, 31));
		// The training stage is re-recorded as failed: the category's tier requires it.
		this.fixtures.record(id, PipelineStage.TRAINING, StageOutcome.FAILED, null, "Test note");

		ProviderInvalidInputException refused = catchThrowableOfType(ProviderInvalidInputException.class,
				() -> inEthiopia(() -> this.fixtures.pipeline.activateCategories(id, this.fixtures.lockVersion(id),
						List.of("cleaning"), null, STAFF, ALL)));

		assertThat(refused.errors()).containsExactly(new InputError("/categoryCodes/0", "stage_not_satisfied"));
		assertThat(check(id).reasons()).extracting(EligibilityReason::code)
			.contains(EligibilityReasonCode.PROVIDER_NOT_ACTIVE, EligibilityReasonCode.CATEGORY_NOT_ACTIVATED,
					EligibilityReasonCode.CHECK_NOT_SATISFIED);
	}

	@Test
	void anApplicantIsNotEligibleForAnything() {
		UUID id = this.fixtures.applicant().id();

		ProviderEligibilityView eligibility = check(id);

		assertThat(eligibility.eligible()).isFalse();
		assertThat(eligibility.reasons()).extracting(EligibilityReason::code)
			.containsOnly(EligibilityReasonCode.PROVIDER_NOT_ACTIVE, EligibilityReasonCode.CATEGORY_NOT_ACTIVATED,
					EligibilityReasonCode.SKILL_MISSING, EligibilityReasonCode.CHECK_NOT_SATISFIED);
	}

	@Test
	void aCheckIsNotSatisfiedAfterItsDocumentExpiredEvenBeforeTheExpiryTimerRuns() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 1, 20)).id();
		UUID document = verifiedIdentityDocument(id);
		this.fixtures.timersOf(document)
			.forEach(timer -> inEthiopia(() -> this.fixtures.timers.cancel(timer.id())));
		assertThat(check(id).eligible()).isTrue();

		// 21 January 2027, 00:00 in Addis Ababa: the document's last day has passed.
		this.clock.fixAt(Instant.parse("2027-01-20T21:00:00Z"));

		ProviderEligibilityView eligibility = check(id);
		assertThat(this.fixtures.statusOf(document)).isEqualTo("VERIFIED");
		assertThat(eligibility.eligible()).isFalse();
		assertThat(eligibility.reasons()).containsExactly(new EligibilityReason(
				EligibilityReasonCode.CHECK_NOT_SATISFIED, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, null));
	}

	@Test
	void revokingTheDocumentACheckRestsOnEndsEligibility() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();
		UUID document = verifiedIdentityDocument(id);
		long version = inEthiopia(() -> this.fixtures.documents.get(document, ALL, STAFF)).lockVersion();

		inEthiopia(() -> this.fixtures.documents.revoke(document, version, "Test reason", STAFF, ALL));

		ProviderEligibilityView eligibility = check(id);
		assertThat(eligibility.eligible()).isFalse();
		assertThat(eligibility.reasons()).containsExactly(new EligibilityReason(
				EligibilityReasonCode.CHECK_NOT_SATISFIED, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, null));
		assertThat(this.events.stream(ProviderEligibilityChanged.class)
			.filter(event -> event.providerId().equals(id))).isNotEmpty();
	}

	@Test
	void aSuspendedProviderIsNotEligible() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();

		inEthiopia(() -> this.fixtures.providers.suspend(id, this.fixtures.lockVersion(id), "Test reason", STAFF, ALL));

		assertThat(check(id).reasons()).extracting(EligibilityReason::code)
			.containsExactly(EligibilityReasonCode.PROVIDER_NOT_ACTIVE);
		assertThat(this.events.stream(ProviderStatusChanged.class)
			.filter(event -> event.providerId().equals(id) && event.to() == ProviderStatus.SUSPENDED)).hasSize(1);
	}

	@Test
	void theDirectoryListsOnlyActiveProvidersOfTheCategory() {
		UUID active = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();
		UUID applicant = this.fixtures.applicant().id();

		List<ProviderCandidateView> candidates = inEthiopia(
				() -> this.context.getBean(ProviderDirectory.class).findActiveInCategory("cleaning"));

		assertThat(candidates).extracting(ProviderCandidateView::id).contains(active).doesNotContain(applicant);
	}

	@Test
	void isEligibleAnswersAsTheCheckDoes() {
		UUID eligible = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();
		UUID lapsed = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();
		this.fixtures.record(lapsed, PipelineStage.REFERENCE_CHECKS, StageOutcome.FAILED, null, "Test re-check note");

		assertThat(inEthiopia(() -> this.fixtures.eligibility.isEligible(eligible, HOUSE_CLEANING))).isTrue();
		assertThat(inEthiopia(() -> this.fixtures.eligibility.isEligible(lapsed, HOUSE_CLEANING))).isFalse();
		assertThat(inEthiopia(() -> this.fixtures.eligibility.isEligible(this.fixtures.applicant().id(),
				HOUSE_CLEANING))).isFalse();
	}

	/**
	 * Where the check refuses (no such provider, {@code unknown_service},
	 * {@code requirements_not_configured}), isEligible answers false inside the caller's transaction
	 * and leaves it able to commit: assignment reads it in its own transactions without a second
	 * connection.
	 */
	@Test
	void isEligibleAnswersFalseWhereTheCheckRefusesAndLeavesTheCallersTransactionUsable() {
		UUID id = this.fixtures.activeCleaner(LocalDate.of(2027, 12, 31)).id();
		TransactionTemplate transactions = new TransactionTemplate(this.context.getBean(PlatformTransactionManager.class));

		List<Boolean> answers = inEthiopia(() -> transactions.execute(status -> {
			boolean unknownProvider = this.fixtures.eligibility.isEligible(UuidV7.next(), HOUSE_CLEANING);
			boolean unknownService = this.fixtures.eligibility.isEligible(id, "no-such-service");
			this.fixtures.jdbc.sql("delete from provider_requirement_sets where risk_tier_code = 'standard'").update();
			boolean notConfigured = this.fixtures.eligibility.isEligible(id, HOUSE_CLEANING);
			boolean usable = !status.isRollbackOnly();
			// Only the deleted requirement set is undone.
			status.setRollbackOnly();
			return List.of(unknownProvider, unknownService, notConfigured, usable);
		}));

		assertThat(answers).containsExactly(false, false, false, true);
		assertThat(inEthiopia(() -> this.fixtures.eligibility.isEligible(id, HOUSE_CLEANING))).isTrue();
	}

	private ProviderEligibilityView check(UUID providerId) {
		return inEthiopia(() -> this.fixtures.eligibility.check(providerId, HOUSE_CLEANING));
	}

	private UUID verifiedIdentityDocument(UUID providerId) {
		return this.fixtures.jdbc
			.sql("select id from provider_documents where provider_id = :id and kind = 'IDENTITY_DOCUMENT' "
					+ "and status = 'VERIFIED'")
			.param("id", providerId)
			.query(UUID.class)
			.single();
	}

}
