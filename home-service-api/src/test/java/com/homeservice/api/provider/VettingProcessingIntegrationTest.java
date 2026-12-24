package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.time.TestClock;

/**
 * OPEN-QUESTION Q27: with vetting processing off, as it is unless configured, no police clearance
 * or health certificate document is started, uploaded to, completed, submitted or verified, and
 * neither vetting stage is recorded (422 {@code vetting_processing_disabled}). The set-up runs with
 * processing on, as the test profile configures it; each test then switches it off.
 */
@IntegrationTest
class VettingProcessingIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate EXPIRES_ON = LocalDate.of(2028, 1, 31);

	static final String SHA256 = "0".repeat(64);

	@Autowired
	ApplicationContext context;

	@Autowired
	VettingProcessing vettingProcessing;

	@Autowired
	TestClock clock;

	ProviderFixtures fixtures;

	UUID providerId;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
		this.providerId = this.fixtures.applicant().id();
	}

	@AfterEach
	void tearDown() {
		this.vettingProcessing.reset();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void aVettingDocumentIsNotStarted(ProviderDocumentKind kind) {
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> this.fixtures.document(kind, this.providerId, EXPIRES_ON));
		assertThat(inEthiopia(() -> this.fixtures.documents.listForProvider(this.providerId, ALL, STAFF)).items())
			.isEmpty();
	}

	@Test
	void anIdentityDocumentIsStillHandled() {
		this.vettingProcessing.switchTo(false);

		ProviderDocumentView verified = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT, this.providerId,
				EXPIRES_ON);

		assertThat(verified.status()).isEqualTo(ProviderDocumentStatus.VERIFIED);
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void noFileIsUploadedToAVettingDocument(ProviderDocumentKind kind) {
		ProviderDocumentView document = this.fixtures.document(kind, this.providerId, EXPIRES_ON);
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> inEthiopia(() -> this.fixtures.documents.requestUpload(document.id(),
				new FileDeclaration("application/pdf", 1024, SHA256), STAFF, ALL)));
	}

	@Test
	void noUploadToAVettingDocumentIsCompleted() {
		ProviderDocumentView document = this.fixtures.document(ProviderDocumentKind.POLICE_CLEARANCE, this.providerId,
				EXPIRES_ON);
		UUID file = this.fixtures.addAvailableFile(document.id());
		this.vettingProcessing.switchTo(false);

		assertRefused(
				() -> inEthiopia(() -> this.fixtures.documents.completeUpload(document.id(), file, STAFF, ALL)));
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void aVettingDocumentIsNotSubmitted(ProviderDocumentKind kind) {
		ProviderDocumentView document = this.fixtures.document(kind, this.providerId, EXPIRES_ON);
		this.fixtures.addAvailableFile(document.id());
		this.vettingProcessing.switchTo(false);

		assertRefused(
				() -> inEthiopia(() -> this.fixtures.documents.submit(document.id(), document.lockVersion(), STAFF, ALL)));
		assertThat(this.fixtures.statusOf(document.id())).isEqualTo("AWAITING_FILES");
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void aVettingDocumentIsNotVerified(ProviderDocumentKind kind) {
		ProviderDocumentView document = this.fixtures.pendingReview(kind, this.providerId, EXPIRES_ON);
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> inEthiopia(() -> this.fixtures.documents.verify(document.id(), document.lockVersion(), null,
				null, null, STAFF, ALL)));
		assertThat(this.fixtures.statusOf(document.id())).isEqualTo("PENDING_REVIEW");
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CHECK" })
	void aPassedVettingStageIsNotRecorded(PipelineStage stage) {
		ProviderDocumentView document = this.fixtures.verified(stage.documentKind().orElseThrow(), this.providerId,
				EXPIRES_ON);
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> this.fixtures.record(this.providerId, stage, StageOutcome.PASSED, document.id(), null));
		assertThat(stageRecords()).isZero();
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CHECK" })
	void aFailedVettingStageIsNotRecorded(PipelineStage stage) {
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> this.fixtures.record(this.providerId, stage, StageOutcome.FAILED, null, "Test note"));
		assertThat(stageRecords()).isZero();
	}

	@Test
	void anotherStageIsStillRecorded() {
		this.vettingProcessing.switchTo(false);

		this.fixtures.record(this.providerId, PipelineStage.SCREENING_CALL, StageOutcome.PASSED, null, null);

		assertThat(this.fixtures.jdbc
			.sql("select count(*) from provider_stage_records where provider_id = :id and stage = 'SCREENING_CALL'")
			.param("id", this.providerId)
			.query(Long.class)
			.single()).isOne();
	}

	@Test
	void theSwitchIsBackOnAfterAReset() {
		this.vettingProcessing.switchTo(false);
		this.vettingProcessing.reset();

		assertThat(this.vettingProcessing.enabled()).isTrue();
		assertThat(this.fixtures.document(ProviderDocumentKind.POLICE_CLEARANCE, this.providerId, EXPIRES_ON).status())
			.isEqualTo(ProviderDocumentStatus.AWAITING_FILES);
	}

	private long stageRecords() {
		return this.fixtures.jdbc
			.sql("select count(*) from provider_stage_records where provider_id = :id and stage in ('POLICE_CLEARANCE', 'HEALTH_CHECK')")
			.param("id", this.providerId)
			.query(Long.class)
			.single();
	}

	private static void assertRefused(Runnable operation) {
		ProviderInvalidInputException refusal = catchThrowableOfType(ProviderInvalidInputException.class,
				operation::run);
		assertThat(refusal).as("refused with 422").isNotNull();
		assertThat(refusal.getStatusCode().value()).isEqualTo(422);
		assertThat(refusal.errors()).extracting(ProviderInvalidInputException.InputError::code)
			.contains("vetting_processing_disabled");
	}

}
