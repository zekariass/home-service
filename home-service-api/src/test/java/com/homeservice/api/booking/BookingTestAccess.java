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

	private BookingTestAccess() {
	}

	/** A fake address in Bole, Addis Ababa. */
	public static Map<String, String> address() {
		return BookingFixtures.address();
	}

	/** Publishes a priced test service in Ethiopia (see {@link BookingFixtures#publishService}). */
	public static Service publishService(ApplicationContext context) {
		BookingFixtures fixtures = new BookingFixtures(context.getBean(CatalogueAdministration.class),
				context.getBean(ServiceForms.class), context.getBean(PricingAdministration.class),
				context.getBean(RequestService.class), context.getBean(OfferService.class),
				context.getBean(JdbcClient.class), context.getBean(Clock.class));
		return new Service(fixtures.publishService());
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
