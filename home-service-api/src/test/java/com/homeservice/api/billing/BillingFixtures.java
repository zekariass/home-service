package com.homeservice.api.billing;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Test data for the billing integration tests: agreements in the seeded Ethiopia market, made
 * through the scheduling module's published API (no policies: none is needed for billing), and the
 * clean-up of the rows a test made.
 * <p>
 * <b>Every price here is illustrative</b> (Design §5.2), chosen to exercise the rules. Issued
 * invoices, credit notes and payment allocations cannot be deleted (the database refuses), so tests
 * use fresh agreements and compare relative to what they made.
 */
public final class BillingFixtures {

	/** The seeded Ethiopia market (markets module migrations). */
	public static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	public static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** The seeded Uganda market (markets module migrations), whose currency, UGX, has no decimals. */
	public static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	public static final ZoneId KAMPALA = ZoneId.of("Africa/Kampala");

	/** Illustrative price of one visit in Uganda. */
	public static final Money UGANDA_VISIT_PRICE = Money.of("85000", "UGX");

	/** The payer of the fixtures' agreements (a fake ID). */
	public static final UUID PAYER = UUID.fromString("01a2a257-0000-7000-8000-0000000b111e");

	/** Another payer (a fake ID). */
	public static final UUID OTHER_PAYER = UUID.fromString("01a2a257-0000-7000-8000-0000000b222e");

	public static final Actor CUSTOMER = Actor.customer(PAYER.toString());

	public static final Actor STAFF = Actor.staff("staff-test-finance");

	public static final Actor GATEWAY = Actor.gateway("fake-gateway");

	/** Illustrative price of one visit. */
	public static final Money VISIT_PRICE = Money.of("1250.00", "ETB");

	/** Illustrative monthly fee of a placement. */
	public static final Money MONTHLY_FEE = Money.of("9000.00", "ETB");

	/** How long the clean-up waits for the event listeners of a test's records to finish. */
	private static final Duration LISTENERS_TIMEOUT = Duration.ofSeconds(30);

	private final AgreementService agreements;

	private final JdbcClient jdbc;

	private final List<UUID> agreementIds = new ArrayList<>();

	public BillingFixtures(AgreementService agreements, JdbcClient jdbc) {
		this.agreements = agreements;
		this.jdbc = jdbc;
	}

	public static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	public static void inEthiopia(Runnable operation) {
		MarketScope.run(ETHIOPIA, operation);
	}

	public static <T> T inUganda(Supplier<T> operation) {
		return MarketScope.call(UGANDA, operation);
	}

	/** A one-time order of one 4-hour visit at 09:00 on {@code date}. */
	public AgreementView oneTimeOrder(LocalDate date, UUID payer) {
		return create(new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, payer, UuidV7.next(), null,
				policyKey(), ADDIS_ABABA, new ScheduleRule.OneTime(date, LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null));
	}

