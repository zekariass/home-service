package com.homeservice.api.communications.template;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.ibm.icu.text.MessageFormat;
import com.ibm.icu.text.MessagePattern;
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

	/** Argument types a template may not use: dates and times come formatted by the dispatcher. */
	private static final Set<String> REJECTED_SIMPLE_TYPES = Set.of("date", "time");

	/**
	 * Checks that a pattern is a valid template: ICU MessageFormat with named arguments only, and
	 * without {@code date}, {@code time} or {@code choice} arguments. Dates and times are passed as
	 * {@code TemplateArgument.date} and {@code time} and arrive as text, formatted through
	 * {@code shared.calendar} where the market shows the Ethiopian calendar; ICU's own date styles
	 * would bypass that. {@code choice} is deprecated in ICU in favour of {@code plural} and
	 * {@code select}.
	 *
	 * @return the names of every argument, including those nested inside {@code plural} and
	 *     {@code select} branches
	 * @throws IllegalArgumentException if it does not parse or uses an argument it may not
	 */
	public static Set<String> argumentNames(String pattern) {
		MessagePattern parsed = new MessagePattern(pattern);
		Set<String> names = new TreeSet<>();
		for (int i = 0; i < parsed.countParts(); i++) {
			MessagePattern.Part part = parsed.getPart(i);
			switch (part.getType()) {
				case ARG_NAME -> names.add(parsed.getSubstring(part));
				case ARG_NUMBER -> throw new IllegalArgumentException(
						"Templates use named arguments, not numbered ones: {" + parsed.getSubstring(part) + "}");
				case ARG_START -> {
					if (part.getArgType() == MessagePattern.ArgType.CHOICE) {
						throw new IllegalArgumentException("Templates do not use choice arguments; use plural or select");
					}
				}
				case ARG_TYPE -> {
					// ICU matches argument types case-insensitively ({d, Date, long} is a date).
					String type = parsed.getSubstring(part).toLowerCase(Locale.ROOT);
					if (REJECTED_SIMPLE_TYPES.contains(type)) {
						throw new IllegalArgumentException("Templates do not use " + type
								+ " arguments: pass a TemplateArgument.date or .time, which is formatted for the market");
					}
				}
				default -> {
					// Text, selectors and the like.
				}
			}
		}
		return names;
	}

	/**
	 * Renders a pattern in a language.
	 *
	 * @param pattern ICU MessageFormat text
	 * @param languageCode BCP 47 tag, for number formatting and plural rules
	 * @param arguments the values, by name; extra values are ignored
	 * @param display how dates and times are shown
	 * @return the text
	 * @throws MissingArgumentsException if the pattern uses an argument that has no value, also one
	 *     used only inside a {@code plural} or {@code select} branch
	 * @throws IllegalArgumentException if the pattern is not a valid template (see
	 *     {@link #argumentNames}), or a value does not suit its placeholder (for example text in a
	 *     {@code plural})
	 */
	public static String render(String pattern, String languageCode, Map<String, TemplateArgument> arguments,
			CalendarDisplay display) {
		ULocale locale = ULocale.forLanguageTag(languageCode);
		Set<String> missing = argumentNames(pattern);
		MessageFormat format = new MessageFormat(pattern, locale);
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
