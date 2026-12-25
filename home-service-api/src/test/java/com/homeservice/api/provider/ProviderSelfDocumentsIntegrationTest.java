package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

/**
 * The provider app's own vetting documents (police clearance, health certificate) through
 * {@link ProviderSelfService}: a provider reading or changing their own documents is not a staff
 * access and appends nothing to the AuditLog, and with vetting processing off (Q27) the provider
 * can no more start, upload to or submit one than staff can.
 */
@IntegrationTest
class ProviderSelfDocumentsIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate EXPIRES_ON = LocalDate.of(2028, 1, 31);

	static final FileDeclaration PDF = new FileDeclaration("application/pdf", 1024, "0".repeat(64));

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	VettingProcessing vettingProcessing;

	@Autowired
	ProviderSelfService self;

	ProviderFixtures fixtures;

	UUID providerId;

	UUID account;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
		this.providerId = this.fixtures.applicant().id();
		this.account = UuidV7.next();
		this.fixtures.jdbc.sql("update providers set account_id = :account where id = :id")
			.param("account", this.account)
			.param("id", this.providerId)
			.update();
	}

	@AfterEach
	void tearDown() {
		this.vettingProcessing.reset();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void theProvidersOwnVettingDocumentsAreNotAuditedAsAStaffAccess(ProviderDocumentKind kind) {
		long head = auditEntries();

		ProviderDocumentView created = own(() -> this.self.createDocument(this.account,
				new NewProviderDocument(kind, null, null, null, EXPIRES_ON)));
		this.fixtures.addAvailableFile(created.id());
		ProviderDocumentView submitted = own(
				() -> this.self.submitDocument(this.account, created.id(), created.lockVersion()));
		own(() -> this.self.documents(this.account));
		ProviderDocumentView other = own(() -> this.self.createDocument(this.account,
				new NewProviderDocument(kind, null, null, null, EXPIRES_ON)));
		own(() -> this.self.requestDocumentUpload(this.account, other.id(), PDF));
		own(() -> this.self.withdrawDocument(this.account, other.id(), other.lockVersion()));

		assertThat(submitted.status()).isEqualTo(ProviderDocumentStatus.PENDING_REVIEW);
		assertThat(auditEntries()).isEqualTo(head);
		// A staff read of the same document is audited: the count above can change.
		inEthiopia(() -> this.fixtures.documents.get(created.id(), ALL, STAFF));
		assertThat(auditEntries()).isEqualTo(head + 1);
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void withVettingProcessingOffTheProviderCannotStartAVettingDocument(ProviderDocumentKind kind) {
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> own(() -> this.self.createDocument(this.account,
				new NewProviderDocument(kind, null, null, null, EXPIRES_ON))));
		assertThat(own(() -> this.self.documents(this.account)).items()).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void withVettingProcessingOffTheProviderCannotUploadToAVettingDocument(ProviderDocumentKind kind) {
		ProviderDocumentView document = this.fixtures.document(kind, this.providerId, EXPIRES_ON);
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> own(() -> this.self.requestDocumentUpload(this.account, document.id(), PDF)));
	}

	@ParameterizedTest
	@EnumSource(names = { "POLICE_CLEARANCE", "HEALTH_CERTIFICATE" })
	void withVettingProcessingOffTheProviderCannotSubmitAVettingDocument(ProviderDocumentKind kind) {
		ProviderDocumentView document = this.fixtures.document(kind, this.providerId, EXPIRES_ON);
		this.fixtures.addAvailableFile(document.id());
		this.vettingProcessing.switchTo(false);

		assertRefused(() -> own(() -> this.self.submitDocument(this.account, document.id(), document.lockVersion())));
		assertThat(this.fixtures.statusOf(document.id())).isEqualTo("AWAITING_FILES");
	}

	private static <T> T own(java.util.function.Supplier<T> operation) {
		return inEthiopia(operation);
	}

	private long auditEntries() {
		return this.fixtures.jdbc.sql("select count(*) from audit_log where market_id = :market")
			.param("market", ETHIOPIA)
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