	/** A one-time order in Uganda of one 4-hour visit at 09:00 on {@code date}, at {@link #UGANDA_VISIT_PRICE}. */
	public AgreementView oneTimeOrderInUganda(LocalDate date) {
		NewAgreement agreement = new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, UuidV7.next(),
				null, policyKey(), KAMPALA, new ScheduleRule.OneTime(date, LocalTime.of(9, 0), Duration.ofHours(4)),
				UGANDA_VISIT_PRICE, null);
		AgreementView created = inUganda(
				() -> this.agreements.createFromAcceptedOffer(agreement, Actor.customer(PAYER.toString()), "customer-app"));
		this.agreementIds.add(created.id());
		return created;
	}

	/** A recurring plan on Monday, Wednesday and Friday at 09:00, from {@code startsOn} for {@code weeks} weeks. */
	public AgreementView plan(LocalDate startsOn, int weeks) {
		return create(new NewAgreement(UuidV7.next(), 1, AgreementKind.RECURRING_PLAN, PAYER, UuidV7.next(), null,
				policyKey(), ADDIS_ABABA,
				new ScheduleRule.Weekly(startsOn, startsOn.plusWeeks(weeks).minusDays(1),
						EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), LocalTime.of(9, 0),
						Duration.ofHours(4), 1),
				VISIT_PRICE, null));
	}

	/** An open-ended live-out placement, Monday to Saturday 08:00 to 17:00. */
	public AgreementView placement(LocalDate startsOn) {
		return create(new NewAgreement(UuidV7.next(), 1, AgreementKind.PLACEMENT, PAYER, UuidV7.next(), null,
				policyKey(), ADDIS_ABABA,
				new ScheduleRule.Weekly(startsOn, null, EnumSet.complementOf(EnumSet.of(DayOfWeek.SUNDAY)),
						LocalTime.of(8, 0), Duration.ofHours(9), 1),
				MONTHLY_FEE, null));
	}

	private AgreementView create(NewAgreement agreement) {
		AgreementView created = inEthiopia(() -> this.agreements.createFromAcceptedOffer(agreement,
				Actor.customer(agreement.payerCustomerId().toString()), "customer-app"));
		this.agreementIds.add(created.id());
		return created;
	}

	/** A key no published policy uses: billing needs none. */
	private static String policyKey() {
		return "test-billing-" + UuidV7.next();
	}

	/**
	 * Deletes the agreements the test made with their rows, and every timer of them, of their
	 * billing schedules and of their invoices, so no timer fires in a later test. Invoices, credit
	 * notes, payment allocations and billing schedules stay (the first three cannot be deleted).
	 * <p>
	 * First it waits for the asynchronous listeners of every event about these agreements and
	 * their invoices to finish ({@link ListenerCompletion}). A test can end while one still runs:
	 * settling an invoice makes {@code InvoiceTimerCancellation} cancel its timers and
	 * {@code AgreementActivation} confirm the agreement after the commit. Deleting their rows
	 * meanwhile deadlocked on the timer rows, or made the listener fail on a missing agreement. If a
	 * listener failed or the wait timed out, it still deletes, and then rethrows.
	 */
	public void deleteCreated() {
		ListenerCompletion.thenCleanUp(this::awaitListeners, this::deleteRows);
	}

	private void deleteRows() {
		for (UUID agreementId : this.agreementIds) {
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("""
					DELETE FROM shared_timer WHERE target_id = :agreement
					   OR target_id IN (SELECT id FROM billing_schedules WHERE agreement_id = :agreement)
					   OR target_id IN (SELECT id FROM invoices WHERE agreement_id = :agreement)
					   OR target_id IN (SELECT id FROM change_requests WHERE agreement_id = :agreement)
					""").params(ids).update();
			// The payment reminders' links (PaymentReminderNotices), with their expiry timers.
			// (Not a link a payment attempt went through: PaymentFixtures removes those with their attempts.)
			String links = "SELECT id FROM payment_links WHERE invoice_id IN (SELECT id FROM invoices WHERE agreement_id = :agreement)"
					+ " AND origin = 'PAYMENT_REMINDER'"
					+ " AND id NOT IN (SELECT payment_link_id FROM payment_attempts WHERE payment_link_id IS NOT NULL)";
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (" + links + ")").params(ids).update();
			this.jdbc.sql("DELETE FROM payment_idempotency_keys WHERE payment_link_id IN (" + links + ")")
				.params(ids)
				.update();
			this.jdbc.sql("DELETE FROM payment_links WHERE id IN (" + links + ")").params(ids).update();
			this.jdbc.sql("UPDATE billing_schedules SET next_issue_at = NULL, ended_at = now() "
					+ "WHERE agreement_id = :agreement AND ended_at IS NULL").params(ids).update();
			this.jdbc.sql("DELETE FROM change_requests WHERE agreement_id = :agreement").params(ids).update();
			deleteHeldVisitCredits(ids);
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		this.agreementIds.clear();
	}

	/**
	 * The service credit promotions granted for the agreement's visits that an unpaid hold took away
	 * (HELD_VISIT, Plan P1.R1-3), their expiry timers, and the payer's credit account once it has no
	 * grant left. Their status history stays (append-only).
	 */
	private void deleteHeldVisitCredits(Map<String, Object> ids) {
		String grants = "SELECT id FROM service_credit_grants WHERE source = 'HELD_VISIT'"
				+ " AND source_reference IN (SELECT id FROM occurrences WHERE agreement_id = :agreement)";
		List<UUID> customers = this.jdbc.sql("SELECT DISTINCT customer_id FROM service_credit_grants WHERE id IN ("
				+ grants + ")").params(ids).query(UUID.class).list();
		if (customers.isEmpty()) {
			return;
		}
		this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (" + grants + ")").params(ids).update();
		this.jdbc.sql("DELETE FROM service_credit_grants WHERE id IN (" + grants + ")").params(ids).update();
		this.jdbc.sql("""
				DELETE FROM service_credit_accounts a WHERE a.customer_id IN (:customers)
				  AND NOT EXISTS (SELECT 1 FROM service_credit_grants g WHERE g.account_id = a.id)""")
			.param("customers", customers)
			.update();
	}

	private void awaitListeners() {
		ListenerCompletion.awaitFinished(this.jdbc, LISTENERS_TIMEOUT, this::agreementsAndInvoices, () -> true);
	}

	/** The test's agreements and their invoices, which the events of their listeners name. */
	private List<UUID> agreementsAndInvoices() {
		List<UUID> ids = new ArrayList<>(this.agreementIds);
		for (UUID agreementId : this.agreementIds) {
			ids.addAll(this.jdbc.sql("SELECT id FROM invoices WHERE agreement_id = :agreement")
				.param("agreement", agreementId)
				.query(UUID.class)
				.list());
		}
		return ids;
	}

}
