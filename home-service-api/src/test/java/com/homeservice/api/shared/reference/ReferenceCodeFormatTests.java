package com.homeservice.api.shared.reference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReferenceCodeFormatTests {

	static final ReferenceCodeFormat REQUESTS = ReferenceCodeFormat.withPrefix("RQ");

	/** A known code: payload 0100000 plus its check character. */
	static final String PAYLOAD = "0100000";

	static final ReferenceCode KNOWN = new ReferenceCode(
			"RQ-0100-000" + CrockfordBase32.checkCharacter(PAYLOAD));

	@Test
	void generatedCodesHaveThePrefixTwoGroupsOfFourAndNoAmbiguousLetters() {
		Random random = new Random(42);
		for (int i = 0; i < 10_000; i++) {
			ReferenceCode code = REQUESTS.generate(random);

			assertThat(code.value()).matches("RQ-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}");
			assertThat(code.value().substring(3)).doesNotContain("I", "L", "O", "U");
			assertThat(code.prefix()).isEqualTo("RQ");
		}
	}

	@Test
	void generatedCodesParseBackToThemselves() {
		Random random = new Random(7);
		for (int i = 0; i < 1_000; i++) {
			ReferenceCode code = REQUESTS.generate(random);

			assertThat(REQUESTS.parse(code.value())).contains(code);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "rq-0100-000?", "RQ 0100 000?", "RQ0100000?", "0100-000?", "0100000?", "rq-o1oo-ooo?",
			"RQ-OIOO-OOO?", "RQ-0L00-000?", "  rq 01 00 00 0? " })
	void parsingAcceptsWhatAPersonMightType(String typed) {
		String input = typed.replace('?', Character.toLowerCase(KNOWN.value().charAt(KNOWN.value().length() - 1)));

		assertThat(REQUESTS.parse(input)).contains(KNOWN);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "RQ", "RQ-0100-00", "RQ-0100-00000", "XY-0100-000?", "RQ-U100-000?", "RQ-0100-000#" })
	void parsingRejectsWhatIsNotACodeOfThisFormat(String typed) {
		String input = typed.replace("?", KNOWN.value().substring(KNOWN.value().length() - 1));

		assertThat(REQUESTS.parse(input)).isEmpty();
	}

	@Test
	void everySingleWrongCharacterIsDetected() {
		List<String> bodies = randomBodies(200);
		for (String body : bodies) {
			for (int position = 0; position < body.length(); position++) {
				for (char replacement : CrockfordBase32.ALPHABET.toCharArray()) {
					if (replacement != body.charAt(position)) {
						String misheard = body.substring(0, position) + replacement + body.substring(position + 1);
						assertThat(REQUESTS.parse(misheard)).as("%s misheard as %s", body, misheard).isEmpty();
					}
				}
			}
		}
	}

	/**
	 * Luhn mod 32 detects every swap of two neighbouring characters except swapping 0 and Z (the
	 * equivalent of Luhn mod 10 missing 09 and 90).
	 */
	@Test
	void everySwapOfNeighboursIsDetectedExceptZeroAndZ() {
		for (String body : randomBodies(2_000)) {
			for (int position = 0; position < body.length() - 1; position++) {
				char first = body.charAt(position);
				char second = body.charAt(position + 1);
				if (first == second || (Math.min(first, second) == '0' && Math.max(first, second) == 'Z')) {
					continue;
				}
				String swapped = body.substring(0, position) + second + first + body.substring(position + 2);
				assertThat(REQUESTS.parse(swapped)).as("%s swapped to %s", body, swapped).isEmpty();
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "R", "ABCDE", "R1", "rq", "R-Q" })
	void thePrefixIsTwoToFourUpperCaseLetters(String prefix) {
		assertThatIllegalArgumentException().isThrownBy(() -> ReferenceCodeFormat.withPrefix(prefix));
	}

	@Test
	void aCodeMustBeCanonicalWithAValidCheckCharacter() {
		String value = KNOWN.value();
		char wrongCheck = (value.charAt(value.length() - 1) == '0') ? '1' : '0';

		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ReferenceCode(value.substring(0, value.length() - 1) + wrongCheck));
		assertThatIllegalArgumentException().isThrownBy(() -> new ReferenceCode(value.toLowerCase()));
		assertThatIllegalArgumentException().isThrownBy(() -> new ReferenceCode(value.replace("-", "")));
	}

	private static List<String> randomBodies(int count) {
		Random random = new Random(2026);
		List<String> bodies = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			bodies.add(REQUESTS.generate(random).value().substring(3).replace("-", ""));
		}
		return bodies;
	}

}
