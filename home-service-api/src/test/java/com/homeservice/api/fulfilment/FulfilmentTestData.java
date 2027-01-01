package com.homeservice.api.fulfilment;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.scheduling.agreement.AgreementEvent;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.NewJobDetails;
import com.homeservice.api.scheduling.agreement.NewServiceLocation;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.scheduling.agreement.SchedulingRecords;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Visits to work on, in the seeded Ethiopia market: a one-time house-cleaning order made through
 * scheduling's published service (a fake address at the Bole pin), a team of providers written
 * straight into assignment's tables as ACCEPTED (assignment's own tests cover how they get there),
 * and the occurrence put in PROVIDER_CONFIRMED with its visit record opened, as the event of
 * P1.C1b-2 will. {@link #deleteAll} removes what a test made, with its timers; StatusHistory and the
 * AuditLog are append-only and kept.
 */
public final class FulfilmentTestData {

	public static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID BOLE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	/** The Bole pin of the fake service address. */
	public static final double PIN_LATITUDE = 8.995;

	public static final double PIN_LONGITUDE = 38.800;

	public static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** Assignment's status-history record type (its AssignmentLifecycle.RECORD_TYPE). */
	private static final String ASSIGNMENT = "assignment.assignment";

	static final Actor STAFF = Actor.staff("01a2b000-0000-7000-8000-0000000e1a01");

	private static final Duration LISTENERS_TIMEOUT = Duration.ofSeconds(30);

	private static final AtomicInteger SEQUENCE = new AtomicInteger((int) (System.nanoTime() % 1_000_000));

	private final AgreementService agreements;

	private final StatusHistory history;

	private final VisitRecords records;

	private final JdbcClient jdbc;

	private final TransactionTemplate transactions;

	private final TestClock clock;

	private final List<UUID> agreementIds = new ArrayList<>();

	private final List<UUID> occurrenceIds = new ArrayList<>();

	private final List<UUID> providerIds = new ArrayList<>();

	private final List<UUID> offerIds = new ArrayList<>();

	public FulfilmentTestData(ApplicationContext context) {
		this.agreements = context.getBean(AgreementService.class);
		this.history = context.getBean(StatusHistory.class);
		this.records = context.getBean(VisitRecords.class);
		this.jdbc = context.getBean(JdbcClient.class);
		this.transactions = context.getBean(TransactionTemplate.class);
		this.clock = context.getBean(TestClock.class);
	}

	/** A team's assignments and providers. */
	public record Team(UUID occurrenceId, UUID leadAssignmentId, UUID leadProviderId, List<UUID> helperAssignmentIds,
			List<UUID> helperProviderIds) {

	}

	/** A fake contact as the booking request's recipient (no account; Q19). */
	public static final String CONTACT_RECIPIENT = "{\"type\": \"CONTACT\", \"name\": \"Test Recipient\", "
			+ "\"phoneNumber\": \"+10000000000\"}";

	/**
	 * An ACTIVE one-time order for these customers starting at {@code startsAt}, and its occurrence's
	 * ID, with the booking request and offer it was agreed from: the request names the recipient's
	 * account when it is not the payer.
	 */
	public UUID occurrence(UUID payerCustomerId, UUID recipientCustomerId, Instant startsAt, Duration length) {
		return occurrence(payerCustomerId, recipientCustomerId,
				recipientCustomerId.equals(payerCustomerId) ? null
						: "{\"type\": \"CUSTOMER\", \"customerId\": \"" + recipientCustomerId + "\"}",
				startsAt, length);
	}

	/** As above, with the booking request's recipient as stored JSON (null: the payer). */
	public UUID occurrence(UUID payerCustomerId, UUID recipientCustomerId, @Nullable String requestRecipient,
			Instant startsAt, Duration length) {
		return occurrence(payerCustomerId, recipientCustomerId, requestRecipient, startsAt, length,
				"test-" + UuidV7.next());
	}

	/** As above, with the agreement's policies taken from {@code policyKey} (published by the test). */
	public UUID occurrence(UUID payerCustomerId, UUID recipientCustomerId, @Nullable String requestRecipient,
			Instant startsAt, Duration length, String policyKey) {
		LocalDate date = startsAt.atZone(ADDIS_ABABA).toLocalDate();
		LocalTime start = startsAt.atZone(ADDIS_ABABA).toLocalTime();
		return occurrence(payerCustomerId, recipientCustomerId, requestRecipient, AgreementKind.ONE_TIME_ORDER,
				new ScheduleRule.OneTime(date, start, length), policyKey);
	}

	/**
	 * The first occurrence of an ACTIVE weekly plan for one week from {@code startsAt}'s date (one
	 * visit), whose visits a customer can skip, with the agreement's policies from {@code policyKey}.
	 */
	public UUID planOccurrence(UUID payerCustomerId, Instant startsAt, Duration length, String policyKey) {
		LocalDate date = startsAt.atZone(ADDIS_ABABA).toLocalDate();
		LocalTime start = startsAt.atZone(ADDIS_ABABA).toLocalTime();
		return occurrence(payerCustomerId, payerCustomerId, null, AgreementKind.RECURRING_PLAN,
				new ScheduleRule.Weekly(date, date.plusDays(6), java.util.EnumSet.of(date.getDayOfWeek()), start, length,
						1),
				policyKey);
	}

	private UUID occurrence(UUID payerCustomerId, UUID recipientCustomerId, @Nullable String requestRecipient,
			AgreementKind kind, ScheduleRule schedule, String policyKey) {
		UUID offerId = UuidV7.next();
		bookingRequest(offerId, payerCustomerId, requestRecipient);
		NewAgreement order = new NewAgreement(offerId, 1, kind, payerCustomerId,
				recipientCustomerId, null, policyKey, ADDIS_ABABA,
				schedule, Money.of("1250.00", "ETB"), null,
				new NewServiceLocation(fakeAddress(), BOLE), new NewJobDetails("house-cleaning", "deep", null, null));
		AgreementView agreement = MarketScope.call(ETHIOPIA,
				() -> this.agreements.createFromAcceptedOffer(order, STAFF, "test"));
		this.agreementIds.add(agreement.id());
		MarketScope.run(ETHIOPIA,
				() -> this.agreements.transition(agreement.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "test", null));
		UUID occurrenceId = MarketScope.call(ETHIOPIA, () -> this.agreements.occurrences(agreement.id()))
			.getFirst()
			.id();
		this.occurrenceIds.add(occurrenceId);
		return occurrenceId;
	}

	/** A provider record linked to this identity account (no FK: any ID works for a service test). */
	public UUID provider(UUID accountId, String firstName) {
		UUID id = UuidV7.next();
		int n = SEQUENCE.incrementAndGet() % 10_000_000;
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, account_id, created_by_type, version,
				    created_at, updated_at)
				values (:id, :market, :reference, 'ACTIVE', :now, 'WALK_IN', 'Test Provider ' || :firstName, :firstName,
				    :phone, '{am}', '{cleaning}', :account, 'SYSTEM', 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("reference", "PE-" + String.format("%07d", n))
			.param("firstName", firstName)
			.param("phone", "+2519" + String.format("%08d", 80_000_000 + n % 10_000_000))
			.param("account", accountId)
			.param("now", now)
			.update();
		this.providerIds.add(id);
		return id;
	}

	/** Writes the occurrence's staffing: an ACCEPTED LEAD and an ACCEPTED HELPER per helper provider. */
	public Team team(UUID occurrenceId, UUID leadProviderId, UUID... helperProviderIds) {
		return team(occurrenceId, "ledger.pay-book/test/1", "0".repeat(64), null, leadProviderId, helperProviderIds);
	}

	/**
	 * As {@link #team(UUID, UUID, UUID...)}, with the pay-book version every assignment stored (as
	 * assignment does when it makes one) and the slots' skill.
	 */
	public Team team(UUID occurrenceId, String payBookRef, String payBookHash, @Nullable String skillCode,
			UUID leadProviderId, UUID... helperProviderIds) {
		Timestamp now = Timestamp.from(this.clock.instant());
		UUID agreementId = MarketScope.call(ETHIOPIA, () -> this.agreements.occurrence(occurrenceId)).agreementId();
		this.jdbc.sql("""
				insert into assignment_staffing_records (id, market_id, agreement_id, version, created_at, updated_at)
				values (:id, :market, :agreement, 0, :now, :now)""")
			.param("id", occurrenceId)
			.param("market", ETHIOPIA)
			.param("agreement", agreementId)
			.param("now", now)
			.update();
		UUID lead = assignment(occurrenceId, leadProviderId, "LEAD", 0, now, payBookRef, payBookHash, skillCode);
		List<UUID> helpers = new ArrayList<>();
		for (int i = 0; i < helperProviderIds.length; i++) {
			helpers.add(assignment(occurrenceId, helperProviderIds[i], "HELPER", i + 1, now, payBookRef, payBookHash,
					skillCode));
		}
		return new Team(occurrenceId, lead, leadProviderId, helpers, List.of(helperProviderIds));
	}

	private UUID assignment(UUID occurrenceId, UUID providerId, String role, int position, Timestamp now,
			String payBookRef, String payBookHash, @Nullable String skillCode) {
		UUID slot = UuidV7.next();
		this.jdbc.sql("""
				insert into assignment_staffing_slots (id, market_id, occurrence_id, role, skill_code, position, created_at,
				    updated_at)
				values (:id, :market, :occurrence, :role, :skill, :position, :now, :now)""")
			.param("id", slot)
			.param("market", ETHIOPIA)
			.param("occurrence", occurrenceId)
			.param("role", role)
			.param("skill", skillCode)
			.param("position", position)
			.param("now", now)
			.update();
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into assignments (id, market_id, occurrence_id, slot_id, provider_id, role, status, mode,
				    sms_requested, pay_total_amount, pay_total_currency, pay_public_holiday, pay_book_ref, pay_book_hash,
				    pay_evaluated_at, version, created_at, updated_at)
				values (:id, :market, :occurrence, :slot, :provider, :role, 'ACCEPTED', 'RECORD_ACCEPTANCE', false,
				    200, 'ETB', false, :payBookRef, :hash, :now, 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("occurrence", occurrenceId)
			.param("slot", slot)
			.param("provider", providerId)
			.param("role", role)
			.param("payBookRef", payBookRef)
			.param("hash", payBookHash)
			.param("now", now)
			.update();
		assignmentHistory(id, null, "ACCEPTED", now.toInstant());
		return id;
	}

	/**
	 * Records an assignment's status change in its history (test setup only), as assignment's own
	 * service does, so that assignment's listeners can continue the history of these rows.
	 */
	private void assignmentHistory(UUID assignmentId, @Nullable String from, String to, Instant at) {
		MarketScope.run(ETHIOPIA,
				() -> this.transactions.executeWithoutResult(tx -> this.history.recordTransition(new StatusChange(
						ASSIGNMENT, assignmentId, ETHIOPIA, from, to, "TEST_SETUP", STAFF, "test", "test setup", at))));
	}

	/**
	 * Puts the occurrence in PROVIDER_CONFIRMED (its history continued, as assignment's confirmation
	 * will) and opens its visit record, as fulfilment's listener does on that event.
	 */
	public void confirm(UUID occurrenceId) {
		status(occurrenceId, OccurrenceStatus.PROVIDER_CONFIRMED);
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(tx -> this.records.open(occurrenceId)));
	}

	/**
	 * Completes a confirmed occurrence at {@code at} (test setup only): COMPLETED, its history
	 * continued, and the visit's completion time.
	 */
	public void complete(UUID occurrenceId, Instant at) {
		status(occurrenceId, OccurrenceStatus.COMPLETED);
		this.jdbc.sql("UPDATE fulfilment_visits SET completed_at = :at, started_at = :at WHERE occurrence_id = :id")
			.param("at", Timestamp.from(at))
			.param("id", occurrenceId)
			.update();
	}

	/**
	 * Ends the assignment as RELEASED for {@code endReason} at {@code endedAt}, and puts another
	 * provider in its slot, ACCEPTED, with the same pay book version (as assignment's replacement does).
	 */
	public UUID replace(UUID assignmentId, UUID providerId, String endReason, Instant endedAt) {
		this.jdbc.sql("""
				UPDATE assignments SET status = 'RELEASED', end_reason = :reason, ended_at = :endedAt
				WHERE id = :id AND status = 'ACCEPTED'""")
			.param("reason", endReason)
			.param("endedAt", Timestamp.from(endedAt))
			.param("id", assignmentId)
			.update();
		UUID id = UuidV7.next();
		int inserted = this.jdbc.sql("""
				insert into assignments (id, market_id, occurrence_id, slot_id, provider_id, role, status, mode,
				    sms_requested, pay_total_amount, pay_total_currency, pay_public_holiday, pay_book_ref, pay_book_hash,
				    pay_evaluated_at, replaces_assignment_id, version, created_at, updated_at)
				select :id, market_id, occurrence_id, slot_id, :provider, role, 'ACCEPTED', 'RECORD_ACCEPTANCE', false,
				    pay_total_amount, pay_total_currency, pay_public_holiday, pay_book_ref, pay_book_hash, :now, a.id, 0,
				    :now, :now
				from assignments a where a.id = :old""")
			.param("id", id)
			.param("provider", providerId)
			.param("now", Timestamp.from(endedAt))
			.param("old", assignmentId)
			.update();
		if (inserted != 1) {
			throw new IllegalStateException("no assignment " + assignmentId);
		}
		assignmentHistory(assignmentId, "ACCEPTED", "RELEASED", endedAt);
		assignmentHistory(id, null, "ACCEPTED", endedAt);
		return id;
	}

	/**
	 * Ends the ACCEPTED assignment as RELEASED for {@code endReason} at {@code endedAt}, its history
	 * continued as assignment's release does (a listener of assignment's refuses an assignment
	 * without history).
	 */
	public void release(UUID assignmentId, String endReason, Instant endedAt) {
		int updated = this.jdbc.sql("""
				UPDATE assignments SET status = 'RELEASED', end_reason = :reason, ended_at = :endedAt
				WHERE id = :id AND status = 'ACCEPTED'""")
			.param("reason", endReason)
			.param("endedAt", Timestamp.from(endedAt))
			.param("id", assignmentId)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("no ACCEPTED assignment " + assignmentId);
		}
		assignmentHistory(assignmentId, "ACCEPTED", "RELEASED", endedAt);
	}

	/** Records the assignments as present at the visit (as a check-in listing them does). */
	public void present(UUID occurrenceId, UUID... assignmentIds) {
		for (UUID assignmentId : assignmentIds) {
			this.jdbc.sql("""
					insert into fulfilment_attendance (id, market_id, visit_id, assignment_id, recorded_at, created_at)
					select :id, :market, v.id, :assignment, :now, :now from fulfilment_visits v
					where v.occurrence_id = :occurrence""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("assignment", assignmentId)
				.param("occurrence", occurrenceId)
				.param("now", Timestamp.from(this.clock.instant()))
				.update();
		}
	}

	/** Puts an occurrence in another status, continuing its history (test setup only). */
	/** The ACCEPTED booking request and the offer an agreement is made from (booking's rows, by SQL). */
	private void bookingRequest(UUID offerId, UUID payerCustomerId, @Nullable String recipient) {
		UUID requestId = UuidV7.next();
		int n = SEQUENCE.incrementAndGet() % 10_000_000;
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into service_requests (id, market_id, reference, customer_id, source, status, service_code,
				    recipient, version, created_at, updated_at)
				values (:id, :market, :reference, :customer, 'SELF_SERVICE', 'ACCEPTED', 'house-cleaning', :recipient, 0,
				    :now, :now)""")
			.param("id", requestId)
			.param("market", ETHIOPIA)
			.param("reference", "RE-" + String.format("%07d", n))
			.param("customer", payerCustomerId)
			.param("recipient", recipient)
			.param("now", now)
			.update();
		this.jdbc.sql("""
				insert into offers (id, market_id, reference, request_id, created_by_staff_id, changed_at, version,
				    created_at, updated_at)
				values (:id, :market, :reference, :request, :staff, :now, 0, :now, :now)""")
			.param("id", offerId)
			.param("market", ETHIOPIA)
			.param("reference", "OF-" + String.format("%07d", n))
			.param("request", requestId)
			.param("staff", UuidV7.next())
			.param("now", now)
			.update();
		this.offerIds.add(offerId);
	}

	/** Sets the provider's record status by SQL (for example SUSPENDED, with a fake reason). */
	public void providerStatus(UUID providerId, String status) {
		this.jdbc.sql("UPDATE providers SET status = :status, status_reason = 'test' WHERE id = :id")
			.param("status", status)
			.param("id", providerId)
			.update();
	}

	/** Puts the occurrence's agreement on a (fake) business account, as booking will for business requests. */
	public void onBusinessAccount(UUID occurrenceId) {
		this.jdbc
			.sql("UPDATE agreements SET business_account_id = :account"
					+ " WHERE id = (SELECT agreement_id FROM occurrences WHERE id = :id)")
			.param("account", UuidV7.next())
			.param("id", occurrenceId)
			.update();
	}

	public void status(UUID occurrenceId, OccurrenceStatus status) {
		OccurrenceStatus current = MarketScope.call(ETHIOPIA, () -> this.agreements.occurrence(occurrenceId)).status();
		this.jdbc.sql("UPDATE occurrences SET status = :status WHERE id = :id")
			.param("status", status.name())
			.param("id", occurrenceId)
			.update();
		MarketScope.run(ETHIOPIA,
				() -> this.transactions.executeWithoutResult(tx -> this.history.recordTransition(new StatusChange(
						SchedulingRecords.OCCURRENCE, occurrenceId, ETHIOPIA, current.name(), status.name(), "TEST_SETUP",
						STAFF, "test", "test setup", this.clock.instant()))));
	}

	/** A fake Addis Ababa address in the market's schema, at the Bole pin. */
	static Map<String, String> fakeAddress() {
		Map<String, String> address = new LinkedHashMap<>();
		address.put("landmark", "Example: behind the example building, blue gate");
		address.put("woreda", "Example 00");
		address.put("sub_city", "01a2a7ec-2203-7072-8f15-adc36221eb3e");
		address.put("city", "01a2a257-e902-720c-ae6b-21560f08ddbf");
		address.put("location", PIN_LATITUDE + "," + PIN_LONGITUDE);
		address.put("floor", "Example 0");
		return address;
	}

	public JdbcClient jdbc() {
		return this.jdbc;
	}

	/**
	 * Waits until the asynchronous event listeners about the test's agreements and occurrences have
	 * finished ({@link ListenerCompletion}), then deletes the rows, also when the wait failed. Without
	 * the wait a listener that commits after the test, such as the one recording a confirmed
	 * no-access visit's late cancellation and its shares, could insert rows between two deletes.
	 */
	public void deleteAll() {
		ListenerCompletion.thenCleanUp(this::awaitListeners, this::deleteRows);
	}

	private void awaitListeners() {
		ListenerCompletion.awaitFinished(this.jdbc, LISTENERS_TIMEOUT, this::agreementsAndOccurrences, () -> true);
	}

	/** The test's agreements and occurrences, which the events their listeners react to name. */
	private List<UUID> agreementsAndOccurrences() {
		List<UUID> ids = new ArrayList<>(this.agreementIds);
		ids.addAll(this.occurrenceIds);
		return ids;
	}

	private void deleteRows() {
		if (!this.occurrenceIds.isEmpty()) {
			Map<String, Object> ids = Map.of("ids", this.occurrenceIds);
			String visits = "(SELECT id FROM fulfilment_visits WHERE occurrence_id IN (:ids))";
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (:ids) OR target_id IN "
					+ "(SELECT id FROM fulfilment_gps_fixes WHERE visit_id IN " + visits + ")").params(ids).update();
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (SELECT id FROM invoices WHERE agreement_id IN "
					+ "(SELECT agreement_id FROM occurrences WHERE id IN (:ids)))").params(ids).update();
			this.jdbc.sql("DELETE FROM fulfilment_late_cancellation_shares WHERE late_cancellation_id IN "
					+ "(SELECT id FROM fulfilment_late_cancellations WHERE occurrence_id IN (:ids))").params(ids).update();
			this.jdbc.sql("DELETE FROM fulfilment_late_cancellations WHERE occurrence_id IN (:ids)").params(ids).update();
			String ratings = "(SELECT id FROM fulfilment_ratings WHERE occurrence_id IN (:ids))";
			for (String table : List.of("fulfilment_rating_summary_contributors", "fulfilment_rating_aspects",
					"fulfilment_rating_providers")) {
				this.jdbc.sql("DELETE FROM " + table + " WHERE rating_id IN " + ratings).params(ids).update();
			}
			this.jdbc.sql("DELETE FROM fulfilment_ratings WHERE occurrence_id IN (:ids)").params(ids).update();
			for (String table : List.of("fulfilment_no_access_reports", "fulfilment_attendance",
					"fulfilment_check_in_attempts", "fulfilment_check_ins",
					"fulfilment_gps_fixes", "fulfilment_visit_alerts", "fulfilment_visit_notes")) {
				this.jdbc.sql("DELETE FROM " + table + " WHERE visit_id IN " + visits).params(ids).update();
			}
			this.jdbc.sql("DELETE FROM fulfilment_idempotency_keys WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM fulfilment_visits WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM assignments WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM assignment_staffing_slots WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM assignment_staffing_records WHERE id IN (:ids)").params(ids).update();
		}
		this.jdbc.sql("DELETE FROM fulfilment_idempotency_keys WHERE occurrence_id IS NULL").update();
		this.jdbc.sql("DELETE FROM shared_timer WHERE action = :action")
			.param("action", FulfilmentIdempotency.PURGE_ACTION)
			.update();
		for (UUID agreementId : this.agreementIds) {
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id = :agreement OR target_id IN "
					+ "(SELECT id FROM occurrences WHERE agreement_id = :agreement)").params(ids).update();
			this.jdbc.sql("DELETE FROM change_requests WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		if (!this.offerIds.isEmpty()) {
			Map<String, Object> ids = Map.of("ids", this.offerIds);
			String requests = "SELECT request_id FROM offers WHERE id IN (:ids)";
			List<UUID> requestIds = this.jdbc.sql(requests).params(ids).query(UUID.class).list();
			this.jdbc.sql("DELETE FROM offers WHERE id IN (:ids)").params(ids).update();
			if (!requestIds.isEmpty()) {
				this.jdbc.sql("DELETE FROM service_requests WHERE id IN (:ids)").param("ids", requestIds).update();
			}
			this.offerIds.clear();
		}
		if (!this.providerIds.isEmpty()) {
			this.jdbc.sql("DELETE FROM fulfilment_rating_summary_contributors WHERE provider_id IN (:ids)")
				.param("ids", this.providerIds)
				.update();
			this.jdbc.sql("DELETE FROM fulfilment_rating_summaries WHERE provider_id IN (:ids)")
				.param("ids", this.providerIds)
				.update();
			this.jdbc.sql("DELETE FROM shared_timer WHERE action = :action AND target_id IN (:ids)")
				.param("action", RatingSummaries.ACTION)
				.param("ids", this.providerIds)
				.update();
			this.jdbc.sql("DELETE FROM providers WHERE id IN (:ids)").param("ids", this.providerIds).update();
		}
		this.agreementIds.clear();
		this.occurrenceIds.clear();
		this.providerIds.clear();
	}

}
