/**
 * Internal to the booking module: the request, offer and offer-version entities, their Spring Data
 * repositories and the converters of their JSON columns. Other modules use the booking services in
 * the base package; the boundary test ({@code ModularityTests}) fails the build otherwise.
 * <p>
 * The JSON columns (answers, address, schedule, recipient, scope, policies) are personal data or
 * customer commercial terms: nothing here logs them.
 */
@NullMarked
package com.homeservice.api.booking.persistence;

import org.jspecify.annotations.NullMarked;
