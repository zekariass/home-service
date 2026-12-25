package com.homeservice.api.booking;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;

/** {@link BookingFixtures} for the booking tests in other packages (the web contract test). */
public final class BookingTestAccess {

	/** Answers to the illustrative house-cleaning form (fake). */
	public static final String ANSWERS = BookingFixtures.ANSWERS;

	/** {@link #ANSWERS} with the answer the safeguarded service protects (fake). */
	public static final String ANSWERS_WITH_HOUSEHOLD = BookingFixtures.ANSWERS_WITH_HOUSEHOLD;

	/** The {@code child_or_elderly} question of the safeguarded service. */
	public static final String PROTECTED_QUESTION = BookingFixtures.PROTECTED_QUESTION;

	/** The audit action of staff shown protected answers. */
	public static final String SAFEGUARDING_VIEWED = Safeguarding.VIEWED_ACTION;

	private BookingTestAccess() {
	}

	/** A fake address in Bole, Addis Ababa. */
	public static Map<String, String> address() {
		return BookingFixtures.address();
	}

	/** Publishes a priced test service in Ethiopia (see {@link BookingFixtures#publishService}). */
	public static Service publishService(ApplicationContext context) {
		return new Service(fixtures(context).publishService());
	}

	/** Publishes the safeguarded test service (see {@link BookingFixtures#publishSafeguardedService}). */
	public static Service publishSafeguardedService(ApplicationContext context) {
		return new Service(fixtures(context).publishSafeguardedService());
	}

	private static BookingFixtures fixtures(ApplicationContext context) {
		return new BookingFixtures(context.getBean(CatalogueAdministration.class), context.getBean(ServiceForms.class),
				context.getBean(PricingAdministration.class), context.getBean(RequestService.class),
				context.getBean(OfferService.class), context.getBean(JdbcClient.class), context.getBean(Clock.class));
	}

	/** A published test service. */
	public static final class Service {

		private final BookingFixtures fixtures;

		private Service(BookingFixtures fixtures) {
			this.fixtures = fixtures;
		}

		public String code() {
			return this.fixtures.serviceCode;
		}

		public int agreementsOf(UUID offerId) {
			return this.fixtures.agreementsOf(offerId);
		}

		public void deleteCreated() {
			this.fixtures.deleteCreated();
		}

	}

}
