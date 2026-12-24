package com.homeservice.api.markets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The market has no version of the document in effect, or not in the requested language. The API
 * answers 404.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND,
		reason = "The market has no version of this document in effect in this language.")
public class LegalDocumentNotFoundException extends RuntimeException {

	public LegalDocumentNotFoundException(String type, String languageCode) {
		super("No " + type + " in effect in " + languageCode);
	}

}
