package com.homeservice.api.catalogue;

/** A commercial model a service allows (Design §4). Every service allows at least one. */
public enum ServiceModel {

	/** A single engagement with a defined scope and duration. */
	ONE_TIME_VISIT,

	/** A service cycle that generates individual visits. */
	RECURRING_PLAN,

	/** A dedicated provider working regular hours over a long period. */
	PLACEMENT

}
