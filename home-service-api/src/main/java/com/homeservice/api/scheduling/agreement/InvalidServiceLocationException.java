package com.homeservice.api.scheduling.agreement;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.markets.AddressViolation;

/**
 * The service location passed to {@link AgreementService#createFromAcceptedOffer} cannot be the
 * agreement's snapshot: the address does not fit the current market's address schema, it has no
 * map pin, the coverage zone does not cover the pin or is in another city than the address, or
 * the agreement's time zone is not that city's. The booking module checks the address when
 * the request is made (P1.A1), so this means the request's address and the offer disagree with
 * the market's configuration. The API answers 422. The message names fields and problems only,
 * never a value (personal data).
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The service location is not valid.")
public class InvalidServiceLocationException extends IllegalArgumentException {

	/** Why the service location was refused. */
	public enum Reason {

		/** The address does not fit the market's address schema; see {@link #violations()}. */
		ADDRESS_DOES_NOT_FIT_SCHEMA,

		/** The market's address schema has no map-pin field, or the address has no value for it. */
		NO_MAP_PIN,

		/**
		 * The coverage zone is not one of the current market's active zones that cover the pin.
		 * <p>
		 * OPEN-QUESTION (P1.SL, Q3): whether an agreement may be made for a zone that was
		 * deactivated after the offer was sent, or for an address no active zone covers, is not
		 * settled (Design §13.1 and §13.4 say only that zones are configured per market). Placeholder:
		 * refused, since the zone is what assignment searches and offers by.
		 */
		ZONE_DOES_NOT_COVER_PIN,

		/**
		 * The coverage zone belongs to another city than the address's city field (the market's
		 * {@code CITY} field). Booking resolves both from the same request, so they must agree.
		 */
		ZONE_NOT_IN_CITY,

		/** The zone's city is not one of the current market's active cities, so its time zone is unknown. */
		CITY_NOT_ACTIVE,

		/**
		 * The agreement's {@link NewAgreement#serviceTimeZone()} is not the time zone of the city the
		 * service is in (markets {@code CityView.timeZone}). The occurrences' instants are worked out
		 * in that zone, so a wrong one would put every visit at the wrong time.
		 */
		TIME_ZONE_NOT_CITYS

	}

	private final Reason reason;

	private final List<AddressViolation> violations;

	InvalidServiceLocationException(Reason reason, List<AddressViolation> violations) {
		super("The service location is not valid: " + reason + (violations.isEmpty() ? ""
				: violations.stream()
					.map(violation -> violation.fieldKey() + " " + violation.problem())
					.collect(Collectors.joining(", ", " (", ")"))));
		this.reason = reason;
		this.violations = List.copyOf(violations);
	}

	InvalidServiceLocationException(Reason reason) {
		this(reason, List.of());
	}

	public Reason reason() {
		return this.reason;
	}

	/** The address-schema violations, by field key; empty unless {@link Reason#ADDRESS_DOES_NOT_FIT_SCHEMA}. */
	public List<AddressViolation> violations() {
		return this.violations;
	}

}
