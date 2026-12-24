package com.homeservice.api.communications;

/** The kind of person a notification is for. */
public enum RecipientType {

	/** A customer. Customers choose their channels ({@link NotificationPreferenceService}). */
	CUSTOMER,

	/**
	 * A service provider. Providers have no channel preferences yet: a notice for a provider goes
	 * to every channel its notification type has a template for.
	 */
	PROVIDER

}
