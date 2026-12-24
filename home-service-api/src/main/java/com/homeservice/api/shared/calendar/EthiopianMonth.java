package com.homeservice.api.shared.calendar;

import java.time.DateTimeException;

/**
 * The 13 months of the Ethiopian year: twelve of 30 days, then Pagume with 5 days, or 6 in a leap
 * year.
 * <p>
 * <b>Names.</b> Both names come from Unicode CLDR release 49.1, calendar type "ethiopic", format
 * context, wide width: {@code common/main/root.xml} for the English transliteration and
 * {@code common/main/am.xml} for Amharic in Ethiopic script. The constant names follow the CLDR
 * transliteration too, except {@link #PAGUME}, which uses the spelling of the implementation plan.
 * <p>
 * <b>needs-review</b> (AGENTS.md section 7): the Amharic names have not yet been confirmed by a
 * native speaker for use in home-service, and the English transliteration (CLDR writes "Ter" and
 * "Pagumen"; "Tir" and "Pagume" are also common) is an open question for the owner. Until message
 * files for the backend exist, these are the only copies of the names.
 */
public enum EthiopianMonth {

	/** Month 1. Its first day is the Ethiopian New Year (Enkutatash). */
	MESKEREM("Meskerem", "መስከረም"),
	/** Month 2. */
	TEKEMT("Tekemt", "ጥቅምት"),
	/** Month 3. */
	HEDAR("Hedar", "ኅዳር"),
	/** Month 4. */
	TAHSAS("Tahsas", "ታኅሣሥ"),
	/** Month 5. */
	TER("Ter", "ጥር"),
	/** Month 6. */
	YEKATIT("Yekatit", "የካቲት"),
	/** Month 7. */
	MEGABIT("Megabit", "መጋቢት"),
	/** Month 8. */
	MIAZIA("Miazia", "ሚያዝያ"),
	/** Month 9. */
	GENBOT("Genbot", "ግንቦት"),
	/** Month 10. */
	SENE("Sene", "ሰኔ"),
	/** Month 11. */
	HAMLE("Hamle", "ሐምሌ"),
	/** Month 12. */
	NEHASSE("Nehasse", "ነሐሴ"),
	/** Month 13: 5 days, or 6 in a leap year. */
	PAGUME("Pagumen", "ጳጉሜን");

	private static final EthiopianMonth[] VALUES = values();

	// OPEN-QUESTION (https://github.com/zekariass/home-service/issues/11): hardcoded user-facing names;
	// they move to the i18n message files once those exist (after P0.07).
	private final String englishName;

	private final String amharicName;

	EthiopianMonth(String englishName, String amharicName) {
		this.englishName = englishName;
		this.amharicName = amharicName;
	}

	/**
	 * Returns the month with the given number.
	 * @param month 1 (Meskerem) to 13 (Pagume)
	 * @return the month
	 * @throws DateTimeException if the number is not between 1 and 13
	 */
	public static EthiopianMonth of(int month) {
		if (month < 1 || month > VALUES.length) {
			throw new DateTimeException("Invalid Ethiopian month " + month + ": must be 1 to 13");
		}
		return VALUES[month - 1];
	}

	/** @return the month number, 1 (Meskerem) to 13 (Pagume) */
	public int number() {
		return ordinal() + 1;
	}

	/**
	 * Returns the number of days in this month.
	 * @param leapYear whether the Ethiopian year is a leap year
	 * @return 30, or for Pagume 5 (6 in a leap year)
	 */
	public int length(boolean leapYear) {
		if (this != PAGUME) {
			return 30;
		}
		return leapYear ? 6 : 5;
	}

	/** @return the English transliteration from CLDR, for example "Meskerem" */
	public String englishName() {
		return this.englishName;
	}

	/** @return the Amharic name in Ethiopic script from CLDR (needs-review) */
	public String amharicName() {
		return this.amharicName;
	}

}
