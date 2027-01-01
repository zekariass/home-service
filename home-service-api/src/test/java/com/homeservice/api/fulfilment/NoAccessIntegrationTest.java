package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.OccurrenceTeamChanged;
import com.homeservice.api.fulfilment.persistence.LateCancellationQueries;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatusChanged;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * No-access reports (P1.E1b; fulfilment.yaml reportMyVisitNoAccess, decideAdminNoAccessReport, the
 * no-access report table, LATE SKIP AND NO ACCESS; Design §7.5, §8.5): the lead reports from
 * {@code noAccessReportAfter} (the test profile's ILLUSTRATIVE 15 minutes) after the start until the
 * check-in window closes, one PENDING report at a time; staff confirm (NO_ACCESS, and a finance alert
 * that charges nothing) or reject; the system withdraws a PENDING report when the lead checks in, is
 * no longer the lead, or the occurrence ends.
 */
@IntegrationTest
class NoAccessIntegrationTest {

	/** Wednesday 1 June 2033, 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2033-06-01T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b01");

	static final UUID OTHER_STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b02");

	@Autowired
	LateCancellationQueries lateCancellations;

	@Autowired
	ApplicationContext context;

	@Autowired
	ProviderVisitService providerVisits;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	CustomerVisitService customerVisits;

	@Autowired
	AgreementService agreements;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	FulfilmentTestData data;

	UUID customer;

	UUID occurrence;

	UUID leadAccount;

	UUID helperAccount;

	FulfilmentTestData.Team team;

	@BeforeEach
	void setUp() {
		this.data = new FulfilmentTestData(this.context);
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		this.customer = UuidV7.next();
		this.leadAccount = UuidV7.next();
		this.helperAccount = UuidV7.next();
		UUID lead = this.data.provider(this.leadAccount, "Lead");
		UUID helper = this.data.provider(this.helperAccount, "Helper");
		this.occurrence = this.data.occurrence(this.customer, this.customer, START, LENGTH);
		this.team = this.data.team(this.occurrence, lead, helper);
		this.data.confirm(this.occurrence);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void theLeadReportsOnlyFromTheNoAccessTimeUntilTheWindowCloses() {
		at(START.plus(Duration.ofMinutes(14)));
		assertThat(view().allowedActions()).doesNotContain(VisitAction.REPORT_NO_ACCESS);
		assertThatThrownBy(() -> report(key())).isInstanceOf(CheckInWindowException.class);
		assertThat(reports()).isEmpty();

		at(START.plus(LENGTH).plusSeconds(1));
		assertThatThrownBy(() -> report(key())).isInstanceOf(CheckInWindowException.class);
		assertThat(reports()).isEmpty();

		at(START.plus(Duration.ofMinutes(15)));
		assertThat(view().allowedActions()).contains(VisitAction.REPORT_NO_ACCESS);
		ProviderVisitView reported = report(key());
		assertThat(reported.occurrenceStatus()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(reported.noAccessReport()).isNotNull();
		assertThat(reported.noAccessReport().reason()).isEqualTo(NoAccessReason.NO_ONE_HOME);
		assertThat(reported.noAccessReport().decision()).isEqualTo(NoAccessReportStatus.PENDING);
		assertThat(reported.allowedActions()).doesNotContain(VisitAction.REPORT_NO_ACCESS)
			.contains(VisitAction.CHECK_IN);
		assertThat(alerts()).containsEntry("NO_ACCESS_REPORTED", "OPEN");
	}

	@Test
	void aHelperCannotReport() {
		at(START.plus(Duration.ofMinutes(20)));
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.reportNoAccess(this.helperAccount, this.occurrence,
				NoAccessReason.NO_ONE_HOME, null, null, null, key(), path())))
			.isInstanceOf(NotVisitLeadException.class);
		assertThat(reports()).isEmpty();
	}

	@Test
	void onlyOneReportIsPendingAtATimeAndTheSameKeyAnswersTheSame() {
		at(START.plus(Duration.ofMinutes(20)));
		String key = key();
		ProviderVisitView first = report(key);
		// A retry with the same key and body is the stored answer, not a second report.
		assertThat(report(key).noAccessReport()).isEqualTo(first.noAccessReport());
		assertThatThrownBy(() -> report(key())).isInstanceOf(FulfilmentStateConflictException.class);
		assertThat(reports()).containsExactly("PENDING");
	}

	@Test
	void theReportsGpsFixIsStoredAsEvidence() {
		at(START.plus(Duration.ofMinutes(20)));
		ProviderCheckIn.GpsFix fix = new ProviderCheckIn.GpsFix(8.99512345, 38.80087654, 12.4,
				START.plus(Duration.ofMinutes(19)));
		inMarket(() -> this.providerVisits.reportNoAccess(this.leadAccount, this.occurrence, NoAccessReason.ENTRY_REFUSED,
				fix, "Gate locked", null, key(), path()));
		StaffVisitView staff = inMarket(() -> this.staffVisits.get(this.occurrence));
		assertThat(staff.noAccessReports()).singleElement().satisfies(report -> {
			assertThat(report.reason()).isEqualTo(NoAccessReason.ENTRY_REFUSED);
			assertThat(report.note()).isEqualTo("Gate locked");
			assertThat(report.gps()).isNotNull();
			assertThat(report.decision()).isEqualTo(NoAccessReportStatus.PENDING);
		});
		assertThat(this.data.jdbc()
			.sql("SELECT source FROM fulfilment_gps_fixes WHERE visit_id = (SELECT id FROM fulfilment_visits "
					+ "WHERE occurrence_id = :id)")
			.param("id", this.occurrence)
			.query(String.class)
			.list()).containsExactly("NO_ACCESS_REPORT");
	}

	@Test
	void staffConfirmingMovesTheOccurrenceToNoAccessAndChargesTheNoAccessFee() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		long version = inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		StaffVisitView confirmed = inMarket(() -> this.staffVisits.decideNoAccess(this.occurrence, version,
				NoAccessDecision.CONFIRM, "Customer did not answer", STAFF_USER));
		assertThat(confirmed.occurrenceStatus()).isEqualTo(OccurrenceStatus.NO_ACCESS);
		assertThat(confirmed.noAccessReports()).singleElement().satisfies(report -> {
			assertThat(report.decision()).isEqualTo(NoAccessReportStatus.CONFIRMED);
			assertThat(report.decidedByStaffId()).isEqualTo(STAFF_USER);
		});
		assertThat(alerts()).containsEntry("NO_ACCESS_REPORTED", "RESOLVED")
			.containsEntry("NO_ACCESS_CHARGE_UNDECIDED", "OPEN");
		assertThat(outcome("NO_ACCESS_REPORTED")).isEqualTo("NO_ACCESS_CONFIRMED");
		// D7: the customer pays the market's share of the visit's price (ILLUSTRATIVE 100% of ETB
		// 1250.00), invoiced once after the decision commits; the team's test pay book version cannot
		// pay here, so both providers' shares are recorded as not paid.
		UUID agreement = inMarket(() -> this.agreements.occurrence(this.occurrence)).agreementId();
		await().atMost(Duration.ofSeconds(30))
			.until(() -> inMarket(() -> this.lateCancellations.findNoAccess(this.occurrence)).isPresent());
		assertThat(inMarket(() -> this.lateCancellations.findNoAccess(this.occurrence))).hasValueSatisfying(row -> {
			assertThat(row.kind()).isEqualTo("NO_ACCESS");
			assertThat(row.changeRequestId()).isNull();
			assertThat(row.fee()).isEqualTo(Money.of("1250.00", "ETB"));
			assertThat(row.invoiceId()).isNotNull();
			assertThat(inMarket(() -> this.lateCancellations.shares(row.id())))
				.extracting(LateCancellationQueries.ShareRow::outcome)
				.hasSize(2)
				.doesNotContain("EARNING_RECORDED");
		});
		assertThat(this.data.jdbc()
			.sql("SELECT total_amount FROM invoices WHERE agreement_id = :agreement AND kind = 'ADDITIONAL'")
			.param("agreement", agreement)
			.query(java.math.BigDecimal.class)
			.list()).singleElement().satisfies(total -> assertThat(total).isEqualByComparingTo("1250.00"));

		// The staff user who confirmed it is not also its finance reviewer (Q1 placeholder).
		VisitAlertView finance = confirmed.alerts()
			.stream()
			.filter(alert -> alert.kind() == VisitAlertKind.NO_ACCESS_CHARGE_UNDECIDED)
			.findFirst()
			.orElseThrow();
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.resolveAlert(finance.id(), finance.lockVersion(),
				VisitAlertOutcome.FINANCE_REVIEWED, null, true, true, STAFF_USER)))
			.isInstanceOf(AccessNotPermittedException.class);
		VisitAlertView reviewed = inMarket(() -> this.staffVisits.resolveAlert(finance.id(), finance.lockVersion(),
				VisitAlertOutcome.FINANCE_REVIEWED, null, false, true, OTHER_STAFF_USER));
		assertThat(reviewed.status()).isEqualTo(VisitAlertStatus.RESOLVED);
	}

	@Test
	void staffRejectingLeavesTheOccurrenceAndTheLeadCanReportAgain() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		long version = inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		StaffVisitView rejected = inMarket(() -> this.staffVisits.decideNoAccess(this.occurrence, version,
				NoAccessDecision.REJECT, "Customer is home", STAFF_USER));
		assertThat(rejected.occurrenceStatus()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(outcome("NO_ACCESS_REPORTED")).isEqualTo("NO_ACCESS_REJECTED");
		assertThat(alerts()).doesNotContainKey("NO_ACCESS_CHARGE_UNDECIDED");
		assertThat(view().noAccessReport().decision()).isEqualTo(NoAccessReportStatus.REJECTED);
		assertThat(view().allowedActions()).contains(VisitAction.REPORT_NO_ACCESS);

		at(START.plus(Duration.ofMinutes(40)));
		report(key());
		assertThat(reports()).containsExactlyInAnyOrder("REJECTED", "PENDING");
		assertThat(view().noAccessReport().decision()).isEqualTo(NoAccessReportStatus.PENDING);
	}

	@Test
	void aDecisionWithoutAPendingReportOrWithAStaleVersionIsRefusedBeforeAnyWrite() {
		at(START.plus(Duration.ofMinutes(20)));
		long before = inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.decideNoAccess(this.occurrence, before,
				NoAccessDecision.CONFIRM, "No report", STAFF_USER)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		report(key());
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.decideNoAccess(this.occurrence, before,
				NoAccessDecision.CONFIRM, "Stale", STAFF_USER)))
			.isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
		assertThat(reports()).containsExactly("PENDING");
		assertThat(inMarket(() -> this.agreements.occurrence(this.occurrence)).status())
			.isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(notes()).isZero();
	}

	@Test
	void checkingInAfterAllWithdrawsThePendingReport() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		String code = inMarket(() -> this.customerVisits.checkInCode(this.customer, this.occurrence)).code();
		ProviderVisitView arrived = inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence,
				new ProviderCheckIn(CheckInMethod.CODE, code, null, null, Set.of(), null), key(),
				"/api/v1/provider/visits/" + this.occurrence + "/check-in"));
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(reports()).containsExactly("WITHDRAWN");
		assertThat(outcome("NO_ACCESS_REPORTED")).isEqualTo("NO_ACCESS_WITHDRAWN");
		// The report's history continues with the withdrawal, in the check-in's transaction.
		assertThat(reportHistory()).containsExactly("PENDING", "WITHDRAWN");
	}

	@Test
	void aVisitWithAPendingReportIsNotMarkedMissedUntilStaffDecideIt() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		long version = inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		assertThatThrownBy(() -> inMarket(
				() -> this.staffVisits.markMissed(this.occurrence, version, "No show", STAFF_USER)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThat(reports()).containsExactly("PENDING");
		assertThat(inMarket(() -> this.agreements.occurrence(this.occurrence)).status())
			.isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(notes()).isZero();

		// Decided first, the visit can be marked missed.
		StaffVisitView rejected = inMarket(() -> this.staffVisits.decideNoAccess(this.occurrence, version,
				NoAccessDecision.REJECT, "Customer is home", STAFF_USER));
		StaffVisitView missed = inMarket(
				() -> this.staffVisits.markMissed(this.occurrence, rejected.lockVersion(), "No show", STAFF_USER));
		assertThat(missed.occurrenceStatus()).isEqualTo(OccurrenceStatus.MISSED);
		assertThat(reports()).containsExactly("REJECTED");
	}

	@Test
	void aLeadWhoIsNoLongerTheLeadHasTheirReportWithdrawn() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		this.data.jdbc()
			.sql("UPDATE assignments SET status = 'RELEASED', ended_at = :at, end_reason = 'RELEASED_BY_STAFF' "
					+ "WHERE id = :id")
			.param("at", Timestamp.from(this.clock.instant()))
			.param("id", this.team.leadAssignmentId())
			.update();
		publish(new OccurrenceTeamChanged(UuidV7.next(), ETHIOPIA, this.occurrence, null));
		await().atMost(Duration.ofSeconds(30)).until(() -> reports().equals(List.of("WITHDRAWN")));
		assertThat(outcome("NO_ACCESS_REPORTED")).isEqualTo("NO_ACCESS_WITHDRAWN");
	}

	@Test
	void anOccurrenceThatEndsOtherwiseWithdrawsThePendingReport() {
		at(START.plus(Duration.ofMinutes(20)));
		report(key());
		UUID agreement = inMarket(() -> this.agreements.occurrence(this.occurrence)).agreementId();
		this.data.status(this.occurrence, OccurrenceStatus.CANCELLED);
		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreement, this.occurrence,
				OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.CANCELLED, null));
		await().atMost(Duration.ofSeconds(30)).until(() -> reports().equals(List.of("WITHDRAWN")));
	}

	// ---- Helpers ----

	private ProviderVisitView report(String key) {
		return inMarket(() -> this.providerVisits.reportNoAccess(this.leadAccount, this.occurrence,
				NoAccessReason.NO_ONE_HOME, null, null, null, key, path()));
	}

	private ProviderVisitView view() {
		return inMarket(() -> this.providerVisits.get(this.leadAccount, this.occurrence));
	}

	private String path() {
		return "/api/v1/provider/visits/" + this.occurrence + "/no-access-report";
	}

	private void at(Instant instant) {
		this.clock.fixAt(instant);
	}

	private <T> T inMarket(Supplier<T> action) {
		return MarketScope.call(ETHIOPIA, action::get);
	}

	private void publish(Object event) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(tx -> this.events.publishEvent(event)));
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	private List<String> reports() {
		return this.data.jdbc()
			.sql("SELECT r.status FROM fulfilment_no_access_reports r JOIN fulfilment_visits v ON v.id = r.visit_id "
					+ "WHERE v.occurrence_id = :id ORDER BY r.reported_at")
			.param("id", this.occurrence)
			.query(String.class)
			.list();
	}

	private List<String> reportHistory() {
		return this.data.jdbc()
			.sql("SELECT h.new_status FROM status_history h JOIN fulfilment_no_access_reports r ON r.id = h.record_id "
					+ "JOIN fulfilment_visits v ON v.id = r.visit_id WHERE v.occurrence_id = :id "
					+ "AND h.record_type = :type ORDER BY h.record_seq")
			.param("id", this.occurrence)
			.param("type", FulfilmentRecords.NO_ACCESS_REPORT)
			.query(String.class)
			.list();
	}

	private long notes() {
		return this.data.jdbc()
			.sql("SELECT count(*) FROM fulfilment_visit_notes n JOIN fulfilment_visits v ON v.id = n.visit_id "
					+ "WHERE v.occurrence_id = :id")
			.param("id", this.occurrence)
			.query(Long.class)
			.single();
	}

	private Map<String, String> alerts() {
		Map<String, String> alerts = new HashMap<>();
		this.data.jdbc()
			.sql("SELECT kind, status FROM fulfilment_visit_alerts WHERE occurrence_id = :id")
			.param("id", this.occurrence)
			.query((rs, row) -> Map.entry(rs.getString("kind"), rs.getString("status")))
			.list()
			.forEach(entry -> alerts.put(entry.getKey(), entry.getValue()));
		return alerts;
	}

	private String outcome(String kind) {
		return this.data.jdbc()
			.sql("SELECT outcome FROM fulfilment_visit_alerts WHERE occurrence_id = :id AND kind = :kind")
			.param("id", this.occurrence)
			.param("kind", kind)
			.query(String.class)
			.single();
	}

}
