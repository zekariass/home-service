package com.homeservice.api.catalogue.forms;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** The fixed set of question types of the form definition format. */
public enum QuestionType {

	/** One option code, a string. */
	SINGLE_CHOICE("single_choice", Set.of(Widget.RADIO, Widget.DROPDOWN, Widget.CHIPS)),

	/** An array of distinct option codes. */
	MULTI_CHOICE("multi_choice", Set.of(Widget.CHECKBOXES, Widget.CHIPS)),

	/** An integer, with a unit. */
	NUMBER("number", Set.of(Widget.STEPPER, Widget.INPUT)),

	/** {@code true} or {@code false}. */
	BOOLEAN("boolean", Set.of(Widget.SWITCH, Widget.RADIO)),

	/** Free text. Never a pricing dimension. */
	TEXT("text", Set.of(Widget.INPUT, Widget.TEXTAREA)),

	/** A calendar date, {@code YYYY-MM-DD}. Never a pricing dimension. */
	DATE("date", Set.of(Widget.DATE_PICKER)),

	/** A wall-clock time, {@code HH:mm}. Never a pricing dimension. */
	TIME("time", Set.of(Widget.TIME_PICKER));

	private final String code;

	private final Set<Widget> widgets;

	QuestionType(String code, Set<Widget> widgets) {
		this.code = code;
		this.widgets = widgets;
	}

	/** The type as written in a definition, for example {@code single_choice}. */
	public String code() {
		return code;
	}

	/** The widgets a client may be asked to use for this type. */
	public Set<Widget> widgets() {
		return widgets;
	}

	/** Whether the question has options. */
	public boolean isChoice() {
		return this == SINGLE_CHOICE || this == MULTI_CHOICE;
	}

	/** Whether an answer to this type can set a pricing dimension. */
	public boolean canSetDimension() {
		return this == SINGLE_CHOICE || this == MULTI_CHOICE || this == NUMBER || this == BOOLEAN;
	}

	/** Whether a condition can refer to a question of this type. */
	public boolean canBeConditionedOn() {
		return canSetDimension();
	}

	public static Optional<QuestionType> fromCode(String code) {
		return Arrays.stream(values()).filter(type -> type.code.equals(code)).findFirst();
	}

}
