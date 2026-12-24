package com.homeservice.api.communications.delivery;

import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.RecipientType;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryEvent;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.communications.persistence.NotificationRepository;
import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The delivery state machine through the module, against the database: every row of the table,
 * every disallowed actor and every missing pair, each on a stored delivery. An allowed transition
 * stores the new status (within the table's database constraints, such as the erased text) and
 * adds exactly one status-history row; a rejected one changes nothing.
 */
@IntegrationTest
class DeliveryStatusIntegrationTest {

	@Autowired
	NotificationRepository notifications;

	@Autowired
	NotificationTemplateRepository templates;

	@Autowired
	NotificationDeliveryRepository deliveries;

	@Autowired
	DeliveryTransitions transitions;

	@Autowired
	StatusHistory history;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	private final String type = "test.delivery-table." + UuidV7.next().toString().replace("-", "");

	private @Nullable NotificationTemplateEntity template;

	@AfterEach
	void deleteThisTestsRows() {
		jdbc.sql("""
				DELETE FROM notification_deliveries WHERE notification_id IN (
				    SELECT id FROM notifications WHERE notification_type = :type)""").param("type", type).update();
		jdbc.sql("DELETE FROM notifications WHERE notification_type = :type").param("type", type).update();
		jdbc.sql("DELETE FROM notification_templates WHERE notification_type = :type").param("type", type).update();
	}

	@TestFactory
	Stream<DynamicNode> everyGeneratedTransitionStoresTheStatusAndOneHistoryRow() {
		return TransitionTableTestFactory.forTable(DeliveryStatusTable.TABLE, DeliveryStatusTableTests.FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID deliveryId = install(from);
				TransitionResult<DeliveryStatus, DeliveryEvent> result;
				try {
					result = inEthiopia(() -> apply(deliveryId, event, actor));
				}
				catch (TransitionRejectedException rejected) {
					assertThat(timeline(deliveryId)).as("history after a rejected transition").hasSize(1);
					assertThat(storedStatus(deliveryId)).isEqualTo(from.name());
					throw rejected;
				}
				assertThat(storedStatus(deliveryId)).isEqualTo(result.to().name());
				List<StatusHistoryEntry> timeline = timeline(deliveryId);
				assertThat(timeline).hasSize(2);
				assertThat(timeline.getLast()).satisfies(entry -> {
					assertThat(entry.previousStatus()).isEqualTo(from.name());
					assertThat(entry.newStatus()).isEqualTo(result.to().name());
					assertThat(entry.event()).isEqualTo(event.name());
					assertThat(entry.actor()).isEqualTo(actor);
				});
				return result;
			})
			.tests();
	}

	private TransitionResult<DeliveryStatus, DeliveryEvent> apply(UUID deliveryId, DeliveryEvent event, Actor actor) {
		return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
			NotificationDeliveryEntity delivery = deliveries.findById(deliveryId).orElseThrow();
			Instant now = clock.instant();
			TransitionResult<DeliveryStatus, DeliveryEvent> result = transitions.apply(delivery, event, actor,
					"test-suite", "generated test", now);
			switch (result.to()) {
				case SENT -> delivery.recordSent(result.to(), "test-message", now);
				case RETRYING -> delivery.recordRetrying(result.to(), "generated test", now.plusSeconds(60));
				case FAILED -> delivery.recordFailed(result.to(), "generated test", now);
				case DELIVERED -> delivery.recordDelivered(result.to(), now);
				case PENDING -> throw new IllegalStateException("No row leads back to PENDING");
			}
			deliveries.saveAndFlush(delivery);
			return result;
		}));
	}

	/** A stored delivery in {@code status}, with a history that starts there. */
	private UUID install(DeliveryStatus status) {
		return inEthiopia(() -> Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
			NotificationTemplateEntity template = template();
			NotificationEntity notification = notifications.save(
					new NotificationEntity(UuidV7.next(), type, RecipientType.CUSTOMER, UuidV7.next(), false, "en"));
			NotificationDeliveryEntity delivery = deliveries.saveAndFlush(
					new NotificationDeliveryEntity(notification, NotificationChannel.SMS, template, null, "Illustrative"));
			UUID id = Objects.requireNonNull(delivery.getId());
			history.recordTransition(StatusChange.created(DeliveryStatusTable.RECORD_TYPE, id, ETHIOPIA, status,
					"TEST_INSTALL", Actor.system("test-suite"), "test-suite", null, clock.instant()));
			boolean sendable = status == DeliveryStatus.PENDING || status == DeliveryStatus.RETRYING;
			jdbc.sql("""
					UPDATE notification_deliveries SET status = :status,
					    body = CASE WHEN :sendable THEN body END, subject = CASE WHEN :sendable THEN subject END
					WHERE id = :id""")
				.param("status", status.name())
				.param("sendable", sendable)
				.param("id", id)
				.update();
			return id;
		})));
	}

	private NotificationTemplateEntity template() {
		if (template == null) {
			template = templates.saveAndFlush(new NotificationTemplateEntity(type, NotificationChannel.SMS, "en", 1, null,
					"Illustrative", false, clock.instant()));
		}
		return template;
	}

	private String storedStatus(UUID deliveryId) {
		return jdbc.sql("SELECT status FROM notification_deliveries WHERE id = :id")
			.param("id", deliveryId)
			.query(String.class)
			.single();
	}

	private List<StatusHistoryEntry> timeline(UUID deliveryId) {
		return inEthiopia(() -> history.timeline(ETHIOPIA, DeliveryStatusTable.RECORD_TYPE, deliveryId));
	}

	private static <T> T inEthiopia(java.util.function.Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

}
