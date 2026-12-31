package com.homeservice.api.assignment;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.context.ApplicationContext;

import com.homeservice.api.shared.market.MarketScope;

/** {@link AssignmentTestData} for tests in other packages (the web contract test). */
public final class AssignmentTestAccess {

	public static final UUID ETHIOPIA = AssignmentTestData.ETHIOPIA;

	/** Tuesday 3 May 2033, 10:00 to 12:00 in Addis Ababa. */
	public static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	public static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	private final AssignmentTestData data;

	private final ProviderHolds holds;

	private final StaffingTestData staffing;

	public AssignmentTestAccess(ApplicationContext context) {
		this.data = new AssignmentTestData(context);
		this.holds = context.getBean(ProviderHolds.class);
		this.staffing = new StaffingTestData(context);
	}

	/** An ACTIVE one-time house-cleaning order at the Bole pin, and its occurrence's ID ({@link StaffingTestData}). */
	public UUID occurrence(LocalDate date, LocalTime start, Duration length) {
		return this.staffing.occurrence(date, start, length);
	}

	/** As {@link #occurrence(LocalDate, LocalTime, Duration)}, with the fake first name of the person at home. */
	public UUID occurrence(LocalDate date, LocalTime start, Duration length, String recipientFirstName) {
		return this.staffing.occurrence(date, start, length, true, recipientFirstName, null);
	}

	/** Publishes the illustrative pay book of the tests unless one is in force. */
	public void ensurePayBook(Instant now) {
		this.staffing.ensurePayBook(now);
	}

	/** An eligible cleaner for {@link #occurrence}, removed with it. */
	public UUID cleanerForOccurrences(String firstName, double eastMeters, Instant now) {
		return this.staffing.cleaner(firstName, eastMeters, now);
	}

	/** An eligible cleaner whose home is {@code eastMeters} east of the Bole pin. */
	public UUID providerAtBole(String firstName, double eastMeters, Instant now) {
		return this.data.provider(
				AssignmentTestData.cleaner(firstName, AssignmentTestData.offset(AssignmentTestData.BOLE_PIN, 0, eastMeters)),
				now);
	}

	/** A cleaner without the TRAINING check. */
	public UUID ineligibleProviderAtBole(String firstName, double eastMeters, Instant now) {
		return this.data.provider(AssignmentTestData
			.cleaner(firstName, AssignmentTestData.offset(AssignmentTestData.BOLE_PIN, 0, eastMeters))
			.missingCheck(), now);
	}

	public void hold(UUID providerId, Instant startsAt, Instant endsAt, Instant expiresAt) {
		MarketScope.run(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, providerId, startsAt, endsAt, expiresAt));
	}

	/** A recorded REQUEST target at the Bole pin, standard tier. */
	public UUID requestTarget() {
		return this.data.requestTarget(AssignmentTestData.BOLE_PIN, AssignmentTestData.BOLE, "standard", null);
	}

	public void deleteAll() {
		this.staffing.deleteAll();
		this.data.deleteAll();
	}

}
