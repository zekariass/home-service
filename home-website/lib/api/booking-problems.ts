/*
 * The booking module's problem types (booking.yaml BookingConflict and BookingUnavailable). Apart
 * from lib/api/booking.ts, which is server-only, so the forms' result mapping can use them too.
 */
export const BOOKING_PROBLEMS = {
  stateConflict: "urn:home-service:problem:booking-state-conflict",
  unavailable: "urn:home-service:problem:booking-unavailable",
} as const;
