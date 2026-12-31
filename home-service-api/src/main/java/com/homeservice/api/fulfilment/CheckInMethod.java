package com.homeservice.api.fulfilment;

/**
 * How a visit was checked in (fulfilment.yaml CheckInMethod): the customer's 4-digit code, their QR
 * code, a GPS fix verified by operations, or recorded by staff after operations confirmed the arrival.
 */
public enum CheckInMethod {

	CODE, QR, GPS, OPERATIONS

}
