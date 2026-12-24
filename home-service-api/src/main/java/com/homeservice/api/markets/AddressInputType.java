package com.homeservice.api.markets;

/** How an address field is entered, and what its value is. */
public enum AddressInputType {

	/** The map pin, the primary input (Design §13.2). Value: {@code "latitude,longitude"} in decimal degrees. */
	LOCATION,

	/** A city of the market. Value: the city's ID. */
	CITY,

	/** A sub-city of the chosen city. Value: the sub-city's ID. */
	SUB_CITY,

	/** Free text of at most the field's maximum length. */
	TEXT

}
