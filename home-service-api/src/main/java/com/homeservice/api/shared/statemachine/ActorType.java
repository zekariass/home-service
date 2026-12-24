package com.homeservice.api.shared.statemachine;

/**
 * Who caused a status change, as shown in every record's timeline (Design §8.5).
 */
public enum ActorType {

	/** A customer, through the website or the customer app. */
	CUSTOMER,

	/** A service provider, through the provider app. */
	PROVIDER,

	/** A staff member, through Admin. */
	STAFF,

	/** The platform itself, for example a timer or a scheduled job. */
	SYSTEM,

	/** A payment gateway or another external system, through a verified webhook or callback. */
	GATEWAY

}
