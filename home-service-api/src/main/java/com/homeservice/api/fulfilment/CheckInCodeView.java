package com.homeservice.api.fulfilment;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * The check-in code and QR value for the recipient customer (fulfilment.yaml CustomerCheckInCode). A
 * secret: never log it ({@link #toString} leaves both out), never keep it.
 * @param validFrom the check-in window opens
 * @param validUntil the check-in window closes
 * @param lockedUntil while code and QR check-in are locked after too many wrong attempts
 * @param disabled whether the visit's total cap of wrong attempts was reached
 */
public record CheckInCodeView(String code, String qrValue, Instant validFrom, Instant validUntil,
		@Nullable Instant lockedUntil, boolean disabled) {

	@Override
	public String toString() {
		return "CheckInCodeView[code=<hidden>, qrValue=<hidden>, validFrom=" + this.validFrom + ", validUntil="
				+ this.validUntil + "]";
	}

}
