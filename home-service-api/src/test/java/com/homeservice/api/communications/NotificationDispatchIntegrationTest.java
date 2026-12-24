package com.homeservice.api.communications;

import static com.homeservice.api.communications.NotificationChannel.IN_APP;
import static com.homeservice.api.communications.NotificationChannel.PUSH;
import static com.homeservice.api.communications.NotificationChannel.SMS;
import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static com.homeservice.api.communications.TestEntities.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.communications.channel.FakeInAppAdapter;
import com.homeservice.api.communications.channel.FakePushAdapter;
import com.homeservice.api.communications.channel.FakeSmsAdapter;
import com.homeservice.api.communications.channel.OutboundMessage;
import com.homeservice.api.communications.channel.SendResult;
import com.homeservice.api.communications.delivery.DeliveryAttempts;
import com.homeservice.api.communications.delivery.DeliveryReceipts;
import com.homeservice.api.communications.delivery.NotificationQueued;
import com.homeservice.api.communications.directory.FakeRecipientDirectory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Dispatch end to end, against the database and through the outbox, the listener, the timers and
 * the fake adapters (which record every call): Plan P0.14's done-when, "the same event dispatched
 * twice sends one message" and "a critical notice ignores an opt-out where the policy says so".
 * <p>
 * Each test uses its own recipient and notification type and deletes its rows afterwards. Templates
 * and status history are append-only, so their rows stay; assertions read only this test's rows.
 * Each critical test type is used by one test only, for the same reason.
 */
