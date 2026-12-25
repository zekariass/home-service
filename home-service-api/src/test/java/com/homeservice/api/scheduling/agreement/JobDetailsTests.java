package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.RiskTierView;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.scheduling.agreement.InvalidJobDetailsException.Reason;
import com.homeservice.api.scheduling.persistence.JobDetailsSnapshot;
import com.homeservice.api.shared.money.Money;

/**
 * Taking the job-details snapshot (Plan P1.SL2) without a database: the risk tier it takes from
 * the catalogue, the services and variants it refuses, the checks on what booking passes, the
 * comparison for replays, and that personal data stays out of {@code toString} and exception
 * messages. Every name and note here is fake.
 */
class JobDetailsTests {

	static final String FAKE_FIRST_NAME = "Examplename";

	static final String FAKE_NOTES = "Example note: the gate is the green one, please ring twice.";

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	final CatalogueService catalogue = mock();

	final JobDetails jobDetails = new JobDetails(this.catalogue);

	static ServiceView service(String code, String riskTierCode, String... variantCodes) {
		List<VariantView> variants = java.util.Arrays.stream(variantCodes)
			.map(variant -> new VariantView(UUID.randomUUID(), variant, List.of(), List.of()))
			.toList();
		return new ServiceView(UUID.randomUUID(), code, "cleaning",
				new RiskTierView(UUID.randomUUID(), riskTierCode, List.of()), List.of(ServiceModel.ONE_TIME_VISIT),
				true, true, List.of(), variants, List.of(), List.of());
	}

	// --- Taken from the catalogue ---

	@Test
	void theSnapshotKeepsWhatBookingPassedAndTakesTheRiskTierFromTheCatalogue() {
		given(this.catalogue.getActiveService("elderly-care"))
			.willReturn(service("elderly-care", "enhanced-safeguarding", "companionship", "assistance"));

		JobDetailsSnapshot snapshot = this.jobDetails
			.take(new NewJobDetails("elderly-care", "assistance", FAKE_FIRST_NAME, FAKE_NOTES), NOW);

		assertThat(snapshot.getServiceCode()).isEqualTo("elderly-care");
		assertThat(snapshot.getVariantCode()).isEqualTo("assistance");
		assertThat(snapshot.getRiskTierCode()).isEqualTo("enhanced-safeguarding");
		assertThat(snapshot.getRecipientFirstName()).isEqualTo(FAKE_FIRST_NAME);
		assertThat(snapshot.getCustomerNotes()).isEqualTo(FAKE_NOTES);
		assertThat(snapshot.getTakenAt()).isEqualTo(NOW);
		UUID agreementId = UUID.randomUUID();
		assertThat(JobDetails.agreedService(agreementId, snapshot))
			.isEqualTo(new AgreedServiceView(agreementId, "elderly-care", "assistance", "enhanced-safeguarding", NOW));
		assertThat(JobDetails.jobCard(agreementId, snapshot))
			.isEqualTo(new JobCardView(agreementId, FAKE_FIRST_NAME, FAKE_NOTES, NOW));
	}

