/**
 * Ethiopian calendar and Ethiopian local-time display (Design §13.2, Appendix A "Local time
 * (Ethiopia)"). Published to every module as the {@code calendar} named interface.
 * <p>
 * Everything here is presentation: instants are stored in UTC with the IANA zone of the service
 * location (Design §15.5), and are converted to a {@link java.time.LocalDate} or
 * {@link java.time.LocalTime} in that zone before they reach these types.
 * <ul>
 * <li>{@link com.homeservice.api.shared.calendar.EthiopianDate} converts between Gregorian and
 * Ethiopian dates.</li>
 * <li>{@link com.homeservice.api.shared.calendar.EthiopianLocalTime} and
 * {@link com.homeservice.api.shared.calendar.EthiopianTimeFormatter} show a wall-clock time in the
 * Ethiopian local-time convention, whose 12-hour clock starts at 6:00 international time.</li>
 * </ul>
 * The same behaviour is pinned by the language-neutral test vectors in
 * {@code contracts/test-vectors/ethiopian-calendar.json}, which the TypeScript implementation must
 * also pass.
 */
@NamedInterface("calendar")
@NullMarked
package com.homeservice.api.shared.calendar;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
