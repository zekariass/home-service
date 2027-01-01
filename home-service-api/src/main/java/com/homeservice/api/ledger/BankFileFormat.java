package com.homeservice.api.ledger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * The bank file format and its result format (ledger.yaml, THE BANK FILE). There is one,
 * {@code illustrative-csv}: UTF-8, comma separated, RFC 4180 quoting, one header row.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q5) each bank sets its own format, and none is chosen. A
 * market's real formats become more formats here (code, because each is a parser), chosen per
 * channel by the ledger's {@code bankFileFormat} setting.
 * <p>
 * <b>Formula injection.</b> A spreadsheet opening the file must never run a cell as a formula, so no
 * cell written may start with {@code =}, {@code +}, {@code -}, {@code @}, a tab or a carriage return.
 * The inputs are checked when they are stored (the account name and number, ledger.yaml ACCOUNT
 * NUMBERS ARE SENSITIVE); {@link #write} checks every cell again and refuses the file otherwise.
 */
final class BankFileFormat {

	/** The code of the one format there is (ILLUSTRATIVE, Q5). */
	static final String ILLUSTRATIVE_CSV = "illustrative-csv";

	static final String FILE_HEADER = "batch_reference,reference,account_name,account_number,institution_code,amount,currency";

	static final String RESULT_HEADER = "reference,outcome,bank_reference,failure_code";

	/** The longest bank reference kept (AdminPayoutItem {@code channelReference}). */
	static final int MAX_BANK_REFERENCE = 100;

	private BankFileFormat() {
	}

	/** One item of the bank file: the item's reference, its destination and its amount. */
	record Line(String reference, String accountName, String accountNumber, @Nullable String institutionCode,
			String amount, String currency) {

		/** Never the account name or number. */
		@Override
		public String toString() {
			return "BankFileFormat.Line[reference=" + this.reference + "]";
		}

	}

	/** One line of the bank's result. */
	record Result(String reference, PayoutItemStatus outcome, @Nullable String bankReference,
			@Nullable PayoutFailureCode failureCode) {

	}

	/**
	 * The bank file of a batch, CRLF line ends as RFC 4180 has them.
	 * @throws IllegalStateException if a cell would start a spreadsheet formula (the stored inputs are
	 * checked, so this means a check was bypassed)
	 */
	static String write(String batchReference, List<Line> lines) {
		StringBuilder file = new StringBuilder(FILE_HEADER).append("\r\n");
		for (Line line : lines) {
			file.append(String.join(",", cell(batchReference), cell(line.reference()), cell(line.accountName()),
					cell(line.accountNumber()), cell(Objects.requireNonNullElse(line.institutionCode(), "")),
					cell(line.amount()), cell(line.currency())))
				.append("\r\n");
		}
		return file.toString();
	}

	/**
	 * Whether a value would start a spreadsheet formula: it starts with {@code =}, {@code +},
	 * {@code -}, {@code @}, a tab or a carriage return.
	 */
	static boolean startsFormula(String value) {
		return !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0;
	}

	private static String cell(String value) {
		if (startsFormula(value)) {
			throw new IllegalStateException("A bank file cell would start a spreadsheet formula");
		}
		if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
			return "\"" + value.replace("\"", "\"\"") + "\"";
		}
		return value;
	}

	/**
	 * Reads the bank's result file: the header row, then one line per item. Blank lines are skipped.
	 * @throws PayoutInvalidInputException {@code /content} {@code unreadable_file} if it is not in the
	 * result format, or {@code unknown_failure_code} for a FAILED line without a known code
	 */
	static List<Result> parseResults(String content) {
		List<List<String>> rows = rows(content);
		if (rows.isEmpty() || !String.join(",", rows.getFirst()).equals(RESULT_HEADER)) {
			throw unreadable();
		}
		List<Result> results = new ArrayList<>();
		List<PayoutInvalidInputException.Error> errors = new ArrayList<>();
		for (List<String> row : rows.subList(1, rows.size())) {
			if (row.size() == 1 && row.getFirst().isBlank()) {
				continue;
			}
			if (row.size() != 4 || row.get(0).isBlank() || row.get(2).length() > MAX_BANK_REFERENCE) {
				throw unreadable();
			}
			String bankReference = row.get(2).isBlank() ? null : row.get(2).strip();
			String code = row.get(3).strip();
			switch (row.get(1).strip()) {
				case "PAID" -> {
					if (!code.isEmpty()) {
						throw unreadable();
					}
					results.add(new Result(row.get(0).strip(), PayoutItemStatus.PAID, bankReference, null));
				}
				case "FAILED" -> {
					PayoutFailureCode failureCode = failureCode(code);
					if (failureCode == null) {
						errors.add(new PayoutInvalidInputException.Error("/content",
								PayoutInvalidInputException.UNKNOWN_FAILURE_CODE));
						continue;
					}
					results.add(new Result(row.get(0).strip(), PayoutItemStatus.FAILED, bankReference, failureCode));
				}
				default -> throw unreadable();
			}
		}
		if (!errors.isEmpty()) {
			throw new PayoutInvalidInputException(errors);
		}
		return results;
	}

	/** The SHA-256 of the text's UTF-8 bytes, in lower-case hex: what the audit log keeps of a file. */
	static String sha256(String content) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static @Nullable PayoutFailureCode failureCode(String code) {
		for (PayoutFailureCode known : PayoutFailureCode.values()) {
			if (known.name().equals(code)) {
				return known;
			}
		}
		return null;
	}

	private static PayoutInvalidInputException unreadable() {
		return new PayoutInvalidInputException("/content", PayoutInvalidInputException.UNREADABLE_FILE);
	}

	/**
	 * The file's rows and cells, RFC 4180: a quoted cell may hold commas, doubled quotes and line
	 * ends; a line ends with CRLF or LF.
	 * @throws PayoutInvalidInputException {@code unreadable_file} for an unterminated quote
	 */
	private static List<List<String>> rows(String content) {
		List<List<String>> rows = new ArrayList<>();
		List<String> row = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		boolean any = false;
		for (int i = 0; i < content.length(); i++) {
			char c = content.charAt(i);
			any = true;
			if (quoted) {
				if (c == '"') {
					if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
						cell.append('"');
						i++;
					}
					else {
						quoted = false;
					}
				}
				else {
					cell.append(c);
				}
			}
			else if (c == '"' && cell.isEmpty()) {
				quoted = true;
			}
			else if (c == ',') {
				row.add(cell.toString());
				cell.setLength(0);
			}
			else if (c == '\n' || c == '\r') {
				if (c == '\r' && i + 1 < content.length() && content.charAt(i + 1) == '\n') {
					i++;
				}
				row.add(cell.toString());
				rows.add(row);
				row = new ArrayList<>();
				cell.setLength(0);
				any = false;
			}
			else {
				cell.append(c);
			}
		}
		if (quoted) {
			throw unreadable();
		}
		if (any) {
			row.add(cell.toString());
			rows.add(row);
		}
		return rows;
	}

}
