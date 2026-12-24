package com.homeservice.api.communications;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A template cannot be published: its ICU MessageFormat text does not parse, an email template has
 * no subject, or its notification type is malformed. The API answers 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The template is not valid.")
public class InvalidNotificationTemplateException extends RuntimeException {

	public InvalidNotificationTemplateException(String message) {
		super(message);
	}

	public InvalidNotificationTemplateException(String message, Throwable cause) {
		super(message, cause);
	}

}
