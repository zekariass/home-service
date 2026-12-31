package com.homeservice.api.booking;

import static com.homeservice.api.booking.BookingFixtures.PROTECTED_QUESTION;
import static com.homeservice.api.booking.BookingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The booking follow-ups of #84 (P1.A1a) through the published services, against PostgreSQL: a
 * customer's change of a request awaiting clarification keeps it complete, a change to another
 * form version moves the kept answers, staff reasons are erasable notes whatever the operation, a
 * reason of Unicode blanks is refused, and price lines from a dependent answer are withheld.
 * Names, numbers and addresses are fake.
 */
@IntegrationTest
class BookingChangesAndNotesIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Reasons of nothing but Unicode blanks that String.isBlank and String.strip let through. */
	static final List<String> UNICODE_BLANKS = List.of("\u00a0", "\u2007\u202f", "\u200b", "\u3000\ufeff");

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
				this.jdbc, this.clock);
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// 1. A customer's address change while awaiting clarification

	@Test
	void aCustomerAddressChangeWhileAwaitingClarificationIsCheckedAndItsZoneResolvedAgain() {
		this.fixtures.publishService();
		RequestView asked = awaitingClarification(BookingFixtures.ANSWERS);
		Map<String, String> moved = new LinkedHashMap<>(BookingFixtures.address());
		moved.put("woreda", "Test woreda 02");

		RequestView changed = inEthiopia(() -> this.requests.update(this.fixtures.customerId, asked.id(),
				new RequestChanges(asked.lockVersion(), null, null, null, moved, null, null, null)));

		assertThat(changed.serviceAddress()).containsEntry("woreda", "Test woreda 02");
		assertThat(changed.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);

		Map<String, String> outside = new LinkedHashMap<>(BookingFixtures.address());
		outside.put("location", "9.6000,41.8600");
		assertThatThrownBy(() -> inEthiopia(() -> this.requests.update(this.fixtures.customerId, asked.id(),
				new RequestChanges(changed.lockVersion(), null, null, null, outside, null, null, null))))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer)
						.isNotEmpty()
						.allMatch(pointer -> pointer.startsWith("/serviceAddress")));
		RequestView kept = own(asked.id());
		assertThat(kept.serviceAddress()).containsEntry("woreda", "Test woreda 02");
		assertThat(kept.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);
	}

	// 3. Answers validated on a customer's change while awaiting clarification

	@Test
	void aCustomerAnswerChangeWhileAwaitingClarificationIsValidatedAsAtSubmission() {
		this.fixtures.publishSafeguardedService();
		RequestView asked = awaitingClarification(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);

		// The customer is told about their own answer, a safeguarding one included.
		assertThatThrownBy(() -> inEthiopia(() -> this.requests.update(this.fixtures.customerId, asked.id(),
				form(asked.lockVersion(), set(1, PROTECTED_QUESTION, 99)))))
			.isInstanceOfSatisfying(InvalidBookingInputException.class, ex -> assertThat(ex.errors())
				.containsExactly(new InputError("/form/answers/" + PROTECTED_QUESTION, "above_maximum")));
		assertThat(own(asked.id()).form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(3);

		// So stored answers stay valid, and a staff change never answers with a 403 because of
		// them: the 403 cannot tell staff whether a withheld answer is valid.
		RequestView changed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, asked.id(),
				form(asked.lockVersion(), set(1, "bedrooms", 4)), "Fake reason"));
		assertThat(changed.form().answers().get("bedrooms").asInt()).isEqualTo(4);
	}

	@Test
	void aDraftKeepsAnInvalidAnswerUntilItIsSubmitted() {
		this.fixtures.publishService();
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				this.fixtures.details()));

		RequestView changed = inEthiopia(() -> this.requests.update(this.fixtures.customerId, draft.id(),
				form(draft.lockVersion(), set(1, "bedrooms", 99))));

		assertThat(changed.form().answers().get("bedrooms").asInt()).isEqualTo(99);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.requests.submit(this.fixtures.customerId, draft.id(), changed.lockVersion())))
			.isInstanceOf(InvalidBookingInputException.class);
	}

	// 2. A change to another form version moves the kept answers

	@Test
	void aChangeToAnotherFormVersionKeepsTheAnswersToQuestionsItStillHas() {
		this.fixtures.publishService();
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				this.fixtures.details()));
		RequestView noted = inEthiopia(() -> this.requests.update(this.fixtures.customerId, draft.id(),
				form(draft.lockVersion(), set(1, "access_notes", "Fake access note"))));
		int second = this.fixtures.publishFormVersion(without(BookingFixtures.seedForm(), "access_notes"));

		RequestView moved = inEthiopia(() -> this.requests.update(this.fixtures.customerId, draft.id(),
				form(noted.lockVersion(), set(second, "bedrooms", 4))));

		assertThat(moved.form().formVersion()).isEqualTo(second);
		ObjectNode expected = (ObjectNode) BookingFixtures.json(BookingFixtures.ANSWERS);
		expected.put("bedrooms", 4);
		assertThat(moved.form().answers()).isEqualTo(expected);
		RequestView submitted = inEthiopia(
				() -> this.requests.submit(this.fixtures.customerId, draft.id(), moved.lockVersion()));
		assertThat(submitted.status()).isEqualTo(RequestStatus.SUBMITTED);
	}

	@Test
	void theKeptAnswersOfAMoveAreValidatedAgainstTheNewVersion() {
		this.fixtures.publishService();
		RequestView asked = awaitingClarification(BookingFixtures.ANSWERS);
		JsonNode fewerBedrooms = BookingFixtures.seedForm();
		for (JsonNode question : fewerBedrooms.get("questions")) {
			if (question.get("id").asString().equals("bedrooms")) {
				((ObjectNode) question).put("max", 2);
			}
		}
		int second = this.fixtures.publishFormVersion(fewerBedrooms);

		// The kept 3 bedrooms do not fit the new version.
		assertThatThrownBy(() -> inEthiopia(() -> this.requests.update(this.fixtures.customerId, asked.id(),
				form(asked.lockVersion(), set(second, "bathrooms", 1)))))
			.isInstanceOfSatisfying(InvalidBookingInputException.class, ex -> assertThat(ex.errors())
				.containsExactly(new InputError("/form/answers/bedrooms", "above_maximum")));
		assertThat(own(asked.id()).form().formVersion()).isEqualTo(1);
	}

	// 4. Unicode blanks

	@Test
	void aStaffReasonOfUnicodeBlanksIsRefusedByEveryOperation() {
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();
		OfferView offer = this.fixtures.sentOffer();

		for (String blank : UNICODE_BLANKS) {
			assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
					notes(request.lockVersion(), "Fake note"), blank)))
				.isInstanceOfSatisfying(InvalidBookingInputException.class,
						ex -> assertThat(ex.errors()).containsExactly(new InputError("/reason", "invalid")));
			assertThatThrownBy(() -> inEthiopia(() -> this.requests.withdrawOnBehalf(this.fixtures.staff,
					request.id(), request.lockVersion(), blank)))
				.isInstanceOf(StaffReasonInvalidException.class);
			assertThatThrownBy(() -> inEthiopia(
					() -> this.requests.decline(this.fixtures.staff, request.id(), request.lockVersion(), blank)))
				.isInstanceOf(StaffReasonInvalidException.class);
			assertThatThrownBy(() -> inEthiopia(() -> this.offers.withdraw(this.fixtures.staff, offer.id(),
					offer.lockVersion(), 1, blank, null)))
				.isInstanceOf(StaffReasonInvalidException.class);
		}
		assertThat(own(request.id()).status()).isEqualTo(RequestStatus.UNDER_REVIEW);
		assertThat(notes(request.id())).isEmpty();
		assertThat(notes(offer.requestId())).isEmpty();

		// A reason with a word between blanks is kept.
		RequestView declined = inEthiopia(() -> this.requests.decline(this.fixtures.staff, request.id(),
				request.lockVersion(), "\u00a0Fake reason\u200b"));
		assertThat(declined.status()).isEqualTo(RequestStatus.DECLINED);
	}

	@Test
	void theDatabaseRefusesANoteOfUnicodeBlanks() {
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();

		for (String blank : UNICODE_BLANKS) {
			assertThatThrownBy(() -> insertNote(request.id(), blank))
				.isInstanceOf(DataIntegrityViolationException.class);
		}
		insertNote(request.id(), "\u00a0Fake reason");
		assertThat(notes(request.id())).hasSize(1);
	}

	@Test
	void everyCharacterTheDatabaseCountsAsBlankIsBlankForTheApplication() {
		// The database's check must never refuse a reason the application accepts: that would be
		// a server error instead of the 400. Compared over the Basic Multilingual Plane, with the
		// pattern of the check as the database holds it.
		String definition = this.jdbc.sql("""
				SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'request_staff_notes_text_check'
				""").query(String.class).single();
		java.util.regex.Matcher pattern = java.util.regex.Pattern.compile("~ '(.*)'::text").matcher(definition);
		assertThat(pattern.find()).as(definition).isTrue();
		List<Integer> blankForTheDatabase = this.jdbc.sql("""
				SELECT cp FROM (SELECT generate_series(1, 55295) AS cp
				                UNION ALL SELECT generate_series(57344, 65535)) AS bmp
				WHERE NOT (chr(cp) ~ :pattern)
				""").param("pattern", pattern.group(1)).query(Integer.class).list();

		assertThat(blankForTheDatabase).contains(0x00a0, 0x200b, 0x2064, 0x2066, 0x3000)
			.doesNotContain(0x2065, (int) 'a')
			.allSatisfy(codePoint -> assertThat(StaffNotes.blank(Character.toString(codePoint)))
				.as("U+%04X", codePoint)
				.isTrue());
	}

	@Test
	void aReasonOfAnUnassignedCharacterIsKeptByTheApplicationAndTheDatabaseAlike() {
		// U+2065 is unassigned, so neither check counts it as blank.
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();

		RequestView declined = inEthiopia(() -> this.requests.decline(this.fixtures.staff, request.id(),
				request.lockVersion(), "\u2065\u00a0"));

		assertThat(declined.status()).isEqualTo(RequestStatus.DECLINED);
		assertThat(onlyNote(request.id()).get("text")).isEqualTo("\u2065\u00a0");
	}

	// 5. Price lines from a dependent answer

	@Test
	void priceLinesFromAnAnswerShownOnlyThroughAProtectedOneAreWithheld() {
		// duration is protected; hours is shown only if duration is "hours", and the price book
		// prices it.
		this.fixtures.publishService(BookingFixtures.formProtecting("duration"));
		RequestView request = this.fixtures.requestUnderReview();

		OfferView drafted = inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(),
				this.fixtures.draft()));

		assertThat(drafted.version(1).orElseThrow().priceLinesWithheld()).isTrue();
		OfferView shown = inEthiopia(() -> this.offers.getForStaff(this.fixtures.safeguardingStaff, drafted.id()));
		assertThat(shown.version(1).orElseThrow().priceLinesWithheld()).isFalse();
	}

	// 6. Decline and offer withdrawal reasons are staff notes

	@Test
	void aDeclineReasonIsAStaffNoteAndTheHistoryCarriesOnlyItsId() {
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();
		String reason = "Customer Test Caller said the house is sold";

		RequestView declined = inEthiopia(() -> this.requests.decline(this.fixtures.staff, request.id(),
				request.lockVersion(), reason));

		assertThat(declined.status()).isEqualTo(RequestStatus.DECLINED);
		Map<String, Object> note = onlyNote(request.id());
		assertThat(note.get("kind")).isEqualTo("DECLINE");
		assertThat(note.get("text")).isEqualTo(reason);
		assertThat(note.get("staff_id")).isEqualTo(this.fixtures.staff.staffId());
		assertThat(lastHistory(request.id()).get("reason")).isEqualTo("staff-note:" + note.get("id"));
		assertThat(historyHolding(request.id(), "house is sold")).isZero();
	}

	@Test
	void anOfferWithdrawalReasonIsAStaffNoteShownToStaffOnly() {
		this.fixtures.publishService();
		OfferView offer = this.fixtures.sentOffer();
		String reason = "Customer Test Caller found the price high";
		UUID versionId = versionId(offer, 1);

		OfferView withdrawn = inEthiopia(() -> this.offers.withdraw(this.fixtures.staff, offer.id(),
				offer.lockVersion(), 1, reason, "Fake message: the price changed"));

		assertThat(withdrawn.version(1).orElseThrow().withdrawalReason()).isEqualTo(reason);
		assertThat(inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id())).version(1)
			.orElseThrow()
			.withdrawalReason()).isNull();
		Map<String, Object> note = onlyNote(offer.requestId());
		assertThat(note.get("kind")).isEqualTo("OFFER_WITHDRAWAL");
		assertThat(note.get("text")).isEqualTo(reason);
		assertThat(lastHistory(versionId).get("reason")).isEqualTo("staff-note:" + note.get("id"));
		assertThat(historyHolding(versionId, "price high")).isZero();
		String details = this.jdbc
			.sql("SELECT details::text FROM audit_log WHERE action = :action AND target_id = :target")
			.param("action", OfferService.WITHDRAWN_ACTION)
			.param("target", offer.id().toString())
			.query(String.class)
			.single();
		assertThat(details).contains("\"staffNoteId\":\"" + note.get("id") + "\"")
			.contains("\"reasonRecorded\":true")
			.doesNotContain("price high");
	}

	@Test
	void anErasedOfferWithdrawalNoteLeavesTheVersionWithoutAReason() {
		this.fixtures.publishService();
		OfferView offer = this.fixtures.sentOffer();
		inEthiopia(() -> this.offers.withdraw(this.fixtures.staff, offer.id(), offer.lockVersion(), 1,
				"Customer Test Caller found the price high", null));
		Object noteId = onlyNote(offer.requestId()).get("id");

		int erased = this.jdbc.sql("DELETE FROM request_staff_notes WHERE id = :id").param("id", noteId).update();

		assertThat(erased).isEqualTo(1);
		OfferView shown = inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, offer.id()));
		assertThat(shown.version(1).orElseThrow().status()).isEqualTo(OfferStatus.WITHDRAWN);
		assertThat(shown.version(1).orElseThrow().withdrawalReason()).isNull();
		assertThat(this.jdbc.sql("SELECT market_id FROM offer_versions WHERE id = :id")
			.param("id", versionId(offer, 1))
			.query(UUID.class)
			.single()).isEqualTo(BookingFixtures.ETHIOPIA);
	}

	// Helpers

	private RequestView awaitingClarification(String answers) {
		RequestView review = this.fixtures.requestUnderReview(answers);
		return inEthiopia(() -> this.requests.requestClarification(this.fixtures.staff, review.id(),
				review.lockVersion(), "Fake question: how many bedrooms?"));
	}

	private RequestView own(UUID requestId) {
		return inEthiopia(() -> this.requests.getOwn(this.fixtures.customerId, requestId));
	}

	/** The form without this question, in its questions and its layout. */
	private static JsonNode without(JsonNode form, String questionId) {
		removeFrom((ArrayNode) form.get("questions"), question -> question.get("id").asString().equals(questionId));
		JsonNode ui = form.get("ui");
		for (JsonNode section : ui.get("sections")) {
			removeFrom((ArrayNode) section.get("questions"), id -> id.asString().equals(questionId));
		}
		((ObjectNode) ui.get("questions")).remove(questionId);
		return form;
	}

	private static void removeFrom(ArrayNode items, java.util.function.Predicate<JsonNode> matches) {
		for (int i = items.size() - 1; i >= 0; i--) {
			if (matches.test(items.get(i))) {
				items.remove(i);
			}
		}
	}

	private void insertNote(UUID requestId, String text) {
		Timestamp now = Timestamp.from(NOW);
		this.jdbc.sql("""
				INSERT INTO request_staff_notes
				  (id, market_id, request_id, kind, text, staff_id, version, created_at, updated_at)
				VALUES (:id, :market, :request, 'CHANGE', :text, :staff, 0, :now, :now)
				""")
			.param("id", UuidV7.next())
			.param("market", BookingFixtures.ETHIOPIA)
			.param("request", requestId)
			.param("text", text)
			.param("staff", this.fixtures.staff.staffId())
			.param("now", now)
			.update();
	}

	private List<Map<String, Object>> notes(UUID requestId) {
		return this.jdbc.sql("SELECT id, kind, text, staff_id FROM request_staff_notes WHERE request_id = :id")
			.param("id", requestId)
			.query()
			.listOfRows();
	}

	private Map<String, Object> onlyNote(UUID requestId) {
		List<Map<String, Object>> found = notes(requestId);
		assertThat(found).hasSize(1);
		return found.get(0);
	}

	private UUID versionId(OfferView offer, int number) {
		return this.jdbc.sql("SELECT id FROM offer_versions WHERE offer_id = :offer AND number = :number")
			.param("offer", offer.id())
			.param("number", number)
			.query(UUID.class)
			.single();
	}

	private Map<String, Object> lastHistory(UUID recordId) {
		return this.jdbc.sql("""
				SELECT event, actor_type, source, reason FROM status_history
				WHERE record_id = :id ORDER BY record_seq DESC LIMIT 1
				""").param("id", recordId).query().singleRow();
	}

	private int historyHolding(UUID recordId, String text) {
		return this.jdbc.sql("""
				SELECT count(*) FROM status_history WHERE record_id = :id AND position(:text in coalesce(reason, '')) > 0
				""").param("id", recordId).param("text", text).query(Integer.class).single();
	}

	private static AnswersChange set(int formVersion, String question, Object value) {
		ObjectNode set = JsonNodeFactory.instance.objectNode();
		set.set(question, JsonMapper.shared().valueToTree(value));
		return new AnswersChange(formVersion, set, List.of());
	}

	private static RequestChanges form(long lockVersion, AnswersChange change) {
		return new RequestChanges(lockVersion, null, null, change, null, null, null, null);
	}

	private static RequestChanges notes(long lockVersion, String notes) {
		return new RequestChanges(lockVersion, null, null, null, null, null, null,
				new RequestChanges.Replacement<>(notes));
	}

}
