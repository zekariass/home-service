package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.UGANDA;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * The withholding rules of provider.yaml (Q25) and the audit of what they withhold by default:
 * a caller without {@code provider.view-vetting-details} can infer no vetting outcome, neither
 * from a record, a list nor a document; reviewing an identity document needs
 * {@code provider.view-identity-documents}; and every response that includes vetting details or
 * document numbers, and every search, is recorded in the AuditLog.
 */
@IntegrationTest
class ProviderAccessIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate EXPIRES_ON = LocalDate.of(2028, 1, 31);

	/** {@code provider.view-providers} only. */
	static final ProviderAccess VIEWER = new ProviderAccess(true, false, false, false, false, false, false);

	/** {@code provider.view-providers} and {@code provider.view-vetting-details}. */
	static final ProviderAccess VETTING_VIEWER = new ProviderAccess(true, false, false, false, true, false, false);

	/** {@code provider.view-providers} and {@code provider.view-identity-documents}. */
	static final ProviderAccess DOCUMENT_VIEWER = new ProviderAccess(true, false, false, true, false, false, false);

	/** {@code provider.manage-pipeline} without {@code provider.view-identity-documents}. */
	static final ProviderAccess PIPELINE_ONLY = new ProviderAccess(true, false, true, false, false, false, false);

	static final String VETTING_READ = "provider.vetting-details.read";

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
		this.fixtures.jdbc.sql("""
				update provider_requirement_sets set required_stages = array_remove(required_stages, 'POLICE_CLEARANCE')
				where market_id = :market and risk_tier_code = 'standard'""").param("market", ETHIOPIA).update();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- currentStage and the stage filter (Q25) ---

	@Test
	void everyStageFromPoliceClearanceOnRevealsVettingProgress() {
		assertThat(Arrays.stream(PipelineStage.values()).filter(PipelineStage::revealsVettingProgress))
			.containsExactly(PipelineStage.POLICE_CLEARANCE, PipelineStage.HEALTH_CHECK, PipelineStage.TRAINING,
					PipelineStage.ACTIVATION);
	}

	@Test
	void aCurrentStageAfterTheVettingStagesIsWithheldWithoutTheVettingPermission() {
		UUID id = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(id, EXPIRES_ON);
		assertThat(inEthiopia(() -> this.fixtures.providers.get(id, ALL, STAFF)).currentStage())
			.isEqualTo(PipelineStage.ACTIVATION);

		ProviderView view = inEthiopia(() -> this.fixtures.providers.get(id, VIEWER, STAFF));
		assertThat(view.currentStage()).isNull();
		assertThat(view.withheld()).contains(WithheldSection.VETTING_DETAILS);
		assertThat(summary(id, VIEWER).currentStage()).isNull();

		assertThat(inEthiopia(() -> this.fixtures.providers.get(id, VETTING_VIEWER, STAFF)).currentStage())
			.isEqualTo(PipelineStage.ACTIVATION);
		assertThat(summary(id, VETTING_VIEWER).currentStage()).isEqualTo(PipelineStage.ACTIVATION);
	}

	@Test
	void aVettingCurrentStageIsWithheldWithoutTheVettingPermission() {
		requirePoliceClearanceForCleaning();
		UUID id = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(id, EXPIRES_ON);
		assertThat(inEthiopia(() -> this.fixtures.providers.get(id, ALL, STAFF)).currentStage())
			.isEqualTo(PipelineStage.POLICE_CLEARANCE);

		assertThat(inEthiopia(() -> this.fixtures.providers.get(id, VIEWER, STAFF)).currentStage()).isNull();
		assertThat(summary(id, VIEWER).currentStage()).isNull();
	}

	@Test
	void aCurrentStageBeforeTheVettingStagesIsShown() {
		UUID id = this.fixtures.applicant().id();

		assertThat(inEthiopia(() -> this.fixtures.providers.get(id, VIEWER, STAFF)).currentStage())
			.isEqualTo(PipelineStage.SCREENING_CALL);
		assertThat(summary(id, VIEWER).currentStage()).isEqualTo(PipelineStage.SCREENING_CALL);
	}

	@Test
	void theStageFilterRefusesTheVettingAndLaterStagesWithoutTheVettingPermission() {
		for (PipelineStage stage : PipelineStage.values()) {
			if (stage.revealsVettingProgress()) {
				assertThatThrownBy(() -> list(stage, VIEWER)).as(stage.name())
					.isInstanceOf(ProviderActionForbiddenException.class);
			}
			else {
				assertThat(list(stage, VIEWER)).as(stage.name()).isNotNull();
			}
			assertThat(list(stage, VETTING_VIEWER)).as(stage.name()).isNotNull();
		}
	}

	@Test
	void theStageFilterFindsLaterStagesOnlyForTheVettingPermission() {
		UUID id = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(id, EXPIRES_ON);

		assertThat(list(PipelineStage.ACTIVATION, VETTING_VIEWER).items()).extracting(ProviderSummaryView::id)
			.contains(id);
		assertThatThrownBy(() -> list(PipelineStage.ACTIVATION, VIEWER))
			.isInstanceOf(ProviderActionForbiddenException.class);
		assertThatThrownBy(() -> list(PipelineStage.TRAINING, VIEWER))
			.isInstanceOf(ProviderActionForbiddenException.class);
	}

	// --- Vetting documents ---

	@Test
	void aVettingDocumentDoesNotExistForAViewer() {
		UUID id = this.fixtures.applicant().id();
		ProviderDocumentView vetting = this.fixtures.pendingReview(ProviderDocumentKind.HEALTH_CERTIFICATE, id,
				EXPIRES_ON);
		ProviderDocumentView identity = this.fixtures.pendingReview(ProviderDocumentKind.IDENTITY_DOCUMENT, id,
				EXPIRES_ON);

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.documents.get(vetting.id(), VIEWER, STAFF)))
			.isInstanceOf(ProviderDocumentNotFoundException.class);
		assertThat(inEthiopia(() -> this.fixtures.documents.listForProvider(id, VIEWER, STAFF)).items())
			.extracting(ProviderDocumentView::id)
			.containsExactly(identity.id());
		assertThat(inEthiopia(() -> this.fixtures.documents.queue(null, null, null, null, 100, VIEWER, STAFF)).items())
			.extracting(ProviderDocumentView::id)
			.contains(identity.id())
			.doesNotContain(vetting.id());

		assertThat(inEthiopia(() -> this.fixtures.documents.get(vetting.id(), VETTING_VIEWER, STAFF)).id())
			.isEqualTo(vetting.id());
		assertThat(inEthiopia(() -> this.fixtures.documents.queue(null, null, null, null, 100, VETTING_VIEWER, STAFF))
			.items()).extracting(ProviderDocumentView::id).contains(identity.id(), vetting.id());
	}

	// --- Identity documents ---

	@Test
	void reviewingAnIdentityDocumentNeedsTheIdentityDocumentPermission() {
		UUID id = this.fixtures.applicant().id();
		ProviderDocumentView pending = this.fixtures.pendingReview(ProviderDocumentKind.IDENTITY_DOCUMENT, id,
				EXPIRES_ON);
		ProviderDocumentView verified = this.fixtures.verified(ProviderDocumentKind.IDENTITY_DOCUMENT,
				this.fixtures.applicant().id(), EXPIRES_ON);

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.documents.verify(pending.id(), pending.lockVersion(),
				null, null, null, STAFF, PIPELINE_ONLY)))
			.isInstanceOf(ProviderActionForbiddenException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.documents.reject(pending.id(), pending.lockVersion(),
				"Test reason", "Test message", STAFF, PIPELINE_ONLY)))
			.isInstanceOf(ProviderActionForbiddenException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.documents.revoke(verified.id(), verified.lockVersion(),
				"Test reason", STAFF, PIPELINE_ONLY)))
			.isInstanceOf(ProviderActionForbiddenException.class);

		assertThat(this.fixtures.statusOf(pending.id())).isEqualTo("PENDING_REVIEW");
		assertThat(this.fixtures.statusOf(verified.id())).isEqualTo("VERIFIED");
	}

	// --- Audit ---

	@Test
	void aSearchIsAuditedWithTheMaskedPhoneNumberOnly() {
		ProviderView applicant = this.fixtures.applicant();
		String phoneNumber = applicant.phoneNumber();

		inEthiopia(() -> this.fixtures.providers.search(phoneNumber, null, null, null, 10, VIEWER, STAFF));

		String details = this.fixtures.jdbc.sql("""
				select details::text from audit_log
				where market_id = :market and action = 'provider.providers.searched'
				order by chain_seq desc limit 1""").param("market", ETHIOPIA).query(String.class).single();
		assertThat(details).doesNotContain(phoneNumber)
			.doesNotContain(phoneNumber.substring(1, phoneNumber.length() - 2))
			.contains(ProviderService.maskPhoneNumber(phoneNumber));
	}

	@Test
	void readingAVettingDocumentIsAudited() {
		UUID id = this.fixtures.applicant().id();
		ProviderDocumentView vetting = this.fixtures.document(ProviderDocumentKind.POLICE_CLEARANCE, id, EXPIRES_ON);
		long before = accesses(VETTING_READ, vetting.id());

		inEthiopia(() -> this.fixtures.documents.get(vetting.id(), VETTING_VIEWER, STAFF));

		assertThat(accesses(VETTING_READ, vetting.id())).isEqualTo(before + 1);
	}

	@Test
	void readingADocumentNumberIsAudited() {
		UUID id = this.fixtures.applicant().id();
		ProviderDocumentView identity = this.fixtures.identityDocumentAwaitingFiles(id, EXPIRES_ON);
		String action = "provider.identity-document-number.read";
		long before = accesses(action, identity.id());

		ProviderDocumentView withheld = inEthiopia(() -> this.fixtures.documents.get(identity.id(), VIEWER, STAFF));
		assertThat(withheld.documentNumber()).isNull();
		assertThat(accesses(action, identity.id())).isEqualTo(before);

		ProviderDocumentView shown = inEthiopia(
				() -> this.fixtures.documents.get(identity.id(), DOCUMENT_VIEWER, STAFF));
		assertThat(shown.documentNumber()).isNotNull();
		assertThat(accesses(action, identity.id())).isEqualTo(before + 1);
	}

	@Test
	void readingARecordWithVettingStagesIsAudited() {
		UUID id = this.fixtures.applicant().id();
		this.fixtures.record(id, PipelineStage.HEALTH_CHECK, StageOutcome.FAILED, null, "Test note");
		long before = accesses(VETTING_READ, id);

		inEthiopia(() -> this.fixtures.providers.get(id, VIEWER, STAFF));
		assertThat(accesses(VETTING_READ, id)).isEqualTo(before);

		inEthiopia(() -> this.fixtures.providers.get(id, VETTING_VIEWER, STAFF));
		assertThat(accesses(VETTING_READ, id)).isEqualTo(before + 1);
	}

	@Test
	void anEligibilityResultThatDependsOnVettingIsAuditedForTheVettingPermission() {
		UUID id = this.fixtures.activeCleaner(EXPIRES_ON).id();
		long before = accesses(VETTING_READ, id);

		inEthiopia(() -> this.fixtures.eligibility.check(id, "house-cleaning", VETTING_VIEWER, STAFF));
		assertThat(accesses(VETTING_READ, id)).as("no vetting check is needed").isEqualTo(before);

		requirePoliceClearanceForCleaning();
		inEthiopia(() -> this.fixtures.eligibility.check(id, "house-cleaning", VIEWER, STAFF));
		assertThat(accesses(VETTING_READ, id)).as("nothing of vetting is shown").isEqualTo(before);

		ProviderEligibilityView eligibility = inEthiopia(
				() -> this.fixtures.eligibility.check(id, "house-cleaning", VETTING_VIEWER, STAFF));
		assertThat(eligibility.reasons()).extracting(EligibilityReason::stage)
			.containsExactly(PipelineStage.POLICE_CLEARANCE);
		assertThat(accesses(VETTING_READ, id)).isEqualTo(before + 1);

		inEthiopia(() -> this.fixtures.eligibility.check(id, "house-cleaning"));
		assertThat(accesses(VETTING_READ, id)).as("backend callers are not audited").isEqualTo(before + 1);
	}

	@Test
	void anUpdateIsAuditedWithItsFieldsAndReasonButNotItsValues() {
		UUID id = this.fixtures.applicant().id();

		inEthiopia(() -> this.fixtures.providers.update(id, new ProviderChanges(this.fixtures.lockVersion(id),
				"Test update reason", null, "Gammaname", null, null, null, null, null, null, null), STAFF, ALL));

		String details = this.fixtures.jdbc.sql("""
				select details::text from audit_log
				where market_id = :market and action = 'provider.record.changed' and target_id = :target
				order by chain_seq desc limit 1""")
			.param("market", ETHIOPIA)
			.param("target", id.toString())
			.query(String.class)
			.single();
		assertThat(details).contains("firstName", "Test update reason").doesNotContain("Gammaname");
	}

	// --- Markets ---

	@Test
	void aProviderOfAnotherMarketIsNotFound() {
		UUID id = this.fixtures.applicant().id();

		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> this.fixtures.providers.get(id, ALL, STAFF)))
			.isInstanceOf(ProviderNotFoundException.class);
		assertThatThrownBy(() -> MarketScope.call(UGANDA,
				() -> this.fixtures.eligibility.check(id, "house-cleaning", ALL, STAFF)))
			.isInstanceOf(ProviderNotFoundException.class);
	}

	// --- Helpers ---

	/** Makes the illustrative {@code standard} tier need POLICE_CLEARANCE; tearDown undoes it. */
	private void requirePoliceClearanceForCleaning() {
		this.fixtures.jdbc.sql("""
				update provider_requirement_sets
				set required_stages = array_append(required_stages, 'POLICE_CLEARANCE')
				where market_id = :market and risk_tier_code = 'standard'""").param("market", ETHIOPIA).update();
	}

	private ProviderSummaryView summary(UUID id, ProviderAccess access) {
		return list(null, access).items()
			.stream()
			.filter(summary -> summary.id().equals(id))
			.findFirst()
			.orElseThrow();
	}

	private ProviderPage list(@Nullable PipelineStage stage, ProviderAccess access) {
		return inEthiopia(() -> this.fixtures.providers.list(null, stage, null, null, null, null, null, 100, access));
	}

	private long accesses(String action, UUID targetId) {
		return this.fixtures.jdbc
			.sql("select count(*) from audit_log where market_id = :market and action = :action and target_id = :target")
			.param("market", ETHIOPIA)
			.param("action", action)
			.param("target", targetId.toString())
			.query(Long.class)
			.single();
	}

}
