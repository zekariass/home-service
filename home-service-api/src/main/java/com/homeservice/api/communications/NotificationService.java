package com.homeservice.api.communications;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.config.CommunicationsProperties;
import com.homeservice.api.communications.delivery.DeliveryTransitions;
import com.homeservice.api.communications.delivery.NotificationQueued;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.communications.persistence.NotificationRepository;
import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateRepository;
import com.homeservice.api.communications.template.CalendarDisplay;
import com.homeservice.api.communications.template.TemplateRenderer;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketLookup;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: dispatches notifications and reads the delivery log (Design §11). Works in the
 * caller's {@link MarketScope}; "now" comes from the injected {@code Clock}.
 */
@Service
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private final NotificationRepository notifications;

	private final NotificationDeliveryRepository deliveries;

	private final NotificationTemplateRepository templates;

	private final ChannelPolicy policy;

	private final DeliveryTransitions transitions;

	private final ApplicationEventPublisher events;

	private final MarketLookup markets;

	private final CommunicationsProperties properties;

	private final Clock clock;

	NotificationService(NotificationRepository notifications, NotificationDeliveryRepository deliveries,
			NotificationTemplateRepository templates, ChannelPolicy policy, DeliveryTransitions transitions,
			ApplicationEventPublisher events, MarketLookup markets, CommunicationsProperties properties, Clock clock) {
		this.notifications = notifications;
		this.deliveries = deliveries;
		this.templates = templates;
		this.policy = policy;
		this.transitions = transitions;
		this.events = events;
		this.markets = markets;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Dispatches a notification, once: renders its templates and commits one {@code PENDING}
	 * delivery per channel, in the caller's transaction. The messages are sent after that
	 * transaction commits, with each delivery's ID as the provider's idempotency key.
	 * <p>
	 * <b>Idempotent.</b> If this source event, type and recipient were dispatched before, nothing is
	 * rendered, queued or sent, and the existing notification is returned. Two dispatches of the
	 * same request at the same moment are serialised by a unique constraint: the second one's
	 * transaction fails, and when it is retried (a listener is), it finds the first one.
	 * <p>
	 * <b>Channels</b> (Design §11): those the type has a template in effect on, filtered by the
	 * customer's preferences, plus the in-app inbox, plus, for a critical notice, the minimum
	 * channels whatever the customer turned off (see {@code ChannelPolicy}).
	 *
	 * @throws NotificationTemplateNotFoundException if the type has no template in effect, or a
	 *     critical notice has none on a minimum channel
	 * @throws MissingTemplateArgumentException if a template needs an argument the request lacks
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a market scope
	 */
	@Transactional
	public DispatchResult dispatch(NotificationRequest request) {
		UUID marketId = MarketScope.require();
		Recipient recipient = request.recipient();
		Optional<NotificationEntity> existing = notifications
			.findBySourceEventIdAndNotificationTypeAndRecipientTypeAndRecipientId(request.sourceEventId(),
					request.notificationType(), recipient.type(), recipient.id());
		if (existing.isPresent()) {
			return new DispatchResult(view(existing.get()), false);
		}
		Instant now = clock.instant();
		boolean critical = policy.isCritical(request.notificationType());
		String language = (request.languageCode() != null) ? request.languageCode() : properties.getFallbackLanguage();
		Set<NotificationChannel> withTemplate = channelsInEffect(request.notificationType(), now);
		if (withTemplate.isEmpty()) {
			throw new NotificationTemplateNotFoundException(request.notificationType());
		}
		if (critical) {
			Set<NotificationChannel> missing = policy.minimumChannels();
			missing.removeAll(withTemplate);
			if (!missing.isEmpty()) {
				throw new NotificationTemplateNotFoundException(request.notificationType(), missing);
			}
		}
		Set<NotificationChannel> channels = policy.select(recipient, critical, withTemplate);
		CalendarDisplay display = calendarDisplay(marketId);

		NotificationEntity notification = notifications.save(new NotificationEntity(request.sourceEventId(),
				request.notificationType(), recipient.type(), recipient.id(), critical, language));
		List<NotificationDeliveryEntity> created = new ArrayList<>();
		for (NotificationChannel channel : channels) {
			Optional<NotificationTemplateEntity> template = currentTemplate(request.notificationType(), channel, language,
					now);
			if (template.isEmpty()) {
				// The channel's templates exist only in languages other than this one and the fallback.
				log.warn("Notification type {} has no template on {} in {} or {} in market {}; not sent on {}",
						request.notificationType(), channel, language, properties.getFallbackLanguage(), marketId, channel);
				continue;
			}
			NotificationDeliveryEntity delivery = deliveries
				.save(render(request, channel, template.get(), notification, display));
			transitions.created(delivery);
			created.add(delivery);
		}
		// Fails here, inside dispatch, if a concurrent dispatch of the same request got there first.
		notifications.flush();
		if (!created.isEmpty()) {
			events.publishEvent(
					new NotificationQueued(UuidV7.next(), marketId, Objects.requireNonNull(notification.getId(), "id")));
		}
		return new DispatchResult(NotificationViews.of(notification, created), true);
	}

	/** A notification and its delivery log, in the current market. */
	@Transactional(readOnly = true)
	public Optional<NotificationView> find(UUID notificationId) {
		MarketScope.require();
		return notifications.findById(notificationId).map(this::view);
	}

	/** The notification dispatched for a source event, type and recipient, if any. */
	@Transactional(readOnly = true)
	public Optional<NotificationView> find(UUID sourceEventId, String notificationType, Recipient recipient) {
		MarketScope.require();
		return notifications
			.findBySourceEventIdAndNotificationTypeAndRecipientTypeAndRecipientId(sourceEventId, notificationType,
					recipient.type(), recipient.id())
			.map(this::view);
	}

	private NotificationView view(NotificationEntity notification) {
		return NotificationViews.of(notification,
				deliveries.findByNotificationIdOrderByChannel(Objects.requireNonNull(notification.getId(), "id")));
	}

	private Set<NotificationChannel> channelsInEffect(String notificationType, Instant now) {
		List<NotificationChannel> found = templates.findChannelsInEffect(notificationType, now);
		return found.isEmpty() ? EnumSet.noneOf(NotificationChannel.class) : EnumSet.copyOf(found);
	}

	private Optional<NotificationTemplateEntity> currentTemplate(String notificationType, NotificationChannel channel,
			String language, Instant now) {
		Optional<NotificationTemplateEntity> template = templates.findCurrent(notificationType, channel, language, now);
		String fallback = properties.getFallbackLanguage();
		if (template.isEmpty() && !fallback.equals(language)) {
			template = templates.findCurrent(notificationType, channel, fallback, now);
		}
		return template;
	}

	private NotificationDeliveryEntity render(NotificationRequest request, NotificationChannel channel,
			NotificationTemplateEntity template, NotificationEntity notification, CalendarDisplay display) {
		try {
			@Nullable String subject = (channel == NotificationChannel.SMS || template.getSubject() == null) ? null
					: TemplateRenderer.render(template.getSubject(), template.getLanguageCode(), request.arguments(),
							display);
			String body = TemplateRenderer.render(template.getBody(), template.getLanguageCode(), request.arguments(),
					display);
			return new NotificationDeliveryEntity(notification, channel, template, subject, body);
		}
		catch (TemplateRenderer.MissingArgumentsException missing) {
			throw new MissingTemplateArgumentException(request.notificationType(), channel, missing.missing());
		}
	}

	private CalendarDisplay calendarDisplay(UUID marketId) {
		for (String code : properties.getEthiopianDisplayMarkets()) {
			if (markets.findMarketId(code).filter(marketId::equals).isPresent()) {
				return CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL;
			}
		}
		return CalendarDisplay.INTERNATIONAL;
	}

}
