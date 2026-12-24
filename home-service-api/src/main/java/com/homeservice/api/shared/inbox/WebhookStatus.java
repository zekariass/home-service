package com.homeservice.api.shared.inbox;

/** The life of an inbox message. */
public enum WebhookStatus {

	/** Stored; waiting to be processed, or for its next attempt after a failure. */
	RECEIVED,

	/** The handler ran successfully. Final. */
	PROCESSED,

	/** The handler failed on every allowed attempt. Final; needs a person to look at it. */
	DEAD

}
