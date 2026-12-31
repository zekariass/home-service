package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The lead's check-in (fulfilment.yaml MyCheckInInput): with the customer's code, their QR value or a
 * GPS fix. The code, the QR value and the fix are secrets or personal data: {@link #toString} leaves
 * them out, and nothing logs them.
 * @param secret the code (CODE) or the QR value (QR); null for GPS
 * @param fix the GPS fix (GPS only)
 * @param reason why GPS (GPS only)
 * @param presentHelperAssignmentIds the helpers present (Q17)
 * @param recordedAt the device's time of the check-in, a claim
 */
public record ProviderCheckIn(CheckInMethod method, @Nullable String secret, @Nullable GpsFix fix,
		@Nullable GpsFallbackReason reason, Set<UUID> presentHelperAssignmentIds, @Nullable Instant recordedAt) {

	public ProviderCheckIn {
		Objects.requireNonNull(method, "method");
		presentHelperAssignmentIds = Set.copyOf(presentHelperAssignmentIds);
		switch (method) {
			case CODE, QR -> {
				if (secret == null || fix != null || reason != null) {
					throw new IllegalArgumentException("A code or QR check-in has the value only");
				}
			}
			case GPS -> {
				if (secret != null || fix == null || reason == null) {
					throw new IllegalArgumentException("A GPS check-in has a fix and a reason");
				}
			}
			case OPERATIONS -> throw new IllegalArgumentException("Operations check-ins are recorded by staff");
		}
	}

	@Override
	public String toString() {
		return "ProviderCheckIn[method=" + this.method + ", helpers=" + this.presentHelperAssignmentIds.size() + "]";
	}

	/**
	 * A GPS fix from the provider's phone, WGS 84 decimal degrees (personal data).
	 * @param accuracyMeters the device's accuracy estimate
	 * @param fixedAt when the fix was taken, device time (a claim)
	 */
	public record GpsFix(double latitude, double longitude, double accuracyMeters, Instant fixedAt) {

		@Override
		public String toString() {
			return "GpsFix[<hidden>]";
		}

	}

}
