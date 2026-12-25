package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.AopTestUtils;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.shared.time.TestClock;

/**
 * What the database guarantees for provider records, and how the module answers when it does: a
 * duplicate phone number that slips past the service's check (two requests at once) is 409
 * provider-duplicate, never a 500 that carries the number; a stage outcome names only a document
 * of its own provider; and assignment's candidate view carries the certification levels.
 */
@IntegrationTest
class ProviderIntegrityIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate EXPIRES_ON = LocalDate.of(2028, 1, 31);

	@Autowired
	ApplicationContext context;

	@Autowired
	ProviderRepository providerRepository;

	@Autowired
	ProviderDirectory directory;

	@Autowired
	TestClock clock;

	ProviderFixtures fixtures;

	/** The service itself, so the test calls its save path without the duplicate check before it. */
	ProviderService service;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
		this.service = AopTestUtils.getTargetObject(this.fixtures.providers);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- A duplicate phone number in a race ---

	@Test
	void aRecordCreatedAtTheSameTimeWithThePhoneNumberIsADuplicate() {
		String phoneNumber = this.fixtures.applicant().phoneNumber();

		ProviderDuplicateException duplicate = catchThrowableOfType(ProviderDuplicateException.class,
				() -> this.fixtures.inTransaction(() -> this.service.saveChecked(new ProviderEntity("PRTEST01",
						ApplicationChannel.WALK_IN, "Test Provider Beta", "Beta", phoneNumber, List.of("am"), null,
						List.of("cleaning"), null, ProviderActor.of(STAFF), NOW))));

		assertDuplicateWithoutThePhoneNumber(duplicate, phoneNumber);
	}

	@Test
	void aRecordChangedAtTheSameTimeToThePhoneNumberIsADuplicate() {
		String phoneNumber = this.fixtures.applicant().phoneNumber();
		UUID other = this.fixtures.applicant().id();

		ProviderDuplicateException duplicate = catchThrowableOfType(ProviderDuplicateException.class,
				() -> this.fixtures.inTransaction(() -> {
					ProviderEntity provider = this.providerRepository.findById(other).orElseThrow();
					provider.changePhoneNumber(phoneNumber);
					return this.service.saveChecked(provider);
				}));

		assertDuplicateWithoutThePhoneNumber(duplicate, phoneNumber);
		assertThat(inEthiopia(() -> this.fixtures.providers.get(other, ALL, STAFF)).phoneNumber())
			.isNotEqualTo(phoneNumber);
	}

	private static void assertDuplicateWithoutThePhoneNumber(ProviderDuplicateException duplicate,
			String phoneNumber) {
		assertThat(duplicate).as("409 provider-duplicate").isNotNull();
		assertThat(duplicate.getStatusCode().value()).isEqualTo(409);
		assertThat(duplicate.getBody().getType()).hasToString(ProviderDuplicateException.TYPE);
		String digits = phoneNumber.substring(1);
		for (Throwable cause = duplicate; cause != null; cause = cause.getCause()) {
			assertThat(String.valueOf(cause.getMessage())).doesNotContain(digits);
			assertThat(cause.toString()).doesNotContain(digits);
		}
		assertThat(duplicate.getBody().toString()).doesNotContain(digits);
	}

	// --- The document of a stage outcome ---

	@Test
	void aStageOutcomeNamesOnlyADocumentOfItsProvider() {
		UUID id = this.fixtures.applicant().id();
		UUID otherProvider = this.fixtures.applicant().id();
		ProviderDocumentView others = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, otherProvider,
				EXPIRES_ON);

		assertRefused(() -> this.fixtures.record(id, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION,
				StageOutcome.PASSED, others.id(), null), "unknown_document");
		assertRefused(() -> this.fixtures.record(id, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION,
				StageOutcome.FAILED, others.id(), "Test note"), "unknown_document");
		assertRefused(() -> this.fixtures.record(id, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION,
				StageOutcome.FAILED, UUID.randomUUID(), "Test note"), "unknown_document");

		ProviderDocumentView own = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, id, EXPIRES_ON);
		ProviderView passed = this.fixtures.record(id, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION,
				StageOutcome.PASSED, own.id(), null);
		assertThat(passed.stages()).filteredOn(stage -> stage.stage() == PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION)
			.singleElement()
			.satisfies(stage -> assertThat(stage.documentId()).isEqualTo(own.id()));
	}

	@Test
	void theDatabaseRefusesAStageOutcomeOnAnotherProvidersDocument() {
		UUID id = this.fixtures.applicant().id();
		ProviderDocumentView own = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, id, EXPIRES_ON);
		this.fixtures.record(id, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, StageOutcome.PASSED, own.id(), null);
		ProviderDocumentView others = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT,
				this.fixtures.applicant().id(), EXPIRES_ON);

		assertThatThrownBy(() -> this.fixtures.jdbc
			.sql("update provider_stage_records set document_id = :document where provider_id = :provider")
			.param("document", others.id())
			.param("provider", id)
			.update()).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("provider_stage_records_document_fkey");
	}

	private static void assertRefused(Runnable operation, String code) {
		ProviderInvalidInputException refusal = catchThrowableOfType(ProviderInvalidInputException.class,
				operation::run);
		assertThat(refusal).as("422 " + code).isNotNull();
		assertThat(refusal.errors()).extracting(ProviderInvalidInputException.InputError::code).contains(code);
	}

	// --- The candidate view ---

	@Test
	void aCandidateCarriesItsSkillsWithTheirCertificationLevels() {
		UUID id = this.fixtures.activeCleaner(EXPIRES_ON).id();

		ProviderCandidateView candidate = inEthiopia(() -> this.directory.find(id)).orElseThrow();

		assertThat(candidate.skills())
			.containsExactly(new ProviderCandidateView.Skill("cleaner", "cleaning", "level-1"));
		assertThat(candidate.toString()).doesNotContain(candidate.firstName());
	}

}
