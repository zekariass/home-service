package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;

/** The published views never print personal data or internal notes. */
class ProviderViewsTests {

	@Test
	void aStageRecordDoesNotPrintItsNote() {
		StageRecordView record = new StageRecordView(PipelineStage.HEALTH_CHECK, StageOutcome.FAILED,
				ProviderActor.of(ProviderFixtures.STAFF), Instant.parse("2027-01-10T06:00:00Z"), null,
				LocalDate.of(2028, 1, 31), "Test note that is internal");

		assertThat(record.toString()).doesNotContain("Test note").contains("HEALTH_CHECK", "<redacted>");
		assertThat(record.note()).isEqualTo("Test note that is internal");
	}

	@Test
	void aCandidateDoesNotPrintItsFirstNameOrLanguages() {
		UUID id = UuidV7.next();
		ProviderCandidateView candidate = new ProviderCandidateView(id, "PR-TEST", ProviderStatus.ACTIVE, "Alphaname",
				List.of("xq"), 3, List.of("cleaning"),
				List.of(new ProviderCandidateView.Skill("cleaner", "cleaning", "level-1")), List.of(), null);

		assertThat(candidate.toString()).doesNotContain("Alphaname", "xq").contains(id.toString(), "level-1");
	}

}
