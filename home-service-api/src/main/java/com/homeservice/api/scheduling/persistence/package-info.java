/**
 * Internal: the scheduling module's JPA entities and Spring Data repositories (agreements, their
 * schedules, occurrences and change requests). Only the scheduling module uses them; other
 * modules go through {@link com.homeservice.api.scheduling.agreement.AgreementService} and
 * {@link com.homeservice.api.scheduling.agreement.ChangeRequestService}.
 * <p>
 * Every entity is market-scoped, and refers to its agreement, schedule or occurrence by ID; the
 * composite foreign keys keep those in the same agreement and market. Local dates and times are
 * mapped with the driver's {@code java.time} binding ({@code @JdbcType(LocalDate...JdbcType)}),
 * so they do not depend on the JVM's default time zone.
 */
@NullMarked
package com.homeservice.api.scheduling.persistence;

import org.jspecify.annotations.NullMarked;
