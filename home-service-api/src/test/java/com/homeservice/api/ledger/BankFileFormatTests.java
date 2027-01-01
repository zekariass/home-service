package com.homeservice.api.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The illustrative bank file and result format (ledger.yaml THE BANK FILE; P1.F2-C Q5). */
class BankFileFormatTests {

	@Test
	void writesOneHeaderAndOneLinePerItemWithCrlfAndQuoting() {
		String file = BankFileFormat.write("PB-AAAA-BBBB", List.of(
				new BankFileFormat.Line("PO-CCCC-DDDD", "Example Provider, Fake", "000000000000", "example-bank",
						"530.00", "ETB"),
				new BankFileFormat.Line("PO-EEEE-FFFF", "Say \"Fake\"", "111111111111", null, "12.50", "ETB")));

		assertThat(file).isEqualTo(BankFileFormat.FILE_HEADER + "\r\n"
				+ "PB-AAAA-BBBB,PO-CCCC-DDDD,\"Example Provider, Fake\",000000000000,example-bank,530.00,ETB\r\n"
				+ "PB-AAAA-BBBB,PO-EEEE-FFFF,\"Say \"\"Fake\"\"\",111111111111,,12.50,ETB\r\n");
	}

	@ParameterizedTest
	@ValueSource(strings = { "=HYPERLINK(\"x\")", "+1", "-1", "@SUM(A1)", "\tTab", "\rReturn" })
	void refusesACellThatWouldStartASpreadsheetFormula(String name) {
		assertThat(BankFileFormat.startsFormula(name)).isTrue();
		assertThatIllegalStateException().isThrownBy(() -> BankFileFormat.write("PB-AAAA-BBBB",
				List.of(new BankFileFormat.Line("PO-CCCC-DDDD", name, "000000000000", null, "1.00", "ETB"))));
	}

	@Test
	void aPlainNameIsNoFormula() {
		assertThat(BankFileFormat.startsFormula("Example Provider")).isFalse();
		assertThat(BankFileFormat.startsFormula("")).isFalse();
	}

	@Test
	void parsesPaidAndFailedLinesAndSkipsBlankLines() {
		List<BankFileFormat.Result> results = BankFileFormat.parseResults(BankFileFormat.RESULT_HEADER + "\n"
				+ "PO-CCCC-DDDD,PAID,BANK-REF-1,\r\n\nPO-EEEE-FFFF,FAILED,,DESTINATION_INVALID\n");

		assertThat(results).containsExactly(
				new BankFileFormat.Result("PO-CCCC-DDDD", PayoutItemStatus.PAID, "BANK-REF-1", null),
				new BankFileFormat.Result("PO-EEEE-FFFF", PayoutItemStatus.FAILED, null,
						PayoutFailureCode.DESTINATION_INVALID));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "reference,outcome\nPO-CCCC-DDDD,PAID",
			"reference,outcome,bank_reference,failure_code\nPO-CCCC-DDDD,RETURNED,,",
			"reference,outcome,bank_reference,failure_code\nPO-CCCC-DDDD,PAID,,OTHER",
			"reference,outcome,bank_reference,failure_code\nPO-CCCC-DDDD,PAID",
			"reference,outcome,bank_reference,failure_code\n\"PO-CCCC-DDDD,PAID,," })
	void refusesAFileNotInTheResultFormat(String content) {
		assertThatThrownBy(() -> BankFileFormat.parseResults(content))
			.isInstanceOfSatisfying(PayoutInvalidInputException.class, ex -> assertThat(ex.errors())
				.containsExactly(new PayoutInvalidInputException.Error("/content",
						PayoutInvalidInputException.UNREADABLE_FILE)));
	}

	@Test
	void refusesAFailedLineWithoutAKnownFailureCode() {
		assertThatThrownBy(() -> BankFileFormat.parseResults(BankFileFormat.RESULT_HEADER + "\n"
				+ "PO-CCCC-DDDD,FAILED,,INSUFFICIENT_FUNDS\n"))
			.isInstanceOfSatisfying(PayoutInvalidInputException.class, ex -> assertThat(ex.errors())
				.containsExactly(new PayoutInvalidInputException.Error("/content",
						PayoutInvalidInputException.UNKNOWN_FAILURE_CODE)));
	}

	@Test
	void hashesTheUtf8BytesInLowerCaseHex() {
		assertThat(BankFileFormat.sha256("abc"))
			.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

}
