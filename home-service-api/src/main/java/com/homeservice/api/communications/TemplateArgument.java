package com.homeservice.api.communications;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;

/**
 * A value for a template placeholder. Templates use ICU MessageFormat ({@code {visitDate}},
 * {@code {count, plural, one {# visit} other {# visits}}}), as {@code packages/i18n} does.
 * <p>
 * Dates and times are given as wall-clock values in the service location's time zone (convert the
 * stored UTC instant with the location's IANA zone first, AGENTS.md section 7). The module renders
 * them for the recipient's language and market: in Ethiopia the Ethiopian date with the Gregorian
 * date alongside, and the international time with the Ethiopian local time alongside (Design
 * §13.2), through {@code shared.calendar}.
 * <p>
 * Argument values are used to render the message and are not stored, but they end up in the text
 * that is sent: pass only what the message needs to say.
 */
public sealed interface TemplateArgument {

	/** Text, inserted as it is. */
	static TemplateArgument text(String value) {
		return new Text(value);
	}

	/** A number, formatted for the language and usable in {@code plural} and {@code select}. */
	static TemplateArgument number(BigDecimal value) {
		return new Number(value);
	}

	/** A whole number, formatted for the language and usable in {@code plural}. */
	static TemplateArgument number(long value) {
		return new Number(BigDecimal.valueOf(value));
	}

	/** A calendar date in the service location's time zone. */
	static TemplateArgument date(LocalDate value) {
		return new Date(value);
	}

	/** A wall-clock time in the service location's time zone. */
	static TemplateArgument time(LocalTime value) {
		return new Time(value);
	}

	/** Text. Its {@code toString} hides the value, which may be personal data. */
	record Text(String value) implements TemplateArgument {

		public Text {
			Objects.requireNonNull(value, "value");
		}

		@Override
		public String toString() {
			return "Text[redacted]";
		}

	}

	/** A number. Money amounts are formatted by the caller and passed as {@link Text}. */
	record Number(BigDecimal value) implements TemplateArgument {

		public Number {
			Objects.requireNonNull(value, "value");
		}

	}

	/** A date. */
	record Date(LocalDate value) implements TemplateArgument {

		public Date {
			Objects.requireNonNull(value, "value");
		}

	}

	/** A time of day. */
	record Time(LocalTime value) implements TemplateArgument {

		public Time {
			Objects.requireNonNull(value, "value");
		}

	}

}
