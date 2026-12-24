package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ConfigBundleTests {

	private static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	private static final ConfigBundle BUNDLE = new ConfigBundle("staging", Instant.parse("2026-12-24T10:15:30Z"),
			ETHIOPIA, "pricing.rule-set", "cleaning.deep", UUID.fromString("01a2a257-e900-707e-b680-000000000003"), 3,
			1, Instant.parse("2027-01-01T00:00:00Z"), "Illustrative rate change",
			ConfigContent.parse("{\"rules\": [{\"type\": \"per-unit\", \"rate\": \"120.00\"}], \"currency\": \"ETB\"}"));

	@Test
	void roundTripsThroughItsJson() {
		ConfigBundle read = ConfigBundle.fromJson(BUNDLE.toJson());

		assertThat(read).isEqualTo(BUNDLE);
		assertThat(read.content().hash()).isEqualTo(BUNDLE.content().hash());
		assertThat(read.toJson()).isEqualTo(BUNDLE.toJson());
	}

	@Test
	void isReadableJsonWithItsFormatAndHash() {
		String json = BUNDLE.toJson();

		assertThat(json).startsWith("{\n").contains("\"format\" : \"" + ConfigBundle.FORMAT + "\"")
			.contains("\"contentHash\" : \"" + BUNDLE.content().hash() + "\"")
			.contains("\"rate\" : \"120.00\"");
	}

	@Test
	void reformattedButUnchangedContentIsStillAccepted() {
		String compact = BUNDLE.toJson().replace("\n", "").replace("  ", "");

		assertThat(ConfigBundle.fromJson(compact)).isEqualTo(BUNDLE);
	}

	@Test
	void contentChangedAfterExportIsRejected() {
		String tampered = BUNDLE.toJson().replace("\"120.00\"", "\"12.00\"");

		assertThatExceptionOfType(InvalidConfigBundleException.class).isThrownBy(() -> ConfigBundle.fromJson(tampered))
			.withMessageContaining("does not match its content hash");
	}

	@Test
	void anotherFormatOrMalformedJsonIsRejected() {
		assertThatExceptionOfType(InvalidConfigBundleException.class)
			.isThrownBy(() -> ConfigBundle.fromJson(BUNDLE.toJson().replace(ConfigBundle.FORMAT, "something/2")))
			.withMessageContaining("Unknown config bundle format");
		assertThatExceptionOfType(InvalidConfigBundleException.class).isThrownBy(() -> ConfigBundle.fromJson("{"));
		assertThatExceptionOfType(InvalidConfigBundleException.class)
			.isThrownBy(() -> ConfigBundle.fromJson(BUNDLE.toJson().replace("\"sourceVersionNumber\" : 3", "\"sourceVersionNumber\" : \"3\"")));
	}

}
