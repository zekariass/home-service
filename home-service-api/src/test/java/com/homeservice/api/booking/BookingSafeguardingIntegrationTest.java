package com.homeservice.api.booking;

import static com.homeservice.api.booking.BookingFixtures.PROTECTED_QUESTION;
import static com.homeservice.api.booking.BookingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Answers about children or elderly people (Design §5.6, §14.4) through the published services:
 * staff without {@code booking.view-safeguarding-details} never see them, nor the price lines
 * calculated from them (Q21), and may not change them; staff with the permission see everything,
 * and the view is audited. The test service's {@code household_size} question is marked
 * {@code child_or_elderly} (illustrative).
 */
@IntegrationTest
class BookingSafeguardingIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

	@Autowired
	PricingAdministration pricing;

	@Autowired
	RequestService requests;

	@Autowired
	OfferService offers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	BookingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BookingFixtures(this.catalogue, this.forms, this.pricing, this.requests, this.offers,
				this.jdbc, this.clock).publishSafeguardedService();
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void staffWithoutThePermissionSeeNeitherTheProtectedAnswerNorThePriceLinesItDrives() {
		RequestView request = this.fixtures.requestUnderReview(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);

		OfferView offer = inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(), this.fixtures.draft()));

		OfferVersionView version = offer.version(1).orElseThrow();
		assertThat(version.form().answers().has(PROTECTED_QUESTION)).isFalse();
		assertThat(version.form().answers().has("bedrooms")).isTrue();
		assertThat(version.form().withheldQuestions()).containsExactly(PROTECTED_QUESTION);
		// The price does not come from the protected answer (pricing refuses a price book that
		// reads it), so its lines are shown; the Q21 shape of withheld lines is tested with the
		// response mapping (BookingContractIntegrationTest).
		assertThat(version.priceLinesWithheld()).isFalse();
		assertThat(version.price().quote().total().amount()).isEqualByComparingTo("1110.00");

		RequestView forStaff = inEthiopia(() -> this.requests.getForStaff(this.fixtures.staff, request.id()));
		assertThat(forStaff.form().answers().has(PROTECTED_QUESTION)).isFalse();
		assertThat(forStaff.form().withheldQuestions()).containsExactly(PROTECTED_QUESTION);
		assertThat(viewedEntries(offer.id())).isZero();
		assertThat(viewedEntries(request.id())).isZero();

		// The customer always sees their own answers.
		RequestView own = inEthiopia(() -> this.requests.getOwn(this.fixtures.customerId, request.id()));
		assertThat(own.form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(3);
		assertThat(viewedEntries(request.id())).as("a customer's own read is not in the access log (Q11)").isZero();
	}

	@Test
	void staffWithThePermissionSeeEverythingAndTheViewIsInTheAccessLog() {
		RequestView request = this.fixtures.requestUnderReview(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);
		OfferView created = inEthiopia(
				() -> this.offers.create(this.fixtures.staff, request.id(), this.fixtures.draft()));

		OfferView offer = inEthiopia(() -> this.offers.getForStaff(this.fixtures.safeguardingStaff, created.id()));
		RequestView forStaff = inEthiopia(
				() -> this.requests.getForStaff(this.fixtures.safeguardingStaff, request.id()));

		OfferVersionView version = offer.version(1).orElseThrow();
		assertThat(version.form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(3);
		assertThat(version.form().withheldQuestions()).isEmpty();
		assertThat(version.priceLinesWithheld()).isFalse();
		assertThat(forStaff.form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(3);
		assertThat(forStaff.form().withheldQuestions()).isEmpty();
		assertThat(viewedEntries(offer.id())).isEqualTo(1);
		assertThat(viewedEntries(request.id())).isEqualTo(1);
		// The access log names the section, purpose and household, never the answers or question IDs.
		assertThat(this.jdbc.sql("""
				SELECT accessor_type || ' ' || basis_permission || ' ' || array_to_string(sections, ',') || ' '
				    || purpose || ' ' || operation_id || ' ' || (customer_id = :household)
				FROM sensitive_details_accesses WHERE record_id = :target
				""").param("target", offer.id()).param("household", request.customerId())
			.query(String.class)
			.single()).isEqualTo("STAFF " + Safeguarding.PERMISSION + " form-answers offer-preparation "
					+ "booking.offer.staff-view true")
			.doesNotContain(PROTECTED_QUESTION);
	}

	@Test
	void staffWithoutThePermissionCannotChangeAProtectedAnswer() {
		RequestView request = this.fixtures.requestUnderReview(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);
		ObjectNode set = JsonNodeFactory.instance.objectNode().put(PROTECTED_QUESTION, 4);
		OfferDraft changing = new OfferDraft("regular", this.fixtures.draft().agreementKind(), this.fixtures.visit(),
				new AnswersChange(1, set, List.of()), Set.of(), ProviderArrangement.TO_BE_ASSIGNED, null);

		assertThatThrownBy(() -> inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(), changing)))
			.isInstanceOf(SafeguardingAccessDeniedException.class);
		assertThat(this.offers).satisfies(service -> assertThat(inEthiopia(
				() -> service.listForStaff(this.fixtures.staff, request.id()))).isEmpty());

		OfferView changed = inEthiopia(
				() -> this.offers.create(this.fixtures.safeguardingStaff, request.id(), changing));
		assertThat(changed.version(1).orElseThrow().form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(4);
	}

	private int viewedEntries(UUID targetId) {
		return this.jdbc.sql("SELECT count(*) FROM sensitive_details_accesses WHERE record_id = :target")
			.param("target", targetId)
			.query(Integer.class)
			.single();
	}

}
