package com.homeservice.api.catalogue.forms;

import java.util.Arrays;
import java.util.Optional;

/**
 * How sensitive a question's answer is. The meanings are those of the shared file
 * classifications ({@code shared.storage.FileClassification}); the module that stores answers
 * (booking, for requests) applies them when it shows or keeps them.
 */
public enum Sensitivity {

	/** Ordinary answers, for example the number of bedrooms. The default. */
	NORMAL("normal"),

	/** Personal details, for example access instructions or a gate code. */
	SENSITIVE("sensitive"),

	/**
	 * Details about a child or an elderly person (Design §5.5, §12.4): shown only to the assigned
	 * provider and authorised staff, and kept as briefly as possible.
	 */
	CHILD_OR_ELDERLY("child_or_elderly");

	private final String code;

	Sensitivity(String code) {
		this.code = code;
	}

	/** The sensitivity as written in a definition, for example {@code child_or_elderly}. */
	public String code() {
		return code;
	}

	public static Optional<Sensitivity> fromCode(String code) {
		return Arrays.stream(values()).filter(sensitivity -> sensitivity.code.equals(code)).findFirst();
	}

}
