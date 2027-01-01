/**
 * <b>Reviews, support and safety</b> module.
 * <p>
 * Ratings, complaints, incidents, SOS, safeguarding cases and disputes (Design §15.2, §12). Its
 * safeguarding part (support.yaml; Plan P1.S1) is published here:
 * <ul>
 * <li>{@link com.homeservice.api.support.SafeguardingRequirements}: the market's seeded requirement
 * sets per risk tier and service;</li>
 * <li>{@link com.homeservice.api.support.SafeguardingClearances}: whether a provider meets them for a
 * service and a household, computed from stored data on every call; the assignment module asks it
 * through its {@code SafeguardingClearanceSource} SPI, which this module implements;</li>
 * <li>{@link com.homeservice.api.support.MeetAndGreetService}: meet-and-greet records and the
 * safeguarding officer's decisions;</li>
 * <li>{@link com.homeservice.api.support.SensitiveDetailsAccessLogService}: the access log of
 * sensitive household details, which this module writes for every module through the shared
 * {@code SensitiveDetailsAccessRecorder} SPI.</li>
 * </ul>
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Reviews, support and safety")
@NullMarked
package com.homeservice.api.support;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
