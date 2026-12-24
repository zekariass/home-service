package com.homeservice.api.communications.delivery;

import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TestEntities;
import com.homeservice.api.communications.channel.ChannelAdapters;
import com.homeservice.api.communications.channel.FakeEmailAdapter;
import com.homeservice.api.communications.channel.FakeInAppAdapter;
import com.homeservice.api.communications.channel.FakePushAdapter;
import com.homeservice.api.communications.channel.FakeSmsAdapter;
import com.homeservice.api.communications.channel.OutboundMessage;
import com.homeservice.api.communications.channel.SendResult;
import com.homeservice.api.communications.config.CommunicationsProperties;
import com.homeservice.api.communications.delivery.DeliveryAttempts.Outcome;
import com.homeservice.api.communications.directory.FakeRecipientDirectory;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.Timers;

/**
 * One attempt at a delivery, with the repository and transactions mocked and the fake adapters
 * counting every call: a delivery is sent at most once, unless its provider drops repeats.
 */
class DeliveryAttemptsTests {

	private static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");

	private final TestClock clock = new TestClock().fixAt(NOW);

	private final NotificationDeliveryRepository deliveries = mock();

	private final StatusHistory history = mock();

	private final Timers timers = mock();

	private final PlatformTransactionManager transactionManager = mock();

	private final FakeSmsAdapter sms = new FakeSmsAdapter();

	private final FakeInAppAdapter inApp = new FakeInAppAdapter();

	private final FakeRecipientDirectory directory = new FakeRecipientDirectory();

	private final CommunicationsProperties properties = new CommunicationsProperties();

	private final DeliveryAttempts attempts = new DeliveryAttempts(deliveries, new DeliveryTransitions(history, clock),
			new ChannelAdapters(List.of(sms, new FakePushAdapter(), new FakeEmailAdapter(), inApp)), directory, timers,
			properties, clock, transactionManager);

	private final Recipient customer = Recipient.customer(UuidV7.next());

	private final String smsAddress = FakeRecipientDirectory.addressOf(customer, NotificationChannel.SMS);

	private NotificationDeliveryEntity delivery;

	@BeforeEach
	void setUp() {
		given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
		NotificationEntity notification = TestEntities.notification(customer, "test.notice", NOW);
		delivery = stored(TestEntities.delivery(notification, NotificationChannel.SMS, NOW));
	}

	private NotificationDeliveryEntity stored(NotificationDeliveryEntity entity) {
		given(deliveries.findWithNotificationById(entity.getId())).willReturn(Optional.of(entity));
		given(deliveries.saveAndFlush(entity)).willReturn(entity);
		return entity;
	}

	private Outcome attempt() {
		return MarketScope.call(ETHIOPIA, () -> attempts.attempt(delivery.getId()));
	}

