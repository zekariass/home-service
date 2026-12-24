package com.homeservice.api.catalogue.forms;

/**
 * Why an answer was rejected. Clients translate the code into their own message; the codes and
 * the order in which they are checked are shared with the TypeScript validator
 * ({@code contracts/test-vectors/forms.json}, {@code errorCodes}).
 */
public enum AnswerErrorCode {

	/** The answers are not a JSON object. */
	NOT_AN_OBJECT,

	/**
	 * The answers have more keys than the form has questions, so at least one is unknown. This is
	 * the only error then: a technical bound that keeps errors and messages small, whatever the
	 * client sends.
	 */
	TOO_MANY_ANSWERS,

	/** A question hidden by its condition was answered. */
	HIDDEN,

	/** A shown, required question was not answered. */
	REQUIRED,

	/** The answer is not of the question's type. */
	WRONG_TYPE,

	/** A choice is not one of the question's option codes. */
	UNKNOWN_OPTION,

	/** A multiple choice selects the same option twice. */
	DUPLICATE_OPTION,

	/** A multiple choice selects fewer options than its minimum. */
	TOO_FEW_SELECTED,

	/** A multiple choice selects more options than its maximum. */
	TOO_MANY_SELECTED,

	/** A number, date or time is below the question's minimum. */
	BELOW_MINIMUM,

	/** A number, date or time is above the question's maximum. */
	ABOVE_MAXIMUM,

	/** A number has a fractional part. */
	NOT_AN_INTEGER,

	/**
	 * A text contains a control character other than tab, line feed and carriage return, or an
	 * unpaired UTF-16 surrogate. PostgreSQL {@code jsonb} cannot store U+0000 or an unpaired
	 * surrogate; the other control characters could be stored as escapes, but have no place in an
	 * answer.
	 */
	INVALID_TEXT,

	/** A text is shorter than the question's minimum length. */
	TOO_SHORT,

	/** A text is longer than the question's maximum length. */
	TOO_LONG,

	/** A date is not {@code YYYY-MM-DD} naming a real date. */
	INVALID_DATE,

	/** A time is not {@code HH:mm} from 00:00 to 23:59. */
	INVALID_TIME,

	/** An answer whose key is not a question of the form. */
	UNKNOWN_QUESTION;

	/** The code as shared with clients, for example {@code too_few_selected}. */
	public String code() {
		return name().toLowerCase(java.util.Locale.ROOT);
	}

}
