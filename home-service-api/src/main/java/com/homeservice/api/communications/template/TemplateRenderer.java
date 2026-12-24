package com.homeservice.api.communications.template;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.ibm.icu.text.MessageFormat;
import com.ibm.icu.util.ULocale;

import com.homeservice.api.communications.TemplateArgument;

/**
 * Renders template text: ICU MessageFormat with named arguments, the syntax {@code packages/i18n}
 * uses ({@code {name}}, {@code {count, plural, one {# visit} other {# visits}}},
 * {@code {kind, select, ...}}), with the language's plural rules from ICU (Amharic included).
 * <p>
 * Dates and times are turned into text first, by {@link TemplateValueFormatter}, so that Ethiopian
 * dates and local time come from {@code shared.calendar} and not from ICU's own calendars.
 * <p>
 * Stateless and thread-safe: a {@link MessageFormat} is created per call.
 */
public final class TemplateRenderer {

	private TemplateRenderer() {
	}

	/**
	 * Checks that a pattern is valid ICU MessageFormat.
	 *
	 * @return the names of its top-level arguments
	 * @throws IllegalArgumentException if it does not parse
	 */
	public static Set<String> argumentNames(String pattern) {
		return new TreeSet<>(new MessageFormat(pattern, ULocale.ROOT).getArgumentNames());
	}

	/**
	 * Renders a pattern in a language.
	 *
	 * @param pattern ICU MessageFormat text
	 * @param languageCode BCP 47 tag, for number formatting and plural rules
	 * @param arguments the values, by name; extra values are ignored
	 * @param display how dates and times are shown
	 * @return the text
	 * @throws MissingArgumentsException if the pattern uses an argument that has no value
	 * @throws IllegalArgumentException if the pattern does not parse, or a value does not suit its
	 *     placeholder (for example text in a {@code plural})
	 */
	public static String render(String pattern, String languageCode, Map<String, TemplateArgument> arguments,
			CalendarDisplay display) {
		ULocale locale = ULocale.forLanguageTag(languageCode);
		MessageFormat format = new MessageFormat(pattern, locale);
		Set<String> missing = new TreeSet<>(format.getArgumentNames());
		missing.removeAll(arguments.keySet());
		if (!missing.isEmpty()) {
			throw new MissingArgumentsException(missing);
		}
		Map<String, Object> values = new HashMap<>();
		arguments.forEach((name, argument) -> values.put(name, TemplateValueFormatter.value(argument, locale, display)));
		return format.format(values);
	}

	/** A pattern uses arguments the caller gave no value for. */
	public static final class MissingArgumentsException extends IllegalArgumentException {

		private final Set<String> missing;

		MissingArgumentsException(Set<String> missing) {
			super("No value for " + missing);
			this.missing = Set.copyOf(missing);
		}

		public Set<String> missing() {
			return missing;
		}

	}

}