	@Test
	void aPendingDeliveryIsSentOnceWithItsIdAsTheIdempotencyKey() {
		assertThat(attempt()).isEqualTo(Outcome.SENT);

		List<OutboundMessage> calls = sms.callsTo(smsAddress);
		assertThat(calls).singleElement().satisfies(message -> {
			assertThat(message.idempotencyKey()).isEqualTo(delivery.getId());
			assertThat(message.body()).isEqualTo("Illustrative text");
		});
		assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.SENT);
		assertThat(delivery.getAttempts()).isOne();
		assertThat(delivery.getProviderMessageId()).isEqualTo("fake-" + delivery.getId());
		assertThat(delivery.getSentAt()).isEqualTo(NOW);
		assertThat(delivery.getBody()).as("the text is erased once sent").isNull();
		assertThat(delivery.getClaimedUntil()).isNull();
		ArgumentCaptor<StatusChange> change = ArgumentCaptor.forClass(StatusChange.class);
		verify(history).recordTransition(change.capture());
		assertThat(change.getValue().previousStatus()).isEqualTo("PENDING");
		assertThat(change.getValue().newStatus()).isEqualTo("SENT");
		assertThat(change.getValue().event()).isEqualTo("SEND_ACCEPTED");
		assertThat(change.getValue().recordType()).isEqualTo("communications.delivery");
	}

	@Test
	void aSecondAttemptAfterTheMessageWasSentSendsNothing() {
		attempt();

		assertThat(attempt()).isEqualTo(Outcome.ALREADY_DONE);

		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	@Test
	void anAttemptWhileAnotherSenderHoldsTheClaimSendsNothing() {
		delivery.claim(NOW.plusSeconds(60));

		assertThat(attempt()).isEqualTo(Outcome.IN_PROGRESS);

		assertThat(sms.callsTo(smsAddress)).isEmpty();
		assertThat(delivery.getAttempts()).isOne();
	}

	@Test
	void anAttemptThatLosesTheRaceForTheClaimSendsNothing() {
		given(deliveries.saveAndFlush(delivery))
			.willThrow(new ObjectOptimisticLockingFailureException(NotificationDeliveryEntity.class, delivery.getId()));

		assertThat(attempt()).isEqualTo(Outcome.IN_PROGRESS);

		assertThat(sms.callsTo(smsAddress)).isEmpty();
	}

	@Test
	void anExpiredClaimIsNotRepeatedWhenTheProviderDoesNotDropRepeats() {
		delivery.claim(NOW.minusSeconds(1));

		assertThat(attempt()).isEqualTo(Outcome.FAILED);

		assertThat(sms.callsTo(smsAddress)).isEmpty();
		assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
		assertThat(delivery.getFailureReason()).isEqualTo("outcome-unknown");
		assertThat(delivery.getBody()).isNull();
	}

	@Test
	void anExpiredClaimIsRepeatedWithTheSameKeyWhenTheProviderDropsRepeats() {
		sms.setDeduplicatesRepeats(true);
		delivery.claim(NOW.minusSeconds(1));

		assertThat(attempt()).isEqualTo(Outcome.SENT);

		assertThat(sms.callsTo(smsAddress)).singleElement()
			.satisfies(message -> assertThat(message.idempotencyKey()).isEqualTo(delivery.getId()));
		assertThat(delivery.getAttempts()).isEqualTo(2);
	}

	@Test
	void aTemporaryFailureSchedulesARetryTimerInTheMarket() {
		sms.script(smsAddress, SendResult.temporaryFailure("rate-limited"));

		assertThat(attempt()).isEqualTo(Outcome.RETRY_SCHEDULED);

		assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.RETRYING);
		assertThat(delivery.getFailureReason()).isEqualTo("rate-limited");
		assertThat(delivery.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
		assertThat(delivery.getBody()).as("kept for the retry").isNotNull();
		ArgumentCaptor<TimerRequest> timer = ArgumentCaptor.forClass(TimerRequest.class);
		verify(timers).schedule(timer.capture());
		assertThat(timer.getValue().action()).isEqualTo("communications.delivery.retry");
		assertThat(timer.getValue().target().id()).isEqualTo(delivery.getId());
		assertThat(timer.getValue().dueAt()).isEqualTo(NOW.plusSeconds(30));
		assertThat(timer.getValue().idempotencyKey())
			.isEqualTo("communications.delivery.retry:" + delivery.getId() + ":1");
		assertThat(timer.getValue().payload()).containsEntry("attempt", "1");
	}

	@Test
	void aRetryIsNotMadeBeforeItIsDue() {
		sms.script(smsAddress, SendResult.temporaryFailure("rate-limited"));
		attempt();

		assertThat(attempt()).isEqualTo(Outcome.NOT_DUE);

		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	@Test
	void aDueRetrySendsWithTheSameKeyAndBacksOffFurtherOnAnotherFailure() {
		sms.script(smsAddress, SendResult.temporaryFailure("rate-limited"), SendResult.temporaryFailure("rate-limited"));
		attempt();
		clock.advance(Duration.ofSeconds(30));

		assertThat(attempt()).isEqualTo(Outcome.RETRY_SCHEDULED);
		assertThat(delivery.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30).plus(Duration.ofMinutes(2)));
		clock.advance(Duration.ofMinutes(2));
		assertThat(attempt()).isEqualTo(Outcome.SENT);

		assertThat(sms.callsTo(smsAddress)).hasSize(3)
			.allSatisfy(message -> assertThat(message.idempotencyKey()).isEqualTo(delivery.getId()));
	}

	@Test
	void aTemporaryFailureOnTheLastAllowedAttemptGivesUp() {
		properties.getDelivery().setMaxAttempts(1);
		sms.script(smsAddress, SendResult.temporaryFailure("rate-limited"));

		assertThat(attempt()).isEqualTo(Outcome.FAILED);

		assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.FAILED);
		verify(timers, never()).schedule(any());
		ArgumentCaptor<StatusChange> change = ArgumentCaptor.forClass(StatusChange.class);
		verify(history).recordTransition(change.capture());
		assertThat(change.getValue().event()).isEqualTo("RETRIES_EXHAUSTED");
	}

	@Test
	void aPermanentFailureGivesUpAtOnce() {
		sms.script(smsAddress, SendResult.permanentFailure("invalid-number"));

		assertThat(attempt()).isEqualTo(Outcome.FAILED);

		assertThat(delivery.getFailureReason()).isEqualTo("invalid-number");
		assertThat(delivery.getFailedAt()).isEqualTo(NOW);
		verify(timers, never()).schedule(any());
	}

	@Test
	void aRecipientWithoutAnAddressFailsWithoutACall() {
		directory.makeUnreachable(customer, NotificationChannel.SMS);

		assertThat(attempt()).isEqualTo(Outcome.FAILED);

		assertThat(sms.callsTo(smsAddress)).isEmpty();
		assertThat(delivery.getFailureReason()).isEqualTo("no-address");
	}

	@Test
	void aCallWithAnUnknownOutcomeIsNotRepeatedWhenTheProviderDoesNotDropRepeats() {
		sms.scriptUnknownOutcome(smsAddress);

		assertThat(attempt()).isEqualTo(Outcome.FAILED);

		assertThat(sms.callsTo(smsAddress)).hasSize(1);
		assertThat(delivery.getFailureReason()).isEqualTo("outcome-unknown");
		verify(timers, never()).schedule(any());
	}

	@Test
	void aCallWithAnUnknownOutcomeIsRetriedWhenTheProviderDropsRepeats() {
		sms.setDeduplicatesRepeats(true);
		sms.scriptUnknownOutcome(smsAddress);

		assertThat(attempt()).isEqualTo(Outcome.RETRY_SCHEDULED);

		assertThat(delivery.getStatus()).isEqualTo(DeliveryStatus.RETRYING);
	}

	@Test
	void theInAppInboxIsAddressedByTheRecipientsId() {
		NotificationEntity notification = TestEntities.notification(customer, "test.notice", NOW);
		delivery = stored(TestEntities.delivery(notification, NotificationChannel.IN_APP, NOW));

		assertThat(attempt()).isEqualTo(Outcome.SENT);

		assertThat(inApp.callsTo(customer.id().toString())).singleElement()
			.satisfies(message -> assertThat(message.subject()).isEqualTo("Illustrative subject"));
	}

	@Test
	void aDeliveryThatIsNotInTheMarketIsNotSent() {
		UUID unknown = UuidV7.next();

		assertThat(MarketScope.call(ETHIOPIA, () -> attempts.attempt(unknown))).isEqualTo(Outcome.ALREADY_DONE);
	}

	@Test
	void anAttemptNeedsAMarketScope() {
		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> attempts.attempt(delivery.getId()));
	}

	@Test
	void anOutboundMessageNeverPrintsItsAddressOrText() {
		OutboundMessage message = new OutboundMessage(UuidV7.next(), NotificationChannel.SMS, "+251900000000",
				"Subject", "Secret body", "en");

		assertThat(message.toString()).doesNotContain("+251900000000", "Secret body", "Subject");
	}

}
