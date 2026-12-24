package com.homeservice.api.shared.persistence;

/**
 * Marks an exception that means another transaction changed the same record first, like an
 * optimistic-locking failure: the change was made against a state that is no longer current, and
 * the caller can reload the record and try again.
 * <p>
 * The API answers an exception carrying this marker (on itself or on one of its causes) with the
 * same 409 problem as an optimistic-locking failure, type
 * {@code urn:home-service:problem:concurrent-change}, unless the exception declares its own status
 * with {@code @ResponseStatus}. Use it only for such races, never for a business conflict that a
 * retry cannot resolve, nor for a caller's bug; those get their own exception and status.
 * <p>
 * The message of such an exception is logged with the 409 answer, so it must be safe to log: IDs,
 * record types and statuses, never personal data or submitted values.
 */
public interface ConcurrentChangeConflict {

}
