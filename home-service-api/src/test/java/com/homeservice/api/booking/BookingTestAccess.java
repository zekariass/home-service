package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.booking.persistence.RequestRepository;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.node.ObjectNode;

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

	/**
	 * A DRAFT an operator started for the customer by phone, stored directly in the current
	 * market: {@code createRequestOnBehalf} stays planned until a published customer-account check
	 * exists (P1.A1b). Complete means the illustrative answers, a fake Bole address and a visit ten
	 * days ahead, as {@link BookingFixtures#details()}.
	 */
	public static UUID staffStartedDraft(ApplicationContext context, String serviceCode, UUID customerId,
			UUID staffId, boolean complete) {
		return staffStartedDraft(context, serviceCode, customerId, staffId, complete ? ANSWERS : null);
	}

	/** As {@link #staffStartedDraft(ApplicationContext, String, UUID, UUID, boolean)}, with these answers. */
	public static UUID staffStartedDraft(ApplicationContext context, String serviceCode, UUID customerId,
			UUID staffId, @org.jspecify.annotations.Nullable String answers) {
		boolean complete = answers != null;
		RequestRepository repository = context.getBean(RequestRepository.class);
		ReferenceCodeGenerator references = context.getBean(ReferenceCodeGenerator.class);
		ServiceForms forms = context.getBean(ServiceForms.class);
		Clock clock = context.getBean(Clock.class);
		return Objects.requireNonNull(context.getBean(TransactionTemplate.class).execute(status -> {
			String reference = references
				.next(RequestService.REFERENCE_FORMAT, code -> repository.existsByReference(code.value()))
				.value();
			RequestEntity request = new RequestEntity(reference, customerId, staffId, RequestSource.PHONE,
					serviceCode);
			request.chooseModel(ServiceModel.ONE_TIME_VISIT);
			if (complete) {
				request.answer(1, forms.getPublishedForm(serviceCode, 1).versionId(),
						(ObjectNode) BookingFixtures.json(answers));
				request.locate(BookingFixtures.address());
				request.prefer(new ScheduleRule.OneTime(
						LocalDate.ofInstant(clock.instant(), BookingFixtures.BOLE_TIME).plusDays(10), LocalTime.of(9, 0),
						Duration.ofHours(4)));
			}
			repository.saveAndFlush(request);
			context.getBean(BookingWorkflow.class).requestCreated(request, Actor.staff(staffId.toString()),
					BookingRecords.STAFF_SOURCE);
			return request.id();
		}));
	}

	/** Publishes a priced test service whose form marks these questions {@code child_or_elderly}. */
	public static Service publishServiceProtecting(ApplicationContext context, String... questions) {
		return new Service(fixtures(context).publishService(BookingFixtures.formProtecting(questions)));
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

		/** Publishes another form version protecting these questions; returns its number. */
		public int publishFormVersion(String... protectedQuestions) {
			return this.fixtures.publishFormVersion(BookingFixtures.formProtecting(protectedQuestions));
		}

		public void deleteCreated() {
			this.fixtures.deleteCreated();
		}

	}

}
