package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class ConfigContentTests {

	@Test
	void propertyOrderAndWhitespaceDoNotChangeTheContentOrItsHash() {
		ConfigContent a = ConfigContent.parse("{\"b\": 1, \"a\": {\"y\": true, \"x\": null}}");
		ConfigContent b = ConfigContent.parse("{ \"a\" : { \"x\" : null , \"y\" : true } , \"b\" : 1 }");

		assertThat(a).isEqualTo(b);
		assertThat(a.hash()).isEqualTo(b.hash());
		assertThat(a.json()).isEqualTo("{\"a\":{\"x\":null,\"y\":true},\"b\":1}");
	}

	@Test
	void theHashIsTheSha256OfTheCanonicalText() {
		// echo -n '{"a":1}' | sha256sum
		assertThat(ConfigContent.parse("{\"a\":1}").hash())
			.isEqualTo("015abd7f5cc57a2dd94b7590f04ad8084273905ee33ec5cebeae62276a97f862");
	}

	@Test
	void decimalsKeepTheirScaleAndAreWrittenPlain() {
		ConfigContent content = ConfigContent.parse("{\"rate\": 1.50, \"big\": 1E+3, \"small\": 1.0E-8}");

		assertThat(content.json()).isEqualTo("{\"big\":1000,\"rate\":1.50,\"small\":0.000000010}");
		assertThat(content).isNotEqualTo(ConfigContent.parse("{\"rate\": 1.5, \"big\": 1000, \"small\": 1.0E-8}"));
	}

	@Test
	void ethiopicTextAndEscapesRoundTrip() {
		ConfigContent content = ConfigContent.parse("{\"label\": \"ጽዳት \\\"deep\\\"\\n\"}");

		assertThat(ConfigContent.parse(content.json())).isEqualTo(content);
		assertThat(content.tree().get("label").asString()).isEqualTo("ጽዳት \"deep\"\n");
	}

	@Test
	void contentFromARecordReadsBackAsTheRecord() {
		Sample sample = new Sample("cleaning.deep", new BigDecimal("2.50"), List.of("windows", "balcony"));

		ConfigContent content = ConfigContent.from(sample);

		assertThat(content.json()).isEqualTo("{\"addOns\":[\"windows\",\"balcony\"],\"code\":\"cleaning.deep\",\"hours\":2.50}");
		assertThat(content.read(Sample.class)).isEqualTo(sample);
	}

	@Test
	void contentMustBeOneJsonObject() {
		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> ConfigContent.parse("[1, 2]"))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("content must be a JSON object"));
		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> ConfigContent.parse("{"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"a\": 1} {\"b\": 2}"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"a\": 1, \"a\": 2}"));
	}

	@Test
	void controlCharactersAreEscapedByFixedRules() {
		ConfigContent content = ConfigContent.parse("{\"a\": \"tab\\tbell\\u0007quote\\\"slash\\/\"}");

		assertThat(content.json()).isEqualTo("{\"a\":\"tab\\tbell\\u0007quote\\\"slash/\"}");
	}

	@Test
	void floatingPointValuesAreRefused() {
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.from(new Floating("rate", 0.1)))
			.satisfies(ex -> assertThat(ex.problems().get(0)).contains("floating-point"));
	}

	@Test
	void hugeOrOverlyPreciseNumbersAreRefused() {
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"n\": 1e999999999}"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"n\": 1e-999999999}"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"n\": 1" + "0".repeat(30) + "}"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> ConfigContent.parse("{\"n\": 0." + "1".repeat(19) + "}"));
		assertThat(ConfigContent.parse("{\"n\": " + "9".repeat(30) + "." + "1".repeat(18) + "}").json())
			.isEqualTo("{\"n\":" + "9".repeat(30) + "." + "1".repeat(18) + "}");
	}

	@Test
	void storedContentKeepsItsTextAndHash() {
		String stored = "{\"b\":1,\"a\":2}";

		assertThat(ConfigContent.ofStored(stored).json()).isEqualTo(stored);
		assertThat(ConfigContent.ofStored(stored).hash()).isNotEqualTo(ConfigContent.parse(stored).hash());
	}

	record Floating(String name, double value) {

	}

	record Sample(String code, BigDecimal hours, List<String> addOns) {

	}

}
