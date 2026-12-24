package com.homeservice.api.catalogue.forms;

import java.util.Arrays;
import java.util.Optional;

/**
 * A rendering hint of the presentation layer. It never changes validation; each question type
 * allows some of them ({@link QuestionType#widgets()}).
 */
public enum Widget {

	RADIO("radio"), DROPDOWN("dropdown"), CHIPS("chips"), CHECKBOXES("checkboxes"), STEPPER("stepper"),
	INPUT("input"), SWITCH("switch"), TEXTAREA("textarea"), DATE_PICKER("date_picker"), TIME_PICKER("time_picker");

	private final String code;

	Widget(String code) {
		this.code = code;
	}

	/** The widget as written in a definition, for example {@code date_picker}. */
	public String code() {
		return code;
	}

	public static Optional<Widget> fromCode(String code) {
		return Arrays.stream(values()).filter(widget -> widget.code.equals(code)).findFirst();
	}

}
