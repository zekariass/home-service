package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;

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

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.scheduling.agreement.AgreementEvent;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.NewJobDetails;
import com.homeservice.api.scheduling.agreement.NewServiceLocation;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Occurrences to staff, in the seeded Ethiopia market: one-time house-cleaning orders made through
 * scheduling's published service, with a fake service address at the Bole pin, made ACTIVE as
 * staff confirming the payment would. Also publishes an ILLUSTRATIVE pay book under the key the
 * test profile uses, if none is in force. {@link #deleteAll} removes the agreements, their
 * occurrences, the staffing records and the assignments a test made, with their timers; the status
 * history, the AuditLog and the pay-book versions are kept for good, as everywhere.
 */
final class StaffingTestData {

	static final UUID ETHIOPIA = AssignmentTestData.ETHIOPIA;

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final Actor STAFF = Actor.staff("01a2b000-0000-7000-8000-0000000c1b01");

	/** ILLUSTRATIVE: an hourly rate, a level-2 rate and a transport allowance (Design §5.2). */
	static final String PAY_BOOK = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "senior-hourly", "type": "HOURLY_RATE", "rate": "80.00",
			    "when": {"certificationLevels": ["level-2"]}},
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "public-holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "1.5"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"}]}
			""";

	private static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-test-pay-maker"), "test");

	private static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-test-pay-checker"), "test");

	final AssignmentTestData providers;

	private final AgreementService agreements;

	private final ConfigVersions versions;

	private final List<ConfigType> configTypes;

	private final PayRuleService payRules;

	private final AssignmentProperties properties;

	private final JdbcClient jdbc;

	private final List<UUID> agreementIds = new ArrayList<>();

	private final List<UUID> occurrenceIds = new ArrayList<>();

	@SuppressWarnings("unchecked")
	StaffingTestData(ApplicationContext context) {
		this.providers = new AssignmentTestData(context);
		this.agreements = context.getBean(AgreementService.class);
		this.versions = context.getBean(ConfigVersions.class);
		this.configTypes = context.getBeanProvider(ConfigType.class).orderedStream().toList();
		this.payRules = context.getBean(PayRuleService.class);
		this.properties = context.getBean(AssignmentProperties.class);
		this.jdbc = context.getBean(JdbcClient.class);
	}

	/** An eligible cleaner (level-2, covering Bole) whose home is {@code eastMeters} east of the Bole pin. */
	UUID cleaner(String firstName, double eastMeters, Instant now) {
		return this.providers.provider(AssignmentTestData.cleaner(firstName,
				AssignmentTestData.offset(AssignmentTestData.BOLE_PIN, 0, eastMeters)), now);
	}

	/** Publishes the illustrative pay book under the test profile's key unless a version is in force. */
	void ensurePayBook(Instant now) {
		String key = this.properties.market("ET").offers().payBookKey();
		if (MarketScope.call(ETHIOPIA, () -> this.payRules.activeAt(key, now)).isPresent()) {
			return;
		}
		ConfigType type = this.configTypes.stream()
			.filter(candidate -> candidate.name().equals("ledger.pay-book"))
			.findFirst()
			.orElseThrow();
		ConfigVersion draft = MarketScope.call(ETHIOPIA, () -> this.versions.createDraft(type, key,
				ConfigContent.parse(PAY_BOOK), "illustrative values for tests", MAKER));
		MarketScope.run(ETHIOPIA,
				() -> this.versions.submitForApproval(type, draft.id(), null, MAKER));
		ConfigVersion approved = MarketScope.call(ETHIOPIA, () -> this.versions.approve(type, draft.id(), CHECKER));
		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
	}

	/** An ACTIVE one-time house-cleaning order on {@code date} from {@code start}, and its occurrence's ID. */
	UUID occurrence(LocalDate date, LocalTime start, Duration length) {
		return occurrence(date, start, length, true);
	}

	/** As {@link #occurrence(LocalDate, LocalTime, Duration)}, left AWAITING_PAYMENT unless {@code paid}. */
	UUID occurrence(LocalDate date, LocalTime start, Duration length, boolean paid) {
		return occurrence(date, start, length, paid, null, null);
	}

	/**
	 * As {@link #occurrence(LocalDate, LocalTime, Duration)}, with the job card the booking recorded:
	 * the first name of the person at home and the customer's notes (fake values only).
	 */
	UUID occurrence(LocalDate date, LocalTime start, Duration length, boolean paid, @Nullable String recipientFirstName,
			@Nullable String customerNotes) {
		return occurrence("house-cleaning", UuidV7.next(), date, start, length, paid, recipientFirstName,
				customerNotes);
	}

	/** As above, of another service, for the household (the recipient customer) given. */
	UUID occurrence(String serviceCode, UUID recipientCustomerId, LocalDate date, LocalTime start, Duration length,
			boolean paid, @Nullable String recipientFirstName, @Nullable String customerNotes) {
		NewAgreement order = new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, UuidV7.next(),
				recipientCustomerId, null, "test-" + UuidV7.next(), ADDIS_ABABA,
				new ScheduleRule.OneTime(date, start, length), Money.of("1250.00", "ETB"), null,
				new NewServiceLocation(fakeAddress(), AssignmentTestData.BOLE),
				new NewJobDetails(serviceCode, "deep", recipientFirstName, customerNotes));
		AgreementView agreement = MarketScope.call(ETHIOPIA,
				() -> this.agreements.createFromAcceptedOffer(order, STAFF, "test"));
		this.agreementIds.add(agreement.id());
		if (paid) {
			MarketScope.run(ETHIOPIA, () -> this.agreements.transition(agreement.id(), AgreementEvent.CONFIRM_PAYMENT,
					STAFF, "test", null));
		}
		UUID occurrenceId = MarketScope.call(ETHIOPIA, () -> this.agreements.occurrences(agreement.id()))
			.getFirst()
			.id();
		this.occurrenceIds.add(occurrenceId);
		return occurrenceId;
	}

	/** Puts an occurrence in another status, as fulfilment's transition would (test setup only). */
	void occurrenceStatus(UUID occurrenceId, OccurrenceStatus status) {
		this.jdbc.sql("UPDATE occurrences SET status = :status WHERE id = :id")
			.param("status", status.name())
			.param("id", occurrenceId)
			.update();
	}

	/** Whether scheduling's assignment lock is on the occurrence. */
	boolean assignedLock(UUID occurrenceId) {
		return this.jdbc.sql("SELECT count(*) FROM occurrence_locks WHERE occurrence_id = :id AND reason = 'ASSIGNED'")
			.param("id", occurrenceId)
			.query(Long.class)
			.single() > 0;
	}

	/** A fake Addis Ababa address in the market's schema, at the Bole pin. */
	static Map<String, String> fakeAddress() {
		GeoPoint pin = AssignmentTestData.BOLE_PIN;
		Map<String, String> address = new LinkedHashMap<>();
		address.put("landmark", "Example: behind the example building, blue gate");
		address.put("woreda", "Example 00");
		address.put("sub_city", "01a2a7ec-2203-7072-8f15-adc36221eb3e");
		address.put("city", "01a2a257-e902-720c-ae6b-21560f08ddbf");
		address.put("location", pin.latitude() + "," + pin.longitude());
		address.put("floor", "Example 0");
		return address;
	}

	void deleteAll() {
		// A lead's acceptance or release moves the occurrence (the lead rows), and fulfilment opens or
		// touches its visit record from that event: wait for it, then remove the visit as well.
		List<UUID> occurrences = List.copyOf(this.occurrenceIds);
		ListenerCompletion.thenCleanUp(() -> ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30),
				() -> occurrences, () -> true), this::deleteRows);
	}

	private void deleteRows() {
		if (!this.occurrenceIds.isEmpty()) {
			Map<String, Object> ids = Map.of("ids", this.occurrenceIds);
			String visits = "(SELECT id FROM fulfilment_visits WHERE occurrence_id IN (:ids))";
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (:ids)").params(ids).update();
			for (String table : List.of("fulfilment_visit_alerts", "fulfilment_visit_notes")) {
				this.jdbc.sql("DELETE FROM " + table + " WHERE visit_id IN " + visits).params(ids).update();
			}
			this.jdbc.sql("DELETE FROM fulfilment_visits WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("""
					DELETE FROM shared_timer WHERE target_id IN (SELECT id FROM assignments WHERE occurrence_id IN (:ids))
					""").params(ids).update();
			this.jdbc.sql("""
					DELETE FROM assignment_idempotency_keys
					WHERE assignment_id IN (SELECT id FROM assignments WHERE occurrence_id IN (:ids))""")
				.params(ids)
				.update();
			this.jdbc.sql("""
					DELETE FROM assignment_pay_lines
					WHERE assignment_id IN (SELECT id FROM assignments WHERE occurrence_id IN (:ids))""")
				.params(ids)
				.update();
			// The providers told that a visit was removed from their work (VisitRemovedNotices).
			String removedNotices = """
					SELECT id FROM notifications WHERE notification_type = 'assignment.visit-removed'
					  AND recipient_id IN (SELECT provider_id FROM assignments WHERE occurrence_id IN (:ids))""";
			this.jdbc.sql("DELETE FROM notification_deliveries WHERE notification_id IN (" + removedNotices + ")")
				.params(ids)
				.update();
			this.jdbc.sql("DELETE FROM notifications WHERE id IN (" + removedNotices + ")").params(ids).update();
			this.jdbc.sql("DELETE FROM assignments WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM assignment_staffing_slots WHERE occurrence_id IN (:ids)").params(ids).update();
			this.jdbc.sql("DELETE FROM assignment_staffing_records WHERE id IN (:ids)").params(ids).update();
		}
		this.jdbc.sql("DELETE FROM assignment_idempotency_keys WHERE assignment_id IS NULL").update();
		this.jdbc.sql("DELETE FROM shared_timer WHERE action = :action")
			.param("action", AssignmentIdempotency.PURGE_ACTION)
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
		this.agreementIds.clear();
		this.occurrenceIds.clear();
		this.providers.deleteAll();
	}

}
