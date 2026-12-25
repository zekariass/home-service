package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

/** When a document's two timers are due, in the market's time zone. */
class DocumentExpiryTimersTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Test
	void theWarningIsDueAtTheStartOfTheDayTheWindowOpens() {
		// 31 March 2027 less 30 days is 1 March, which starts at 21:00 UTC the day before.
		assertThat(DocumentExpiryTimers.warningDue(LocalDate.of(2027, 3, 31), 30, ADDIS_ABABA, NOW))
			.isEqualTo(Instant.parse("2027-02-28T21:00:00Z"));
	}

	@Test
	void theWarningIsDueNowWhenTheWindowHasAlreadyOpened() {
		assertThat(DocumentExpiryTimers.warningDue(LocalDate.of(2027, 1, 20), 30, ADDIS_ABABA, NOW)).isEqualTo(NOW);
	}

	@Test
	void theWindowLengthIsTheMarketsSetting() {
		assertThat(DocumentExpiryTimers.warningDue(LocalDate.of(2027, 3, 31), 14, ADDIS_ABABA, NOW))
			.isEqualTo(Instant.parse("2027-03-16T21:00:00Z"));
	}

	@Test
	void theDocumentExpiresWhenItsLastDayEnds() {
		assertThat(DocumentExpiryTimers.expiryDue(LocalDate.of(2027, 3, 31), ADDIS_ABABA))
			.isEqualTo(Instant.parse("2027-03-31T21:00:00Z"));
		assertThat(DocumentExpiryTimers.expiryDue(LocalDate.of(2027, 3, 31), ZoneId.of("Africa/Kampala")))
			.isEqualTo(Instant.parse("2027-03-31T21:00:00Z"));
		assertThat(DocumentExpiryTimers.expiryDue(LocalDate.of(2027, 3, 31), ZoneId.of("UTC")))
			.isEqualTo(Instant.parse("2027-04-01T00:00:00Z"));
	}

}
