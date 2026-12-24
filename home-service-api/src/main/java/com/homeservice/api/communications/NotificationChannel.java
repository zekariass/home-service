package com.homeservice.api.communications;

/**
 * A channel a notification is delivered on (Design §11). WhatsApp Business and Telegram are added
 * with their adapters, behind feature flags; voice calls are made by operations and logged in the
 * contact panel, not sent from here.
 */
public enum NotificationChannel {

	/** SMS: OTP, critical notices, payment links, provider job offers. Costs money per message. */
	SMS,

	/** Push to the mobile apps: status updates, reminders, offers. */
	PUSH,

	/** Email: receipts, invoices, business accounts. */
	EMAIL,

	/**
	 * The in-app inbox: every notification, plus the history. Always available (Design §11), so a
	 * customer cannot opt out of it.
	 */
	IN_APP

}
