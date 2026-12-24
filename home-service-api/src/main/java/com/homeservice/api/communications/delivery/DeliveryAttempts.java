package com.homeservice.api.communications.delivery;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.RecipientDirectory;
import com.homeservice.api.communications.channel.ChannelAdapter;
import com.homeservice.api.communications.channel.ChannelAdapters;
import com.homeservice.api.communications.channel.OutboundMessage;
import com.homeservice.api.communications.channel.SendResult;
import com.homeservice.api.communications.config.CommunicationsProperties;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryEvent;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Makes one attempt to send a delivery, so that a message is never sent twice for one delivery
 * (Design §11, §15.8; P0.10's guide: "a dispatch record committed before the call").
 * <ol>
 * <li><b>Claim</b>, in its own committed transaction: only a {@code PENDING} or due {@code RETRYING}
 * delivery that nobody holds is claimed. The attempt counter goes up and the claim lasts
 * {@code claim-lease}. The delivery is optimistically locked, so of two concurrent claims only one
 * commits. A redelivered event or another API instance finds the claim, or the final status, and
 * does not call the adapter.</li>
 * <li><b>Call</b> the channel adapter, outside any transaction lock, with the delivery's ID as the
 * idempotency key.</li>
 * <li><b>Record</b> the outcome, in another committed transaction, through the transition table:
 * {@code SENT}; {@code RETRYING} with a retry timer (P0.10 {@code Timers}, market-scoped); or
 * {@code FAILED}.</li>
 * </ol>
 * If the process stops between claim and record, the claim runs out. The next attempt then does not
 * know whether the message went out: it repeats the call only if the adapter's provider drops
 * repeats with the same key, and otherwise fails the delivery with reason {@code outcome-unknown},
 * for a person to check.
 * <p>
 * Runs in the caller's market scope, which is required. Never logs addresses or text.
 */
@Component
public class DeliveryAttempts {

	/** The retry timer's action. */
	public static final String RETRY_ACTION = "communications.delivery.retry";

	/** The retry timer's payload key holding the attempt that failed. */
	public static final String ATTEMPT_PAYLOAD = "attempt";

	private static final Logger log = LoggerFactory.getLogger(DeliveryAttempts.class);

	/** What an attempt did. */
	public enum Outcome {

		/** The provider took the message. */
		SENT,

		/** A temporary failure; the next attempt is scheduled. */
		RETRY_SCHEDULED,

		/** The delivery was given up. */
		FAILED,

		/** It is retrying and its next attempt is not due yet; its timer will bring it back. */
		NOT_DUE,

		/** It is no longer pending (sent, delivered or failed), or does not exist in this market. */
		ALREADY_DONE,

		/** Another sender holds a claim on it right now. */
		IN_PROGRESS

	}

	private final NotificationDeliveryRepository deliveries;

	private final DeliveryTransitions transitions;

	private final ChannelAdapters adapters;

	private final RecipientDirectory directory;

	private final Timers timers;

	private final CommunicationsProperties properties;

	private final Clock clock;

	private final TransactionTemplate newTransaction;

	DeliveryAttempts(NotificationDeliveryRepository deliveries, DeliveryTransitions transitions,
			ChannelAdapters adapters, RecipientDirectory directory, Timers timers, CommunicationsProperties properties,
			Clock clock, PlatformTransactionManager transactionManager) {
		this.deliveries = deliveries;
		this.transitions = transitions;
		this.adapters = adapters;
		this.directory = directory;
		this.timers = timers;
		this.properties = properties;
		this.clock = clock;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * Makes one attempt, if the delivery may be attempted now.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a market scope
	 */
	public Outcome attempt(UUID deliveryId) {
		MarketScope.require();
		Step step;
		try {
			step = Objects.requireNonNull(newTransaction.execute(status -> claim(deliveryId)));
		}
		catch (OptimisticLockingFailureException concurrentClaim) {
			return Outcome.IN_PROGRESS;
		}
		if (step instanceof Done done) {
			return done.outcome();
		}
		Claimed claimed = (Claimed) step;
		@Nullable SendResult result = send(claimed);
		return Objects.requireNonNull(newTransaction.execute(status -> record(claimed, result)));
	}

	private Step claim(UUID deliveryId) {
		Optional<NotificationDeliveryEntity> found = deliveries.findWithNotificationById(deliveryId);
		if (found.isEmpty()) {
			log.warn("Delivery {} does not exist in market {}", deliveryId, MarketScope.require());
			return new Done(Outcome.ALREADY_DONE);
		}
		NotificationDeliveryEntity delivery = found.get();
		if (!isSendable(delivery.getStatus())) {
			return new Done(Outcome.ALREADY_DONE);
		}
		Instant now = clock.instant();
		Instant nextAttemptAt = delivery.getNextAttemptAt();
		if (delivery.getStatus() == DeliveryStatus.RETRYING && nextAttemptAt != null && nextAttemptAt.isAfter(now)) {
			return new Done(Outcome.NOT_DUE);
		}
		ChannelAdapter adapter = adapters.of(delivery.getChannel());
		Instant claimedUntil = delivery.getClaimedUntil();
		if (claimedUntil != null) {
			if (claimedUntil.isAfter(now)) {
				return new Done(Outcome.IN_PROGRESS);
			}
			// An earlier attempt was claimed and never recorded: whether it went out is unknown.
			if (!adapter.deduplicatesRepeats()) {
				log.warn("Delivery {} on {}: attempt {} has an unknown outcome and the provider does not drop repeats;"
						+ " not sending it again", deliveryId, delivery.getChannel(), delivery.getAttempts());
				transitions.failed(delivery, DeliveryEvent.OUTCOME_UNKNOWN, "outcome-unknown");
				return new Done(Outcome.FAILED);
			}
		}
		delivery.claim(now.plus(properties.getDelivery().getClaimLease()));
		deliveries.saveAndFlush(delivery);
		NotificationEntity notification = delivery.getNotification();
		return new Claimed(deliveryId, delivery.getAttempts(), delivery.getChannel(),
				new Recipient(notification.getRecipientType(), notification.getRecipientId()), delivery.getSubject(),
				Objects.requireNonNull(delivery.getBody(), "body"), delivery.getTemplate().getLanguageCode(), adapter);
	}

	/** Calls the adapter. {@code null} means the outcome is unknown. */
	private @Nullable SendResult send(Claimed claimed) {
		Optional<String> address;
		if (claimed.channel() == NotificationChannel.IN_APP) {
			address = Optional.of(claimed.recipient().id().toString());
		}
		else {
			try {
				address = directory.address(claimed.recipient(), claimed.channel());
			}
			catch (RuntimeException unavailable) {
				log.warn("Recipient directory failed for delivery {} on {}: {}", claimed.deliveryId(), claimed.channel(),
						unavailable.getClass().getSimpleName());
				return SendResult.temporaryFailure("directory-unavailable");
			}
		}
		if (address.isEmpty()) {
			return SendResult.permanentFailure("no-address");
		}
		OutboundMessage message = new OutboundMessage(claimed.deliveryId(), claimed.channel(), address.get(),
				claimed.subject(), claimed.body(), claimed.languageCode());
		try {
			return claimed.adapter().send(message);
		}
		catch (RuntimeException unknown) {
			// Only the exception type: its message could contain the address or text.
			log.warn("Channel {} adapter failed for delivery {} attempt {} with an unknown outcome: {}",
					claimed.channel(), claimed.deliveryId(), claimed.attempt(), unknown.getClass().getSimpleName());
			return null;
		}
	}

	private Outcome record(Claimed claimed, @Nullable SendResult result) {
		NotificationDeliveryEntity delivery = deliveries.findWithNotificationById(claimed.deliveryId())
			.orElseThrow(() -> new IllegalStateException("Delivery " + claimed.deliveryId() + " disappeared"));
		if (delivery.getAttempts() != claimed.attempt() || !isSendable(delivery.getStatus())) {
			// This attempt's claim ran out and another sender has taken the delivery over.
			log.warn("Delivery {} attempt {} finished after its claim ran out; its outcome is not recorded",
					claimed.deliveryId(), claimed.attempt());
			return Outcome.ALREADY_DONE;
		}
		SendResult outcome = result;
		if (outcome == null) {
			if (!claimed.adapter().deduplicatesRepeats()) {
				transitions.failed(delivery, DeliveryEvent.OUTCOME_UNKNOWN, "outcome-unknown");
				return Outcome.FAILED;
			}
			outcome = SendResult.temporaryFailure("outcome-unknown");
		}
		return switch (outcome) {
			case SendResult.Accepted accepted -> {
				transitions.accepted(delivery, accepted.providerMessageId());
				yield Outcome.SENT;
			}
			case SendResult.PermanentFailure permanent -> {
				transitions.failed(delivery, DeliveryEvent.SEND_FAILED_PERMANENTLY, permanent.reason());
				yield Outcome.FAILED;
			}
			case SendResult.TemporaryFailure temporary -> retryOrGiveUp(delivery, temporary.reason());
		};
	}

	private Outcome retryOrGiveUp(NotificationDeliveryEntity delivery, String reason) {
		CommunicationsProperties.Delivery settings = properties.getDelivery();
		int attempts = delivery.getAttempts();
		if (attempts >= settings.getMaxAttempts()) {
			transitions.failed(delivery, DeliveryEvent.RETRIES_EXHAUSTED, reason);
			return Outcome.FAILED;
		}
		// Truncated to what PostgreSQL stores, because the timer compares its due time exactly.
		Instant nextAttemptAt = clock.instant().plus(settings.backoffAfter(attempts)).truncatedTo(ChronoUnit.MICROS);
		transitions.retrying(delivery, reason, nextAttemptAt);
		UUID deliveryId = Objects.requireNonNull(delivery.getId(), "id");
		timers.schedule(TimerRequest.of(TimerTarget.of(DeliveryStatusTable.RECORD_TYPE, deliveryId), RETRY_ACTION,
				nextAttemptAt)
			.withPayload(Map.of(ATTEMPT_PAYLOAD, Integer.toString(attempts)))
			.withIdempotencyKey(RETRY_ACTION + ":" + deliveryId + ":" + attempts));
		return Outcome.RETRY_SCHEDULED;
	}

	private static boolean isSendable(DeliveryStatus status) {
		return status == DeliveryStatus.PENDING || status == DeliveryStatus.RETRYING;
	}

	private sealed interface Step {

	}

	private record Done(Outcome outcome) implements Step {

	}

	/** A claimed attempt. Holds the address-free text; never logged. */
	private record Claimed(UUID deliveryId, int attempt, NotificationChannel channel, Recipient recipient,
			@Nullable String subject, String body, String languageCode, ChannelAdapter adapter) implements Step {

		@Override
		public String toString() {
			return "Claimed[deliveryId=" + deliveryId + ", attempt=" + attempt + ", channel=" + channel + "]";
		}

	}

}
