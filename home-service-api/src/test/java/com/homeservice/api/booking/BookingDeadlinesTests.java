package com.homeservice.api.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.homeservice.api.billing.BillingRefusedException;
import com.homeservice.api.billing.InvoiceNumberingNotConfiguredException;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * The deadlines and refusals booking works out on its own: the payment deadline shown at
 * acceptance (Q11), the first visit an offer's expiry is capped at, and how scheduling's and
 * billing's refusals reach the API.
 */
class BookingDeadlinesTests {

	static final ZoneId ADDIS = ZoneId.of("Africa/Addis_Ababa");

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Test
	void thePaymentDeadlineIsTheEarlierOfTheExpiryAndTheInvoicesDueTime() {
		Instant expiresAt = NOW.plus(Duration.ofHours(24));

		assertThat(OfferService.paymentDueBy(expiresAt, expiresAt.minusSeconds(3600)))
			.isEqualTo(expiresAt.minusSeconds(3600));
		assertThat(OfferService.paymentDueBy(expiresAt, expiresAt.plusSeconds(3600))).isEqualTo(expiresAt);
		assertThat(OfferService.paymentDueBy(expiresAt, null)).isEqualTo(expiresAt);
	}

	@Test
	void aOneTimeVisitStartsAtItsDateAndTime() {
		ScheduleRule visit = new ScheduleRule.OneTime(LocalDate.of(2033, 5, 3), LocalTime.of(8, 0), Duration.ofHours(4));

		assertThat(OfferService.firstVisitStart(visit, ADDIS, NOW)).isEqualTo(Instant.parse("2033-05-03T05:00:00Z"));
		assertThat(OfferService.firstVisitStart(visit, ADDIS, Instant.parse("2033-05-03T05:00:00Z"))).isNull();
	}

	@Test
	void aWeeklyScheduleStartsAtItsFirstSlotStillAhead() {
		// Mondays and Thursdays at 08:00 from today; today's slot has passed, so Thursday's is first.
		ScheduleRule weekly = new ScheduleRule.Weekly(LocalDate.of(2033, 5, 2), null,
				Set.of(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), LocalTime.of(8, 0), Duration.ofHours(4), 1);

		assertThat(OfferService.firstVisitStart(weekly, ADDIS, NOW)).isEqualTo(Instant.parse("2033-05-05T05:00:00Z"));
	}

	@Test
	void aVisitThatStartedDuringAcceptanceIsAConflictNotAServerError() {
		ScheduleRule visit = new ScheduleRule.OneTime(LocalDate.of(2033, 5, 2), LocalTime.of(9, 0), Duration.ofHours(4));
		Clock atStart = Clock.fixed(NOW, ZoneOffset.UTC);

		assertThatThrownBy(() -> AgreementCreation.agreed(() -> {
			throw new IllegalArgumentException("A one-time order's visit must start in the future");
		}, visit, ADDIS, atStart)).isInstanceOfSatisfying(BookingStateConflictException.class,
				ex -> assertThat(ex.reason()).isEqualTo("schedule in-the-past"));

		Clock before = Clock.fixed(NOW.minusSeconds(60), ZoneOffset.UTC);
		assertThatThrownBy(() -> AgreementCreation.agreed(() -> {
			throw new IllegalArgumentException("another problem");
		}, visit, ADDIS, before)).isExactlyInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void billingsRefusalsAreAConflictOrUnavailable() {
		assertThatThrownBy(() -> AgreementCreation.billed(() -> {
			throw new BillingRefusedException(BillingRefusedException.Reason.ZERO_TOTAL, "nothing to charge");
		})).isInstanceOfSatisfying(BookingStateConflictException.class,
				ex -> assertThat(ex.reason()).isEqualTo("billing zero-total"));
		assertThatThrownBy(() -> AgreementCreation.billed(() -> {
			throw new InvoiceNumberingNotConfiguredException("invoice");
		})).isInstanceOf(BookingUnavailableException.class);
	}

}