@IntegrationTest
class NotificationDispatchIntegrationTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	/** Critical in the test profile (home-service.communications.policy.critical-notification-types). */
	private static final String CRITICAL = "test.critical-notice";

	/** Also critical in the test profile; only its test publishes templates for it. */
	private static final String CRITICAL_WITHOUT_ENGLISH = "test.critical-notice-without-english";

	@Autowired
	NotificationService notifications;

	@Autowired
	NotificationTemplateService templates;

	@Autowired
	NotificationPreferenceService preferences;

	@Autowired
	DeliveryAttempts attempts;

	@Autowired
	DeliveryReceipts receipts;

	@Autowired
	FakeSmsAdapter sms;

	@Autowired
	FakePushAdapter push;

	@Autowired
	FakeInAppAdapter inApp;

	@Autowired
	FakeRecipientDirectory directory;

	@Autowired
	StatusHistory history;

	@Autowired
	Clock clock;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	JdbcClient jdbc;

	private final Recipient customer = Recipient.customer(UuidV7.next());

	private final String type = "test.notice." + UuidV7.next().toString().replace("-", "");

	private final String smsAddress = FakeRecipientDirectory.addressOf(customer, SMS);

	@AfterEach
	void deleteThisTestsRows() {
		sms.setDeduplicatesRepeats(false);
		directory.makeReachable(customer, SMS);
		for (NotificationChannel channel : NotificationChannel.values()) {
			String address = FakeRecipientDirectory.addressOf(customer, channel);
			sms.forget(address);
			push.forget(address);
			inApp.forget(address);
		}
		jdbc.sql("""
				DELETE FROM shared_timer WHERE target_type = 'communications.delivery' AND target_id IN (
				    SELECT d.id FROM notification_deliveries d JOIN notifications n ON n.id = d.notification_id
				    WHERE n.recipient_id = :recipient)""").param("recipient", customer.id()).update();
		jdbc.sql("""
				DELETE FROM notification_deliveries WHERE notification_id IN (
				    SELECT id FROM notifications WHERE recipient_id = :recipient)""")
			.param("recipient", customer.id())
			.update();
		jdbc.sql("DELETE FROM notifications WHERE recipient_id = :recipient").param("recipient", customer.id()).update();
		jdbc.sql("DELETE FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customer.id())
			.update();
	}

	// The done-when criteria.

	@Test
	void theSameEventDispatchedTwiceSendsOneMessage() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		publish(type, IN_APP, "en", "Illustrative notice for {name}.");
		NotificationRequest request = request(type);

		DispatchResult first = dispatch(request);
		DispatchResult second = dispatch(request);

		assertThat(first.newlyDispatched()).isTrue();
		assertThat(second.newlyDispatched()).isFalse();
		assertThat(second.notification().id()).isEqualTo(first.notification().id());
		awaitAll(first.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).singleElement()
			.satisfies(message -> assertThat(message.body()).isEqualTo("Illustrative notice for Test Customer."));
		assertThat(inApp.callsTo(customer.id().toString())).hasSize(1);
		assertThat(rows("SELECT count(*) FROM notifications WHERE recipient_id = :recipient")).isOne();
	}

	@Test
	void aRedeliveredQueuedEventSendsNothingNew() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		DispatchResult dispatched = dispatch(request(type));
		UUID notificationId = dispatched.notification().id();
		awaitAll(notificationId, DeliveryStatus.SENT);

		NotificationQueued again = new NotificationQueued(UuidV7.next(), ETHIOPIA, notificationId);
		MarketScope.run(ETHIOPIA, () -> new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> events.publishEvent(again)));
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(publicationStatus(again.eventId())).isEqualTo("COMPLETED"));

		assertThat(sms.callsTo(smsAddress)).hasSize(1);
		UUID deliveryId = dispatched.notification().deliveries().getFirst().id();
		assertThat(MarketScope.call(ETHIOPIA, () -> attempts.attempt(deliveryId)))
			.isEqualTo(DeliveryAttempts.Outcome.ALREADY_DONE);
		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	@Test
	void twoSendersRacingForOneDeliverySendOneMessage() throws InterruptedException {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		sms.scriptPause(smsAddress, entered, release);

		DispatchResult dispatched = dispatch(request(type));
		UUID deliveryId = dispatched.notification().deliveries().getFirst().id();
		assertThat(entered.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).as("the listener is sending").isTrue();
		// A second instance, or a redelivered event, while the first call is still with the provider.
		DeliveryAttempts.Outcome second = MarketScope.call(ETHIOPIA, () -> attempts.attempt(deliveryId));
		release.countDown();

		assertThat(second).isEqualTo(DeliveryAttempts.Outcome.IN_PROGRESS);
		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	@Test
	void aCriticalNoticeIgnoresTheCustomersOptOutOnTheMinimumChannels() {
		for (String notice : List.of(type, CRITICAL)) {
			publish(notice, SMS, "en", "Illustrative notice for {name}.");
			publish(notice, PUSH, "en", "Illustrative notice for {name}.");
			publish(notice, IN_APP, "en", "Illustrative notice for {name}.");
		}
		MarketScope.run(ETHIOPIA, () -> preferences.update(customer.id(), Map.of(SMS, false, PUSH, false)));

		DispatchResult ordinary = dispatch(request(type));
		DispatchResult critical = dispatch(request(CRITICAL));

		assertThat(ordinary.notification().critical()).isFalse();
		assertThat(ordinary.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(IN_APP);
		assertThat(critical.notification().critical()).isTrue();
		// SMS and the inbox are the (illustrative) minimum channels; push is not, so its opt-out holds.
		assertThat(critical.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(SMS, IN_APP);
		awaitAll(ordinary.notification().id(), DeliveryStatus.SENT);
		awaitAll(critical.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).as("only the critical notice went to SMS").hasSize(1);
		assertThat(push.callsTo(FakeRecipientDirectory.addressOf(customer, PUSH))).isEmpty();
		assertThat(inApp.callsTo(customer.id().toString())).hasSize(2);
	}

	@Test
	void aCriticalNoticeWhoseMinimumChannelHasNoTemplateInTheLanguageOrFallbackIsRefusedAndNothingIsSaved() {
		publish(CRITICAL_WITHOUT_ENGLISH, SMS, "am", "የናሙና {name}");
		publish(CRITICAL_WITHOUT_ENGLISH, IN_APP, "en", "Illustrative notice for {name}.");

		assertThatExceptionOfType(NotificationTemplateNotFoundException.class)
			.isThrownBy(() -> dispatch(request(CRITICAL_WITHOUT_ENGLISH).inLanguage("en")))
			.withMessageContaining("[SMS]");
		assertThat(rows("SELECT count(*) FROM notifications WHERE recipient_id = :recipient")).isZero();
		assertThat(sms.callsTo(smsAddress)).isEmpty();
	}

	@Test
	void theAdapterIsCalledWithoutADatabaseTransaction() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");

		DispatchResult dispatched = dispatch(request(type));

		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
		UUID deliveryId = dispatched.notification().deliveries().getFirst().id();
		assertThat(sms.callsTo(smsAddress)).singleElement()
			.satisfies(message -> assertThat(message.idempotencyKey()).isEqualTo(deliveryId));
		assertThat(sms.wasCalledInsideATransaction(deliveryId)).isFalse();
	}

	// Retries, failures and the delivery log.

	@Test
	void aTemporaryFailureIsRetriedThroughATimerWithTheSameIdempotencyKey() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		sms.script(smsAddress, SendResult.temporaryFailure("rate-limited"));

		DispatchResult dispatched = dispatch(request(type));
		UUID deliveryId = dispatched.notification().deliveries().getFirst().id();

		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).hasSize(2)
			.extracting(OutboundMessage::idempotencyKey)
			.containsOnly(deliveryId);
		assertThat(delivery(dispatched.notification().id()).attempts()).isEqualTo(2);
		assertThat(timeline(deliveryId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("PENDING", "RETRYING", "SENT");
		assertThat(rows("""
				SELECT count(*) FROM shared_timer WHERE target_type = 'communications.delivery' AND status = 'FIRED'
				AND market_id = '01a2a257-e900-707e-b680-b0b449442485' AND target_id IN (
				    SELECT d.id FROM notification_deliveries d JOIN notifications n ON n.id = d.notification_id
				    WHERE n.recipient_id = :recipient)""")).isOne();
	}

	@Test
	void aCallWithAnUnknownOutcomeIsNotRepeatedForAProviderThatDoesNotDropRepeats() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		sms.scriptUnknownOutcome(smsAddress);

		DispatchResult dispatched = dispatch(request(type));

		awaitAll(dispatched.notification().id(), DeliveryStatus.FAILED);
		assertThat(delivery(dispatched.notification().id()).failureReason()).isEqualTo("outcome-unknown");
		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	@Test
	void aRecipientWithoutAnAddressIsRecordedAsFailedWithoutACall() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		directory.makeUnreachable(customer, SMS);

		DispatchResult dispatched = dispatch(request(type));

		awaitAll(dispatched.notification().id(), DeliveryStatus.FAILED);
		assertThat(delivery(dispatched.notification().id()).failureReason()).isEqualTo("no-address");
		assertThat(sms.callsTo(smsAddress)).isEmpty();
	}

	@Test
	void theDeliveryLogKeepsNoTextOnceAMessageIsSent() throws InterruptedException {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		sms.scriptPause(smsAddress, entered, release);

		DispatchResult dispatched = dispatch(request(type));
		UUID notificationId = dispatched.notification().id();
		assertThat(entered.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
		int whileSending = textRows(notificationId);
		release.countDown();

		assertThat(whileSending).as("the text is kept until it is sent").isOne();
		awaitAll(notificationId, DeliveryStatus.SENT);
		assertThat(textRows(notificationId)).isZero();
	}

	@Test
	void providerReceiptsCompleteTheDeliveryLogOnce() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		DispatchResult dispatched = dispatch(request(type));
		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
		UUID deliveryId = dispatched.notification().deliveries().getFirst().id();
		Actor provider = Actor.gateway("fake-sms");

		boolean first = MarketScope.call(ETHIOPIA, () -> receipts.delivered(deliveryId, provider, clock.instant().minusSeconds(1)));
		boolean repeat = MarketScope.call(ETHIOPIA,
				() -> receipts.undeliverable(deliveryId, provider, "late-receipt", clock.instant().minusSeconds(1)));

		assertThat(first).isTrue();
		assertThat(repeat).as("a late receipt for a delivery that is no longer SENT is ignored").isFalse();
		assertThat(delivery(dispatched.notification().id()).status()).isEqualTo(DeliveryStatus.DELIVERED);
		assertThat(timeline(deliveryId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("PENDING", "SENT", "DELIVERED");
		assertThat(timeline(deliveryId).getLast().actor()).isEqualTo(provider);
	}

	@Test
	void aRolledBackDispatchQueuesAndSendsNothing() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					notifications.dispatch(request(type));
					throw new IllegalStateException("the caller's transaction failed");
				})));
		DispatchResult later = dispatch(request(type));
		awaitAll(later.notification().id(), DeliveryStatus.SENT);

		assertThat(rows("SELECT count(*) FROM notifications WHERE recipient_id = :recipient")).isOne();
		assertThat(sms.callsTo(smsAddress)).hasSize(1);
	}

	// Templates.

	@Test
	void aNewTemplateVersionAppliesToLaterDispatchesAndOldDeliveriesKeepTheirs() {
		publish(type, SMS, "en", "Version one for {name}.");
		DispatchResult before = dispatch(request(type));
		NotificationTemplateView second = publish(type, SMS, "en", "Version two for {name}.");

		DispatchResult after = dispatch(request(type));

		assertThat(second.templateVersion()).isEqualTo(2);
		assertThat(before.notification().deliveries().getFirst().templateVersion()).isEqualTo(1);
		assertThat(after.notification().deliveries().getFirst().templateVersion()).isEqualTo(2);
		awaitAll(after.notification().id(), DeliveryStatus.SENT);
		awaitAll(before.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).extracting(OutboundMessage::body)
			.containsExactlyInAnyOrder("Version one for Test Customer.", "Version two for Test Customer.");
		assertThat(MarketScope.call(ETHIOPIA, () -> templates.findVersions(type)))
			.extracting(NotificationTemplateView::templateVersion)
			.containsExactly(1, 2);
	}

	@Test
	void anAmharicNoticeShowsTheEthiopianDateWithTheGregorianDateAlongside() {
		publish(type, SMS, "en", "Visit on {visitDate} at {visitTime}.");
		publish(type, SMS, "am", "ጉብኝት {visitDate} {visitTime}");
		NotificationRequest request = NotificationRequest.of(UuidV7.next(), type, customer)
			.inLanguage("am")
			.withArgument("visitDate", TemplateArgument.date(LocalDate.of(2026, 12, 24)))
			.withArgument("visitTime", TemplateArgument.time(LocalTime.of(8, 0)));

		DispatchResult dispatched = dispatch(request);

		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
		assertThat(sms.callsTo(smsAddress)).singleElement().satisfies(message -> {
			assertThat(message.languageCode()).isEqualTo("am");
			assertThat(message.body()).startsWith("ጉብኝት ታኅሣሥ 15, 2019 (").endsWith(" 2:00 ጥዋት (08:00)");
		});
	}

	@Test
	void theIllustrativeSampleTemplateIsSeededForEthiopiaInBothLanguages() {
		Optional<NotificationTemplateView> english = MarketScope.call(ETHIOPIA,
				() -> templates.findCurrent("sample.illustrative-notice", SMS, "en"));
		Optional<NotificationTemplateView> amharic = MarketScope.call(ETHIOPIA,
				() -> templates.findCurrent("sample.illustrative-notice", SMS, "am"));
		Optional<NotificationTemplateView> inUganda = MarketScope.call(UGANDA,
				() -> templates.findCurrent("sample.illustrative-notice", SMS, "en"));

		assertThat(english).hasValueSatisfying(template -> {
			assertThat(template.body()).startsWith("Illustrative sample");
			assertThat(template.needsReview()).isFalse();
		});
		assertThat(amharic).hasValueSatisfying(template -> assertThat(template.needsReview()).isTrue());
		assertThat(inUganda).as("templates are per market").isEmpty();
	}

	@Test
	void aPublishedTemplateCannotBeChangedOrDeleted() {
		NotificationTemplateView published = publish(type, SMS, "en", "Illustrative notice for {name}.");

		assertThatExceptionOfType(DataAccessException.class).isThrownBy(
				() -> jdbc.sql("UPDATE notification_templates SET body = 'Changed' WHERE id = :id")
					.param("id", published.id())
					.update());
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> jdbc.sql("DELETE FROM notification_templates WHERE id = :id").param("id", published.id()).update());
		assertThat(MarketScope.call(ETHIOPIA, () -> templates.findCurrent(type, SMS, "en")))
			.hasValueSatisfying(template -> assertThat(template.body()).isEqualTo("Illustrative notice for {name}."));
	}

	@Test
	void aDeliveryCannotBelongToAnotherMarketThanItsNotification() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		DispatchResult dispatched = dispatch(request(type));
		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);

		assertThatExceptionOfType(DataAccessException.class).isThrownBy(
				() -> jdbc.sql("UPDATE notification_deliveries SET market_id = :uganda WHERE notification_id = :notification")
					.param("uganda", UGANDA)
					.param("notification", dispatched.notification().id())
					.update());
	}

	@Test
	void aTemplatesLanguageTagIsStoredAsItsLanguage() {
		NotificationTemplateView published = publish(type, SMS, "am-ET", "የናሙና {name}");

		assertThat(published.languageCode()).isEqualTo("am");
	}

	@Test
	void anInvalidTemplateIsNotPublished() {
		assertThatExceptionOfType(InvalidNotificationTemplateException.class)
			.isThrownBy(() -> publish(type, SMS, "en", "Broken {name"));
		assertThatExceptionOfType(InvalidNotificationTemplateException.class)
			.isThrownBy(() -> publish(type, SMS, "en", "On {visitDate, date, long}"));
		assertThatExceptionOfType(InvalidNotificationTemplateException.class)
			.as("a language Ethiopia does not offer")
			.isThrownBy(() -> publish(type, SMS, "sw", "Illustrative notice for {name}."));
		assertThatExceptionOfType(InvalidNotificationTemplateException.class)
			.as("a language Uganda, not active yet, does not offer: refused by the language check")
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> templates.publish(new NewNotificationTemplate(type, SMS,
					"am", null, "የናሙና {name}", true, clock.instant()))))
			.withMessageContaining("does not offer the language am");
		assertThatExceptionOfType(InvalidNotificationTemplateException.class).isThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> templates.publish(new NewNotificationTemplate(type, NotificationChannel.EMAIL, "en", null,
						"No subject", false, clock.instant()))));
	}

	@Test
	void aNotificationIsVisibleOnlyInItsMarket() {
		publish(type, SMS, "en", "Illustrative notice for {name}.");
		DispatchResult dispatched = dispatch(request(type));

		assertThat(MarketScope.call(ETHIOPIA, () -> notifications.find(dispatched.notification().id()))).isPresent();
		assertThat(MarketScope.call(UGANDA, () -> notifications.find(dispatched.notification().id()))).isEmpty();
		awaitAll(dispatched.notification().id(), DeliveryStatus.SENT);
	}

	// Helpers.

	private NotificationTemplateView publish(String notificationType, NotificationChannel channel, String language,
			String body) {
		String subject = (channel == SMS) ? null : "Illustrative subject";
		return MarketScope.call(ETHIOPIA, () -> templates.publish(new NewNotificationTemplate(notificationType, channel,
				language, subject, body, false, clock.instant().minusSeconds(1))));
	}

	private NotificationRequest request(String notificationType) {
		return NotificationRequest.of(UuidV7.next(), notificationType, customer)
			.withArgument("name", TemplateArgument.text("Test Customer"));
	}

	private DispatchResult dispatch(NotificationRequest request) {
		return MarketScope.call(ETHIOPIA, () -> notifications.dispatch(request));
	}

	private void awaitAll(UUID notificationId, DeliveryStatus status) {
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(view(notificationId).deliveries()).isNotEmpty()
			.extracting(DeliveryView::status)
			.containsOnly(status));
	}

	private NotificationView view(UUID notificationId) {
		return MarketScope.call(ETHIOPIA, () -> notifications.find(notificationId)).orElseThrow();
	}

	private DeliveryView delivery(UUID notificationId) {
		return view(notificationId).deliveries().getFirst();
	}

	private List<StatusHistoryEntry> timeline(UUID deliveryId) {
		return MarketScope.call(ETHIOPIA, () -> history.timeline(ETHIOPIA, "communications.delivery", deliveryId));
	}

	private int textRows(UUID notificationId) {
		return jdbc.sql("SELECT count(*) FROM notification_deliveries WHERE notification_id = :notification AND body IS NOT NULL")
			.param("notification", notificationId)
			.query(Integer.class)
			.single();
	}

	private int rows(String sql) {
		return jdbc.sql(sql).param("recipient", customer.id()).query(Integer.class).single();
	}

	private String publicationStatus(UUID eventId) {
		return jdbc.sql("SELECT status FROM event_publication WHERE serialized_event LIKE :pattern")
			.param("pattern", "%" + eventId + "%")
			.query(String.class)
			.optional()
			.orElse("NONE");
	}

}
