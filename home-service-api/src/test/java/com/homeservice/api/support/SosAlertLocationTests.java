package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** How a phone's fix is kept (support.yaml LOCATION): rounded, or dropped, never refused. Fake coordinates. */
class SosAlertLocationTests {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final SosProperties.Settings SETTINGS = new SosProperties.Settings(Duration.ofMinutes(2), 5,
			Duration.ofMinutes(10), Duration.ofDays(30));

	@Test
	void aFixIsRoundedToTheConfiguredDecimalPlacesAndWholeMetres() {
		SosAlertService.Location kept = SosAlertService.location(fix("9.0123456", "-38.7654349", "12.6", NOW), NOW,
				SETTINGS);
		assertThat(kept).isNotNull();
		assertThat(kept.latitude()).isEqualTo(new BigDecimal("9.01235"));
		assertThat(kept.longitude()).isEqualTo(new BigDecimal("-38.76543"));
		assertThat(kept.accuracyMetres()).isEqualTo(13);
		assertThat(kept.toString()).doesNotContain("9.01");
	}

	@Test
	void aMissingOrOutOfRangeFixIsDropped() {
		assertThat(SosAlertService.location(null, NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix(null, "38", null, null), NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix("9", null, null, null), NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix("90.1", "38", null, null), NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix("9", "-180.5", null, null), NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix("9", "38", "-1", null), NOW, SETTINGS)).isNull();
		assertThat(SosAlertService.location(fix("90", "180", "0", null), NOW, SETTINGS)).isNotNull();
	}

	@Test
	void aFixWithoutATimeOrDatedAfterItsReceiptTakesTheReceiptTime() {
		assertThat(SosAlertService.location(fix("9", "38", null, null), NOW, SETTINGS).fixedAt()).isEqualTo(NOW);
		assertThat(SosAlertService.location(fix("9", "38", null, NOW.plusSeconds(600)), NOW, SETTINGS).fixedAt())
			.isEqualTo(NOW);
		assertThat(SosAlertService.location(fix("9", "38", null, NOW.minusSeconds(60)), NOW, SETTINGS).fixedAt())
			.isEqualTo(NOW.minusSeconds(60));
	}

	private static SosAlertView.Fix fix(String latitude, String longitude, String accuracy, Instant fixedAt) {
		return new SosAlertView.Fix((latitude == null) ? null : new BigDecimal(latitude),
				(longitude == null) ? null : new BigDecimal(longitude), (accuracy == null) ? null : new BigDecimal(accuracy),
				fixedAt);
	}

}