	@Test
	void aServiceTheMarketHasNoActiveOneOfIsRefused() {
		given(this.catalogue.getActiveService("no-such-service"))
			.willThrow(new ServiceNotFoundException("no-such-service"));

		assertThatExceptionOfType(InvalidJobDetailsException.class)
			.isThrownBy(() -> this.jobDetails.take(new NewJobDetails("no-such-service", "deep", FAKE_FIRST_NAME,
					FAKE_NOTES), NOW))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.SERVICE_NOT_ACTIVE))
			.withMessageNotContaining(FAKE_FIRST_NAME)
			.withMessageNotContaining("gate");
	}

	@Test
	void aVariantTheServiceHasNoActiveOneOfIsRefused() {
		given(this.catalogue.getActiveService("house-cleaning")).willReturn(service("house-cleaning", "standard", "deep"));

		assertThatExceptionOfType(InvalidJobDetailsException.class)
			.isThrownBy(() -> this.jobDetails.take(new NewJobDetails("house-cleaning", "regular", FAKE_FIRST_NAME,
					FAKE_NOTES), NOW))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.VARIANT_NOT_ACTIVE))
			.withMessageNotContaining(FAKE_FIRST_NAME)
			.withMessageNotContaining("gate");
	}

	// --- What booking may pass ---

	@Test
	void codesMustBeCatalogueCodes() {
		for (String code : List.of("", "House-cleaning", "house_cleaning", "-deep", "deep-", "a".repeat(61))) {
			assertThatExceptionOfType(IllegalArgumentException.class).as(code)
				.isThrownBy(() -> new NewJobDetails(code, "deep", null, null));
			assertThatExceptionOfType(IllegalArgumentException.class).as(code)
				.isThrownBy(() -> new NewJobDetails("house-cleaning", code, null, null));
		}
		assertThat(new NewJobDetails("a".repeat(60), "deep-2", null, null).serviceCode()).hasSize(60);
	}

	@Test
	void theFirstNameAndNotesAreOptionalAndABlankOneCountsAsAbsent() {
		NewJobDetails blank = new NewJobDetails("house-cleaning", "deep", " \t", "");

		assertThat(blank.recipientFirstName()).isNull();
		assertThat(blank.customerNotes()).isNull();
		assertThat(new NewJobDetails("house-cleaning", "deep", null, null)).isEqualTo(blank);
		assertThat(new NewJobDetails("house-cleaning", "deep", " Example ", FAKE_NOTES).recipientFirstName())
			.as("kept exactly as given")
			.isEqualTo(" Example ");
	}

	@Test
	void theFirstNameAndNotesHaveAMaximumLengthInCharactersAndTheRefusalNeverQuotesThem() {
		// Ethiopic letters are one character each, as the contract and PostgreSQL count them.
		String ethiopicName = "ኤ".repeat(100);
		String longName = "Example" + "x".repeat(94);
		String longNotes = "Example gate " + "y".repeat(988);

		assertThat(new NewJobDetails("house-cleaning", "deep", ethiopicName, "ማ".repeat(1000)).recipientFirstName())
			.isEqualTo(ethiopicName);
		// An emoji is two UTF-16 units but one character.
		assertThat(new NewJobDetails("house-cleaning", "deep", "\uD83D\uDE00".repeat(100), null).recipientFirstName())
			.hasSize(200);
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> new NewJobDetails("house-cleaning", "deep", longName, null))
			.withMessageContaining("recipientFirstName")
			.withMessageNotContaining("Example");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> new NewJobDetails("house-cleaning", "deep", null, longNotes))
			.withMessageContaining("customerNotes")
			.withMessageNotContaining("Example");
	}

	// --- Replays ---

	@Test
	void aReplayIsTheSameOnlyWithTheSameCodesFirstNameAndNotes() {
		JobDetailsSnapshot stored = new JobDetailsSnapshot("house-cleaning", "deep", "standard", FAKE_FIRST_NAME,
				FAKE_NOTES, NOW);

		assertThat(JobDetails.same(stored, new NewJobDetails("house-cleaning", "deep", FAKE_FIRST_NAME, FAKE_NOTES)))
			.isTrue();
		assertThat(JobDetails.same(stored, new NewJobDetails("house-cleaning", "regular", FAKE_FIRST_NAME, FAKE_NOTES)))
			.isFalse();
		assertThat(JobDetails.same(stored, new NewJobDetails("garden-care", "deep", FAKE_FIRST_NAME, FAKE_NOTES)))
			.isFalse();
		assertThat(JobDetails.same(stored, new NewJobDetails("house-cleaning", "deep", "Othername", FAKE_NOTES)))
			.isFalse();
		assertThat(JobDetails.same(stored, new NewJobDetails("house-cleaning", "deep", FAKE_FIRST_NAME, null)))
			.isFalse();
		assertThat(JobDetails.same(stored, null)).isFalse();
		assertThat(JobDetails.same(null, new NewJobDetails("house-cleaning", "deep", null, null))).isFalse();
		assertThat(JobDetails.same(null, null)).isTrue();
	}

	// --- Personal data stays out of toString ---

	@Test
	void toStringLeavesOutTheFirstNameAndTheNotes() {
		NewJobDetails details = new NewJobDetails("house-cleaning", "deep", FAKE_FIRST_NAME, FAKE_NOTES);
		NewAgreement agreement = new NewAgreement(UUID.randomUUID(), 1, AgreementKind.ONE_TIME_ORDER,
				UUID.randomUUID(), UUID.randomUUID(), null, "house-cleaning.deep", ZoneId.of("Africa/Addis_Ababa"),
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				Money.of("1250.00", "ETB"), null, null, details);
		UUID agreementId = UUID.randomUUID();

		for (Object holder : List.of(details, agreement,
				new JobDetailsSnapshot("house-cleaning", "deep", "standard", FAKE_FIRST_NAME, FAKE_NOTES, NOW),
				new JobCardView(agreementId, FAKE_FIRST_NAME, FAKE_NOTES, NOW))) {
			assertThat(holder.toString()).as(holder.getClass().getSimpleName())
				.doesNotContain(FAKE_FIRST_NAME)
				.doesNotContain("gate")
				.contains("[redacted]");
		}
		assertThat(details.toString()).contains("house-cleaning", "deep");
		assertThat(new NewJobDetails("house-cleaning", "deep", null, null).toString())
			.isEqualTo("NewJobDetails[serviceCode=house-cleaning, variantCode=deep, recipientFirstName=none, "
					+ "customerNotes=none]");
	}

	// --- The constructors booking and the tests call ---

	@Test
	void theOlderConstructorsMakeAnAgreementWithoutJobDetailsAndWithJobDetailsAddsThem() {
		NewServiceLocation location = new NewServiceLocation(java.util.Map.of("location", "9.0,38.8"),
				UUID.randomUUID());
		NewJobDetails details = new NewJobDetails("house-cleaning", "deep", null, null);
		@SuppressWarnings("deprecation")
		NewAgreement withLocation = new NewAgreement(UUID.randomUUID(), 1, AgreementKind.ONE_TIME_ORDER,
				UUID.randomUUID(), UUID.randomUUID(), null, "house-cleaning.deep", ZoneId.of("Africa/Addis_Ababa"),
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				Money.of("1250.00", "ETB"), null, location);

		assertThat(withLocation.jobDetails()).isNull();
		NewAgreement withDetails = withLocation.withJobDetails(details);
		assertThat(withDetails.jobDetails()).isEqualTo(details);
		assertThat(withDetails.serviceLocation()).isEqualTo(location);
		assertThat(withDetails.withJobDetails(null)).isEqualTo(withLocation);
	}

}
