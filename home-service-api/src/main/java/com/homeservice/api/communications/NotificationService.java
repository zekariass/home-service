package com.homeservice.api.communications;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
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
import com.homeservice.api.markets.MarketService;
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

	private final MarketService marketService;

	private final CommunicationsProperties properties;

	private final Clock clock;

	NotificationService(NotificationRepository notifications, NotificationDeliveryRepository deliveries,
			NotificationTemplateRepository templates, ChannelPolicy policy, DeliveryTransitions transitions,
			ApplicationEventPublisher events, MarketLookup markets, MarketService marketService,
			CommunicationsProperties properties, Clock clock) {
		this.notifications = notifications;
		this.deliveries = deliveries;
		this.templates = templates;
		this.policy = policy;
		this.transitions = transitions;
		this.events = events;
		this.markets = markets;
		this.marketService = marketService;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Dispatches a notification, once: renders its templates and commits one {@code PENDING}
	 * delivery per channel, in the caller's transaction. The messages are sent after that
	 * transaction commits, with each delivery's ID as the provider's idempotency key.
	 * <p>
	 * <b>Call it from a listener</b> ({@code @ApplicationModuleListener}) of the domain event, not
	 * inside the transaction that changes the business state: a dispatch failure (a missing
	 * template, a missing argument) throws and rolls back the transaction it runs in, and should
	 * not undo a booking or a payment. The listener's event stays incomplete and is resubmitted.
	 * <p>
	 * <b>Idempotent.</b> If this source event, type and recipient were dispatched before, nothing is
	 * rendered, queued or sent, and the existing notification is returned. Two dispatches of the
	 * same request at the same moment are serialised by a unique constraint: the second one's
	 * transaction fails, and when it is retried (a listener is), it finds the first one.
	 * <p>
	 * <b>Language.</b> The request's language if the market offers it, otherwise the fallback
	 * language; per channel, the template in that language, otherwise in the fallback language.
	 * <p>
	 * <b>Channels</b> (Design §11): those with a template in that language or the fallback, filtered
	 * by the customer's preferences, plus the in-app inbox, plus, for a critical notice, the minimum
	 * channels whatever the customer turned off (see {@code ChannelPolicy}). Preferences are read now:
	 * a retry later sends on the channels chosen here.
	 * <p>
	 * Templates marked {@code needsReview} are sent like the others.
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): whether text that still
	 * needs a native speaker's review may be sent in production is not settled.
	 *
	 * @throws NotificationTemplateNotFoundException if no channel has a template in effect in the
	 *     language or the fallback language, or a critical notice has none on a minimum channel.
	 *     Nothing is saved.
	 * @throws MissingTemplateArgumentException if a template needs an argument the request lacks
	 * @throws NotificationRenderingException if a value does not suit its placeholder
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
			return new DispatchResult(DispatchResult.Outcome.ALREADY_DISPATCHED, view(existing.get()));
		}
		Instant now = clock.instant();
		boolean critical = policy.isCritical(request.notificationType());
		String language = language(request.languageCode(), marketId);

		// Resolve every channel's template, with the language fallback, before deciding anything.
		Map<NotificationChannel, NotificationTemplateEntity> resolved = new EnumMap<>(NotificationChannel.class);
		for (NotificationChannel channel : NotificationChannel.values()) {
			currentTemplate(request.notificationType(), channel, language, now)
				.ifPresent(template -> resolved.put(channel, template));
		}
		if (resolved.isEmpty()) {
			throw new NotificationTemplateNotFoundException(request.notificationType());
		}
		if (critical) {
			Set<NotificationChannel> missing = policy.minimumChannels();
			missing.removeAll(resolved.keySet());
			if (!missing.isEmpty()) {
				throw new NotificationTemplateNotFoundException(request.notificationType(), missing, language,
						properties.getFallbackLanguage());
			}
		}
		Set<NotificationChannel> channels = policy.select(recipient, critical, resolved.keySet());
		if (channels.isEmpty()) {
			log.info("Notification type {} in market {} goes to none of the recipient's channels; nothing is sent",
					request.notificationType(), marketId);
			return new DispatchResult(DispatchResult.Outcome.NO_CHANNEL, null);
		}
		CalendarDisplay display = calendarDisplay(marketId);
		// Render everything before saving, so a rendering failure saves nothing.
		List<Rendered> rendered = new ArrayList<>();
		for (NotificationChannel channel : channels) {
			rendered.add(render(request, channel, Objects.requireNonNull(resolved.get(channel), "template"), display));
		}

		NotificationEntity notification = notifications.save(new NotificationEntity(request.sourceEventId(),
				request.notificationType(), recipient.type(), recipient.id(), critical, language));
		List<NotificationDeliveryEntity> created = new ArrayList<>();
		for (Rendered text : rendered) {
			NotificationDeliveryEntity delivery = deliveries.save(
					new NotificationDeliveryEntity(notification, text.channel(), text.template(), text.subject(), text.body()));
			transitions.created(delivery);
			created.add(delivery);
		}
		// Fails here, inside dispatch, if a concurrent dispatch of the same request got there first.
		notifications.flush();
		events.publishEvent(
				new NotificationQueued(UuidV7.next(), marketId, Objects.requireNonNull(notification.getId(), "id")));
		return new DispatchResult(DispatchResult.Outcome.DISPATCHED, NotificationViews.of(notification, created));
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

	private Optional<NotificationTemplateEntity> currentTemplate(String notificationType, NotificationChannel channel,
			String language, Instant now) {
		Optional<NotificationTemplateEntity> template = templates.findCurrent(notificationType, channel, language, now);
		String fallback = properties.getFallbackLanguage();
		if (template.isEmpty() && !fallback.equals(language)) {
			template = templates.findCurrent(notificationType, channel, fallback, now);
		}
		return template;
	}

	private Rendered render(NotificationRequest request, NotificationChannel channel,
			NotificationTemplateEntity template, CalendarDisplay display) {
		try {
			@Nullable String subject = (channel == NotificationChannel.SMS || template.getSubject() == null) ? null
					: TemplateRenderer.render(template.getSubject(), template.getLanguageCode(), request.arguments(),
							display);
			String body = TemplateRenderer.render(template.getBody(), template.getLanguageCode(), request.arguments(),
					display);
			return new Rendered(channel, template, subject, body);
		}
		catch (TemplateRenderer.MissingArgumentsException missing) {
			throw new MissingTemplateArgumentException(request.notificationType(), channel, missing.missing());
		}
		catch (IllegalArgumentException unsuitable) {
			// The cause's message may quote a value, which may be personal data, so it is not kept.
			throw new NotificationRenderingException(request.notificationType(), channel, template.getTemplateVersion(),
					template.getLanguageCode(), unsuitable.getClass());
		}
	}

	/**
	 * The request's language if the current market offers it, otherwise the fallback language. A
	 * market that is not active is not checked (its languages are not published yet).
	 */
	private String language(@Nullable String requested, UUID marketId) {
		String fallback = properties.getFallbackLanguage();
		if (requested == null) {
			return fallback;
		}
		Optional<Set<String>> offered = MarketLanguages.of(marketService, marketId);
		if (offered.isPresent() && !offered.get().contains(requested)) {
			log.warn("Language {} is not offered in market {}; notification uses {}", requested, marketId, fallback);
			return fallback;
		}
		return requested;
	}

	private record Rendered(NotificationChannel channel, NotificationTemplateEntity template, @Nullable String subject,
			String body) {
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
