package com.homeservice.api.booking;

import static com.homeservice.api.booking.BookingFixtures.PROTECTED_QUESTION;
import static com.homeservice.api.booking.BookingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Staff acting on a customer's behalf (P1.A1b, Design §6.2 assisted journeys) through the
 * published services, against PostgreSQL: recording what the customer said
 * ({@code updateAdminRequest}), submitting a draft staff started ({@code submitRequestOnBehalf})
 * and withdrawing a request at the customer's wish ({@code withdrawRequestOnBehalf}). Each action
 * is recorded with the staff user as actor, in the status history where it is a transition and in
 * the AuditLog; safeguarding answers stay out of reach of staff without the permission; and a
 * change never reaches an offer version. Names, numbers and addresses are fake.
 */
@IntegrationTest
class BookingOnBehalfIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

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
	ApplicationContext context;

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

	// updateAdminRequest

	@Test
	void staffChangeOnlyTheFieldsAndAnswersTheySendAndTheChangeIsAuditedWithoutItsValues() {
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();

		RequestView changed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
				new RequestChanges(request.lockVersion(), "deep", null, set(1, "bedrooms", 4), null, null, null,
						new RequestChanges.Replacement<>("Fake note: gate code by phone")),
				"Customer called to add a bedroom"));

		assertThat(changed.variantCode()).isEqualTo("deep");
		assertThat(changed.customerNotes()).isEqualTo("Fake note: gate code by phone");
		assertThat(changed.form().answers().get("bedrooms").asInt()).isEqualTo(4);
		assertThat(changed.form().answers().get("bathrooms").asInt()).isEqualTo(2);
		assertThat(changed.serviceAddress()).isEqualTo(request.serviceAddress());
		assertThat(changed.preferredSchedule()).isEqualTo(request.preferredSchedule());
		assertThat(changed.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);
		assertThat(changed.status()).isEqualTo(RequestStatus.UNDER_REVIEW);
		assertThat(changed.lockVersion()).isGreaterThan(request.lockVersion());

		Map<String, Object> entry = onlyAudit(request.id(), RequestService.CHANGED_ON_BEHALF_ACTION);
		assertThat(entry.get("actor_type")).isEqualTo("STAFF");
		assertThat(entry.get("actor_id")).isEqualTo(this.fixtures.staff.staffId().toString());
		JsonNode details = JsonMapper.shared().readTree((String) entry.get("details"));
		assertThat(details.get("status").asString()).isEqualTo("UNDER_REVIEW");
		assertThat(details.get("reason").asString()).isEqualTo("Customer called to add a bedroom");
		assertThat(details.get("fields").valueStream().map(JsonNode::asString).toList())
			.containsExactly("variantCode", "form", "customerNotes");
		assertThat(details.get("questions").valueStream().map(JsonNode::asString).toList()).containsExactly("bedrooms");
		assertThat((String) entry.get("details")).doesNotContain("gate code");
		// A change is not a status transition: the history is unchanged.
		assertThat(historyEvents(request.id())).containsExactly("CREATE", "SUBMIT", "START_REVIEW");
	}

	@Test
	void aSubmittedRequestIsChangedOnlyWithAReasonAndADraftWithout() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();
		RequestChanges notes = notes(submitted.lockVersion(), "Fake note");

		assertThatThrownBy(() -> inEthiopia(
				() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(), notes, null)))
			.isInstanceOf(StaffReasonRequiredException.class);
		assertThat(staffView(submitted.id()).customerNotes()).isNull();
		assertThat(audits(submitted.id(), RequestService.CHANGED_ON_BEHALF_ACTION)).isEmpty();

		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				RequestDetails.NONE));
		RequestView changed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, draft.id(),
				notes(draft.lockVersion(), "Fake note"), null));
		assertThat(changed.customerNotes()).isEqualTo("Fake note");
		assertThat(audits(draft.id(), RequestService.CHANGED_ON_BEHALF_ACTION)).hasSize(1);
	}

	@Test
	void aRequestPastReviewIsNotChanged() {
		this.fixtures.publishService();
		OfferView offer = this.fixtures.sentOffer();
		RequestView offered = staffView(offer.requestId());
		assertThat(offered.status()).isEqualTo(RequestStatus.OFFERED);

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, offered.id(),
				notes(offered.lockVersion(), "Fake note"), "Fake reason")))
			.isInstanceOfSatisfying(BookingStateConflictException.class,
					ex -> assertThat(ex.getMessage()).contains("status OFFERED"));
		assertThat(staffView(offered.id()).customerNotes()).isNull();
	}

	@Test
	void aNewAddressOfASubmittedRequestIsCheckedAndItsZoneResolvedAgain() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();
		Map<String, String> moved = new LinkedHashMap<>(BookingFixtures.address());
		moved.put("woreda", "Test woreda 02");

		RequestView changed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(),
				new RequestChanges(submitted.lockVersion(), null, null, null, moved, null, null, null),
				"Customer gave the right woreda"));

		assertThat(changed.serviceAddress()).containsEntry("woreda", "Test woreda 02");
		assertThat(changed.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);

		Map<String, String> outside = new LinkedHashMap<>(BookingFixtures.address());
		outside.put("location", "9.6000,41.8600");
		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(),
				new RequestChanges(changed.lockVersion(), null, null, null, outside, null, null, null),
				"Fake reason")))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer)
						.allMatch(pointer -> pointer.startsWith("/serviceAddress")));
		RequestView kept = staffView(submitted.id());
		assertThat(kept.serviceAddress()).containsEntry("woreda", "Test woreda 02");
		assertThat(kept.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);
	}

	@Test
	void answersOfASubmittedRequestAreValidatedAgain() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(),
				new RequestChanges(submitted.lockVersion(), null, null, set(1, "bedrooms", 99), null, null, null,
						null),
				"Fake reason")))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer).contains("/form/answers/bedrooms"));
		assertThat(staffView(submitted.id()).form().answers().get("bedrooms").asInt()).isEqualTo(3);
	}

	@Test
	void aReasonWithANulCharacterAndARecipientAccountAreRefused() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(),
				notes(submitted.lockVersion(), "Fake note"), "Fake\u0000reason")))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).containsExactly(new InputError("/reason", "invalid")));
		RequestChanges account = new RequestChanges(submitted.lockVersion(), null, null, null, null, null,
				new RequestChanges.Replacement<>(new Recipient.Account(UUID.randomUUID())), null);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(), account, "Fake reason")))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).containsExactly(new InputError("/recipient/type", "not_supported")));
		RequestChanges contact = new RequestChanges(submitted.lockVersion(), null, null, null, null, null,
				new RequestChanges.Replacement<>(new Recipient.Contact("Test Recipient", "+251900000302")), null);
		RequestView changed = inEthiopia(
				() -> this.requests.updateForStaff(this.fixtures.staff, submitted.id(), contact, "Fake reason"));
		assertThat(changed.recipient()).isInstanceOf(Recipient.Contact.class);
	}

	@Test
	void changingARequestNeverChangesAnOfferVersion() {
		this.fixtures.publishService();
		RequestView request = this.fixtures.requestUnderReview();
		OfferView offer = inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(), this.fixtures.draft()));
		RequestView current = staffView(request.id());

		inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
				new RequestChanges(current.lockVersion(), null, null, set(1, "bedrooms", 5), null, null, null, null),
				"Customer called about the bedrooms"));

		OfferVersionView draft = inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, offer.id())).version(1)
			.orElseThrow();
		assertThat(draft.form().answers().get("bedrooms").asInt()).isEqualTo(3);
		assertThat(draft.price().quote().total().amount()).isEqualByComparingTo("1110.00");
	}

	@Test
	void staffOfAnotherMarketDoNotFindTheRequest() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();

		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> this.requests.updateForStaff(this.fixtures.staff,
				submitted.id(), notes(submitted.lockVersion(), "Fake note"), "Fake reason")))
			.isInstanceOf(RequestNotFoundException.class);
		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> this.requests.withdrawOnBehalf(this.fixtures.staff,
				submitted.id(), submitted.lockVersion(), "Fake reason")))
			.isInstanceOf(RequestNotFoundException.class);
		assertThat(staffView(submitted.id()).status()).isEqualTo(RequestStatus.SUBMITTED);
	}

	// updateAdminRequest: safeguarding answers (contract FormAnswersChange, Q18)

	@Test
	void staffWithoutThePermissionCannotSetOrRemoveAProtectedAnswer() {
		this.fixtures.publishSafeguardedService();
		RequestView request = this.fixtures.requestUnderReview(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);

		for (AnswersChange change : List.of(set(1, PROTECTED_QUESTION, 4),
				new AnswersChange(1, null, List.of(PROTECTED_QUESTION)))) {
			assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
					form(request.lockVersion(), change), "Fake reason")))
				.isInstanceOf(SafeguardingAccessDeniedException.class);
		}
		assertThat(ownAnswers(request.id()).get(PROTECTED_QUESTION).asInt()).isEqualTo(3);
		assertThat(audits(request.id(), RequestService.CHANGED_ON_BEHALF_ACTION)).isEmpty();

		// An answer the caller does not see is kept when they change another.
		RequestView changed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
				form(request.lockVersion(), set(1, "bedrooms", 4)), "Fake reason"));
		assertThat(changed.form().answers().has(PROTECTED_QUESTION)).isFalse();
		assertThat(changed.form().withheldQuestions()).containsExactly(PROTECTED_QUESTION);
		assertThat(ownAnswers(request.id()).get(PROTECTED_QUESTION).asInt()).isEqualTo(3);

		RequestView allowed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.safeguardingStaff,
				request.id(), form(changed.lockVersion(), set(1, PROTECTED_QUESTION, 4)), "Fake reason"));
		assertThat(allowed.form().answers().get(PROTECTED_QUESTION).asInt()).isEqualTo(4);
	}

	@Test
	void staffWithoutThePermissionCannotChangeAnAnswerAProtectedQuestionsVisibilityDependsOn() {
		// pet_details is shown only if has_pets is true: changing has_pets could hide it.
		this.fixtures.publishService(BookingFixtures.formProtecting("pet_details"));
		RequestView request = this.fixtures.requestUnderReview();

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
				form(request.lockVersion(), set(1, "has_pets", true)), "Fake reason")))
			.isInstanceOf(SafeguardingAccessDeniedException.class);
		assertThat(ownAnswers(request.id()).get("has_pets").asBoolean()).isFalse();

		RequestView allowed = inEthiopia(() -> this.requests.updateForStaff(this.fixtures.safeguardingStaff,
				request.id(), form(request.lockVersion(), set(1, "has_pets", true)), "Fake reason"));
		assertThat(allowed.form().answers().get("has_pets").asBoolean()).isTrue();
	}

	@Test
	void staffWithoutThePermissionCannotMoveAnswersToAnotherFormVersionOfASafeguardedForm() {
		this.fixtures.publishSafeguardedService();
		RequestView request = this.fixtures.requestUnderReview(BookingFixtures.ANSWERS_WITH_HOUSEHOLD);
		inEthiopia(() -> {
			ServiceFormView draft = this.forms.createDraft(this.fixtures.serviceCode, BookingFixtures.safeguardedForm(),
					"Test form 2", BookingFixtures.MAKER);
			return this.forms.publish(this.fixtures.serviceCode, draft.versionId(), null, BookingFixtures.MAKER);
		});

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.updateForStaff(this.fixtures.staff, request.id(),
				form(request.lockVersion(), set(2, "bedrooms", 3)), "Fake reason")))
			.isInstanceOf(SafeguardingAccessDeniedException.class);
		assertThat(staffView(request.id()).form().formVersion()).isEqualTo(1);
	}

	// submitRequestOnBehalf

	@Test
	void staffSubmitADraftTheyStartedAndTheSubmissionIsRecordedAsTheirs() {
		this.fixtures.publishService();
		UUID requestId = staffStartedDraft(true);
		RequestView draft = staffView(requestId);

		RequestView submitted = inEthiopia(
				() -> this.requests.submitOnBehalf(this.fixtures.staff, requestId, draft.lockVersion()));

		assertThat(submitted.status()).isEqualTo(RequestStatus.SUBMITTED);
		assertThat(submitted.source()).isEqualTo(RequestSource.PHONE);
		assertThat(submitted.createdByStaffId()).isEqualTo(this.fixtures.staff.staffId());
		assertThat(submitted.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);
		assertThat(submitted.submittedAt()).isEqualTo(NOW);
		assertThat(submitted.slaKind()).isEqualTo(SlaKind.FIRST_RESPONSE);
		Map<String, Object> transition = lastHistory(requestId);
		assertThat(transition).containsEntry("event", "SUBMIT_ON_BEHALF")
			.containsEntry("actor_type", "STAFF")
			.containsEntry("actor_id", this.fixtures.staff.staffId().toString())
			.containsEntry("source", BookingRecords.STAFF_SOURCE);
		assertThat(audits(requestId, RequestService.SUBMITTED_ON_BEHALF_ACTION)).hasSize(1);
	}

	@Test
	void anIncompleteDraftStaffStartedIsNotSubmitted() {
		this.fixtures.publishService();
		UUID requestId = staffStartedDraft(false);
		RequestView draft = staffView(requestId);

		assertThatThrownBy(
				() -> inEthiopia(() -> this.requests.submitOnBehalf(this.fixtures.staff, requestId, draft.lockVersion())))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer)
						.containsExactlyInAnyOrder("/form", "/serviceAddress", "/preferredSchedule"));
		assertThat(staffView(requestId).status()).isEqualTo(RequestStatus.DRAFT);
	}

	@Test
	void aCustomersOwnDraftIsSubmittedOnlyByTheCustomerWhateverItHolds() {
		this.fixtures.publishService();
		RequestView complete = inEthiopia(() -> this.requests.create(this.fixtures.customerId,
				this.fixtures.serviceCode, this.fixtures.details()));
		RequestView empty = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				RequestDetails.NONE));

		for (RequestView draft : List.of(complete, empty)) {
			assertThatThrownBy(() -> inEthiopia(
					() -> this.requests.submitOnBehalf(this.fixtures.staff, draft.id(), draft.lockVersion())))
				.isInstanceOfSatisfying(BookingStateConflictException.class,
						ex -> assertThat(ex.getMessage()).contains("guard started-by-staff"));
			assertThat(staffView(draft.id()).status()).isEqualTo(RequestStatus.DRAFT);
		}
		assertThat(audits(complete.id(), RequestService.SUBMITTED_ON_BEHALF_ACTION)).isEmpty();
	}

	// withdrawRequestOnBehalf

	@Test
	void staffWithdrawARequestAtTheCustomersWishWithItsOfferAndTheirReasonInTheHistory() {
		this.fixtures.publishService();
		OfferView offer = this.fixtures.sentOffer();
		RequestView offered = staffView(offer.requestId());

		RequestView withdrawn = inEthiopia(() -> this.requests.withdrawOnBehalf(this.fixtures.staff, offered.id(),
				offered.lockVersion(), "The customer called: no longer needed"));

		assertThat(withdrawn.status()).isEqualTo(RequestStatus.WITHDRAWN);
		assertThat(withdrawn.slaKind()).isNull();
		assertThat(inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, offer.id())).version(1).orElseThrow()
			.status()).isEqualTo(OfferStatus.WITHDRAWN);
		Map<String, Object> transition = lastHistory(offered.id());
		assertThat(transition).containsEntry("event", "WITHDRAW")
			.containsEntry("actor_type", "STAFF")
			.containsEntry("actor_id", this.fixtures.staff.staffId().toString())
			.containsEntry("source", BookingRecords.STAFF_SOURCE)
			.containsEntry("reason", "The customer called: no longer needed");
		// The customer's own reason field stays theirs.
		assertThat(this.jdbc.sql("SELECT withdrawal_reason FROM service_requests WHERE id = :id")
			.param("id", offered.id())
			.query((rows, number) -> rows.getString(1))
			.list()).containsExactly((String) null);
		Map<String, Object> entry = onlyAudit(offered.id(), RequestService.WITHDRAWN_ON_BEHALF_ACTION);
		assertThat(entry.get("actor_id")).isEqualTo(this.fixtures.staff.staffId().toString());
		assertThat((String) entry.get("details")).contains("OFFERED");

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.withdrawOnBehalf(this.fixtures.staff, offered.id(),
				withdrawn.lockVersion(), "Fake reason")))
			.isInstanceOf(BookingStateConflictException.class);
	}

	@Test
	void aWithdrawalReasonWithANulCharacterIsRefused() {
		this.fixtures.publishService();
		RequestView submitted = submittedRequest();

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.withdrawOnBehalf(this.fixtures.staff, submitted.id(),
				submitted.lockVersion(), "Fake\u0000reason")))
			.isInstanceOf(StaffReasonInvalidException.class);
		assertThat(staffView(submitted.id()).status()).isEqualTo(RequestStatus.SUBMITTED);
	}

	// Helpers

	private RequestView submittedRequest() {
		return inEthiopia(() -> {
			RequestView draft = this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
					this.fixtures.details());
			return this.requests.submit(this.fixtures.customerId, draft.id(), draft.lockVersion());
		});
	}

	/** A draft an operator started for the customer (see {@link BookingTestAccess#staffStartedDraft}). */
	private UUID staffStartedDraft(boolean complete) {
		return inEthiopia(() -> BookingTestAccess.staffStartedDraft(this.context, this.fixtures.serviceCode,
				this.fixtures.customerId, this.fixtures.staff.staffId(), complete));
	}

	private RequestView staffView(UUID requestId) {
		return inEthiopia(() -> this.requests.getForStaff(this.fixtures.safeguardingStaff, requestId));
	}

	private ObjectNode ownAnswers(UUID requestId) {
		return inEthiopia(() -> this.requests.getOwn(this.fixtures.customerId, requestId)).form().answers();
	}

	private static AnswersChange set(int formVersion, String question, Object value) {
		ObjectNode set = JsonNodeFactory.instance.objectNode();
		set.set(question, JsonMapper.shared().valueToTree(value));
		return new AnswersChange(formVersion, set, List.of());
	}

	private static RequestChanges form(long lockVersion, AnswersChange change) {
		return new RequestChanges(lockVersion, null, null, change, null, null, null, null);
	}

	private static RequestChanges notes(long lockVersion, @Nullable String notes) {
		return new RequestChanges(lockVersion, null, null, null, null, null, null,
				new RequestChanges.Replacement<>(notes));
	}

	private List<Map<String, Object>> audits(UUID targetId, String action) {
		return this.jdbc.sql("""
				SELECT actor_type, actor_id, details::text AS details FROM audit_log
				WHERE action = :action AND target_id = :target ORDER BY chain_seq
				""").param("action", action).param("target", targetId.toString()).query().listOfRows();
	}

	private Map<String, Object> onlyAudit(UUID targetId, String action) {
		List<Map<String, Object>> entries = audits(targetId, action);
		assertThat(entries).hasSize(1);
		return entries.get(0);
	}

	private List<String> historyEvents(UUID recordId) {
		return this.jdbc.sql("SELECT event FROM status_history WHERE record_id = :id ORDER BY record_seq")
			.param("id", recordId)
			.query(String.class)
			.list();
	}

	private Map<String, Object> lastHistory(UUID recordId) {
		return this.jdbc.sql("""
				SELECT event, actor_type, actor_id, source, reason FROM status_history
				WHERE record_id = :id ORDER BY record_seq DESC LIMIT 1
				""").param("id", recordId).query().singleRow();
	}

}
