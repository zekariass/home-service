package com.homeservice.api.communications;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A customer tried to turn off a channel that cannot be turned off: the in-app inbox, which receives
 * every notification (Design §11). The API answers 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "This channel cannot be turned off.")
public class ChannelOptOutNotAllowedException extends RuntimeException {

	public ChannelOptOutNotAllowedException(NotificationChannel channel) {
		super("Channel " + channel + " cannot be turned off");
	}

}
