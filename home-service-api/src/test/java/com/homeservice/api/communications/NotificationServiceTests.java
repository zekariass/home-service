package com.homeservice.api.communications;

import static com.homeservice.api.communications.NotificationChannel.EMAIL;
import static com.homeservice.api.communications.NotificationChannel.IN_APP;
import static com.homeservice.api.communications.NotificationChannel.PUSH;
import static com.homeservice.api.communications.NotificationChannel.SMS;
import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static com.homeservice.api.communications.TestEntities.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.communications.config.CommunicationsProperties;
import com.homeservice.api.communications.delivery.DeliveryTransitions;
import com.homeservice.api.communications.delivery.NotificationQueued;
import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceEntity;
import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceRepository;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.communications.persistence.NotificationRepository;
import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateRepository;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketLookup;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * Dispatch with the repositories mocked: idempotency, the channel policy (preferences, the in-app
 * inbox, the minimum channels of a critical notice), language fallback and rendering.
 */
class NotificationServiceTests {

	private static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");

	private static final String NOTICE = "test.ordinary-notice";

	private static final String CRITICAL = "test.critical-notice";

	private final TestClock clock = new TestClock().fixAt(NOW);

	private final NotificationRepository notifications = mock();

	private final NotificationDeliveryRepository deliveries = mock();

	private final NotificationTemplateRepository templates = mock();

	private final CustomerNotificationPreferenceRepository preferences = mock();

	private final StatusHistory history = mock();

	private final ApplicationEventPublisher events = mock();

	private final CommunicationsProperties properties = new CommunicationsProperties();

	private final MarketLookup markets = code -> switch (code) {
		case "ET" -> Optional.of(ETHIOPIA);
		case "UG" -> Optional.of(UGANDA);
		default -> Optional.empty();
	};

	private final MarketService marketService = mock();

	private final NotificationService service = new NotificationService(notifications, deliveries, templates,
			new ChannelPolicy(properties, preferences), new DeliveryTransitions(history, clock), events, markets,
			marketService, properties, clock);

	private final Recipient customer = Recipient.customer(UuidV7.next());

	private final List<NotificationDeliveryEntity> saved = new ArrayList<>();

	@BeforeEach
	void setUp() {
		properties.getPolicy().getCriticalNotificationTypes().add(CRITICAL);
		given(notifications.save(any())).willAnswer(call -> TestEntities.persisted(call.getArgument(0), NOW));
		given(deliveries.save(any())).willAnswer(call -> {
			NotificationDeliveryEntity delivery = TestEntities.persisted(call.getArgument(0), NOW);
			saved.add(delivery);
			return delivery;
		});
		given(templates.findCurrent(anyString(), any(), anyString(), any())).willReturn(Optional.empty());
		given(marketService.findMarket(ETHIOPIA)).willReturn(Optional.of(ethiopia(true)));
	}

	/** Ethiopia as the markets module publishes it, offering am and en. */
	private static MarketView ethiopia(boolean active) {
		return new MarketView(ETHIOPIA, "ET", "Ethiopia", new CurrencyView("ETB", 2, "Ethiopian birr"),
				List.of(new LanguageView("am", "Amharic", "Ethi"), new LanguageView("en", "English", "Latn")),
				ZoneId.of("Africa/Addis_Ababa"), active);
	}

	private void templatesOn(String type, NotificationChannel... channels) {
		for (NotificationChannel channel : channels) {
			template(type, channel, "en", "Illustrative " + channel + " text for {name}");
		}
	}

	private NotificationTemplateEntity template(String type, NotificationChannel channel, String language, String body) {
		NotificationTemplateEntity template = TestEntities.template(type, channel, language, 1, body, NOW);
		given(templates.findCurrent(type, channel, language, NOW)).willReturn(Optional.of(template));
		return template;
	}

	private void optOut(NotificationChannel... channels) {
		List<CustomerNotificationPreferenceEntity> rows = new ArrayList<>();
		for (NotificationChannel channel : channels) {
			rows.add(new CustomerNotificationPreferenceEntity(customer.id(), channel, false));
		}
		given(preferences.findByCustomerId(customer.id())).willReturn(rows);
	}

	private DispatchResult dispatch(NotificationRequest request) {
		return MarketScope.call(ETHIOPIA, () -> service.dispatch(request));
	}

	private NotificationRequest request(String type) {
		return NotificationRequest.of(UuidV7.next(), type, customer).withArgument("name", TemplateArgument.text("Test"));
	}

	@Test
	void aFirstDispatchQueuesOnePendingDeliveryPerChannelAndOneEvent() {
		templatesOn(NOTICE, SMS, PUSH, IN_APP);

		DispatchResult result = dispatch(request(NOTICE));

		assertThat(result.newlyDispatched()).isTrue();
		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(SMS, PUSH, IN_APP);
		assertThat(result.notification().deliveries()).extracting(DeliveryView::status)
			.containsOnly(DeliveryStatus.PENDING);
		assertThat(saved).extracting(NotificationDeliveryEntity::getBody)
			.containsExactly("Illustrative SMS text for Test", "Illustrative PUSH text for Test",
					"Illustrative IN_APP text for Test");
		verify(history, times(3)).recordTransition(any(com.homeservice.api.administration.StatusChange.class));
		verify(events).publishEvent(any(NotificationQueued.class));
	}

	@Test
	void theSameEventDispatchedAgainQueuesAndSendsNothing() {
		templatesOn(NOTICE, SMS, IN_APP);
		NotificationRequest request = request(NOTICE);
		NotificationEntity first = TestEntities.persisted(new NotificationEntity(request.sourceEventId(), NOTICE,
				RecipientType.CUSTOMER, customer.id(), false, "en"), NOW);
		given(notifications.findBySourceEventIdAndNotificationTypeAndRecipientTypeAndRecipientId(request.sourceEventId(),
				NOTICE, RecipientType.CUSTOMER, customer.id()))
			.willReturn(Optional.of(first));

		DispatchResult result = dispatch(request);

		assertThat(result.newlyDispatched()).isFalse();
		assertThat(result.notification().id()).isEqualTo(first.getId());
		verify(notifications, never()).save(any());
		verify(deliveries, never()).save(any());
		verify(events, never()).publishEvent(any(Object.class));
	}

	@Test
	void anOrdinaryNoticeRespectsTheCustomersOptOut() {
		templatesOn(NOTICE, SMS, PUSH, IN_APP);
		optOut(SMS);

		DispatchResult result = dispatch(request(NOTICE));

		assertThat(result.notification().critical()).isFalse();
		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(PUSH, IN_APP);
	}

	@Test
	void aCriticalNoticeIgnoresTheOptOutOnTheMinimumChannels() {
		templatesOn(CRITICAL, SMS, PUSH, IN_APP);
		optOut(SMS, PUSH);

		DispatchResult result = dispatch(request(CRITICAL));

		assertThat(result.notification().critical()).isTrue();
		// SMS and the inbox are the minimum channels; push is not, so the opt-out still holds there.
		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(SMS, IN_APP);
	}

	@Test
	void theInAppInboxGetsEveryNotification() {
		templatesOn(NOTICE, SMS, PUSH, EMAIL, IN_APP);
		optOut(SMS, PUSH, EMAIL);

		DispatchResult result = dispatch(request(NOTICE));

		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(IN_APP);
	}

	@Test
	void onlyChannelsWithATemplateAreUsed() {
		templatesOn(NOTICE, SMS);

		DispatchResult result = dispatch(request(NOTICE));

		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(SMS);
	}

	@Test
	void aProviderGetsTheConfiguredProviderChannelsAndTheInbox() {
		templatesOn(NOTICE, SMS, PUSH, EMAIL, IN_APP);
		properties.getPolicy().setProviderChannels(EnumSet.of(SMS));
		Recipient provider = Recipient.provider(UuidV7.next());

		DispatchResult result = dispatch(NotificationRequest.of(UuidV7.next(), NOTICE, provider)
			.withArgument("name", TemplateArgument.text("Test")));

		assertThat(result.notification().deliveries()).extracting(DeliveryView::channel).containsExactly(SMS, IN_APP);
		verify(preferences, never()).findByCustomerId(any());
	}

	@Test
	void aTypeWithoutTemplatesCannotBeDispatched() {
		assertThatExceptionOfType(NotificationTemplateNotFoundException.class).isThrownBy(() -> dispatch(request(NOTICE)));
		verify(notifications, never()).save(any());
	}

	@Test
	void aCriticalNoticeWithoutATemplateOnAMinimumChannelCannotBeDispatched() {
		templatesOn(CRITICAL, PUSH, IN_APP);

		assertThatExceptionOfType(NotificationTemplateNotFoundException.class)
			.isThrownBy(() -> dispatch(request(CRITICAL)))
			.withMessageContaining("[SMS]");
		verify(notifications, never()).save(any());
	}

	@Test
	void aCriticalNoticeWhoseMinimumChannelHasATemplateOnlyInAnotherLanguageCannotBeDispatched() {
		template(CRITICAL, SMS, "am", "የናሙና {name}");
		template(CRITICAL, IN_APP, "en", "Illustrative {name}");

		assertThatExceptionOfType(NotificationTemplateNotFoundException.class)
			.isThrownBy(() -> dispatch(request(CRITICAL).inLanguage("en")))
			.withMessageContaining("[SMS]");
		verify(notifications, never()).save(any());
		verify(deliveries, never()).save(any());
		verify(events, never()).publishEvent(any(Object.class));
	}

	@Test
	void aTypeWhoseTemplatesAreAllInOtherLanguagesCannotBeDispatched() {
		template(NOTICE, SMS, "am", "የናሙና {name}");

		assertThatExceptionOfType(NotificationTemplateNotFoundException.class)
			.isThrownBy(() -> dispatch(request(NOTICE).inLanguage("en")));
		verify(notifications, never()).save(any());
	}

	@Test
	void aCustomerWhoGetsNoneOfTheTypesChannelsGetsNothingAndNothingIsSaved() {
		templatesOn(NOTICE, SMS);
		optOut(SMS);

		DispatchResult result = dispatch(request(NOTICE));

		assertThat(result.outcome()).isEqualTo(DispatchResult.Outcome.NO_CHANNEL);
		assertThat(result.notification()).isNull();
		assertThat(result.newlyDispatched()).isFalse();
		verify(notifications, never()).save(any());
		verify(events, never()).publishEvent(any(Object.class));
	}

	@Test
	void aValueThatDoesNotSuitItsPlaceholderFailsWithoutSavingOrQuotingTheValue() {
		template(NOTICE, SMS, "en", "{count, plural, one {One visit} other {# visits}}");
		NotificationRequest request = NotificationRequest.of(UuidV7.next(), NOTICE, customer)
			.withArgument("count", TemplateArgument.text("Test Customer One"));

		assertThatExceptionOfType(NotificationRenderingException.class).isThrownBy(() -> dispatch(request))
			.withMessageContaining("SMS")
			.withMessageNotContaining("Test Customer One");
		verify(notifications, never()).save(any());
	}

	@Test
	void aRegionInTheLanguageTagIsDropped() {
		template(NOTICE, SMS, "am", "የናሙና {name}");

		DispatchResult result = dispatch(request(NOTICE).inLanguage("am-ET"));

		assertThat(result.notification().languageCode()).isEqualTo("am");
		assertThat(result.notification().deliveries()).extracting(DeliveryView::languageCode).containsExactly("am");
	}

	@Test
	void aLanguageTheMarketDoesNotOfferFallsBackToTheFallbackLanguage() {
		templatesOn(NOTICE, SMS);
		// Ethiopia offers am and en, so a template in om, were there one, is not used.
		template(NOTICE, SMS, "om", "Illustrative om text for {name}");

		DispatchResult result = dispatch(request(NOTICE).inLanguage("om"));

		assertThat(result.notification().languageCode()).isEqualTo("en");
		assertThat(saved).extracting(NotificationDeliveryEntity::getBody).containsExactly("Illustrative SMS text for Test");
	}

	@Test
	void aMarketThatIsNotActiveYetIsCheckedForItsLanguagesToo() {
		given(marketService.findMarket(ETHIOPIA)).willReturn(Optional.of(ethiopia(false)));
		templatesOn(NOTICE, SMS);
		template(NOTICE, SMS, "om", "Illustrative om text for {name}");

		DispatchResult result = dispatch(request(NOTICE).inLanguage("om"));

		assertThat(result.notification().languageCode()).isEqualTo("en");
		assertThat(saved).extracting(NotificationDeliveryEntity::getBody).containsExactly("Illustrative SMS text for Test");
	}

	@Test
	void theRequestedLanguageIsUsedAndTheFallbackLanguageFillsGaps() {
		template(NOTICE, SMS, "am", "የናሙና {name}");
		template(NOTICE, IN_APP, "en", "Illustrative {name}");

		DispatchResult result = dispatch(request(NOTICE).inLanguage("am"));

		assertThat(result.notification().languageCode()).isEqualTo("am");
		assertThat(result.notification().deliveries()).extracting(DeliveryView::languageCode).containsExactly("am", "en");
		assertThat(saved).extracting(NotificationDeliveryEntity::getBody).containsExactly("የናሙና Test", "Illustrative Test");
	}

	@Test
	void aMissingArgumentStopsTheDispatch() {
		templatesOn(NOTICE, SMS);

		assertThatExceptionOfType(MissingTemplateArgumentException.class)
			.isThrownBy(() -> dispatch(NotificationRequest.of(UuidV7.next(), NOTICE, customer)))
			.withMessageContaining("[name]");
		verify(events, never()).publishEvent(any(Object.class));
	}

	@Test
	void datesAreShownInTheEthiopianCalendarInEthiopiaOnly() {
		given(templates.findCurrent(eq(NOTICE), eq(SMS), eq("en"), any()))
			.willReturn(Optional.of(TestEntities.template(NOTICE, SMS, "en", 1, "On {day} at {time}", NOW)));
		NotificationRequest request = NotificationRequest.of(UuidV7.next(), NOTICE, customer)
			.withArgument("day", TemplateArgument.date(LocalDate.of(2026, 12, 24)))
			.withArgument("time", TemplateArgument.time(LocalTime.of(8, 0)));

		MarketScope.run(ETHIOPIA, () -> service.dispatch(request));
		MarketScope.run(UGANDA, () -> service.dispatch(request));

		assertThat(saved).extracting(NotificationDeliveryEntity::getBody)
			.containsExactly("On Tahsas 15, 2019 (December 24, 2026) at 8:00 AM (2:00 local time)",
					"On December 24, 2026 at 8:00 AM");
	}

	@Test
	void aRequestNeverPrintsItsArgumentValues() {
		NotificationRequest request = NotificationRequest.of(UuidV7.next(), NOTICE, customer)
			.withArgument("name", TemplateArgument.text("Test Customer One"));

		assertThat(request.toString()).contains("name").doesNotContain("Test Customer One");
	}

	@Test
	void malformedNotificationTypesAreRejected() {
		UUID event = UuidV7.next();

		org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
			.isThrownBy(() -> NotificationRequest.of(event, "Visit Cancelled", customer));
	}

	@Test
	void preferencesShowDefaultsChoicesAndTheMinimumChannels() {
		optOut(SMS);
		NotificationPreferenceService preferenceService = new NotificationPreferenceService(preferences,
				new ChannelPolicy(properties, preferences));

		NotificationPreferencesView view = MarketScope.call(ETHIOPIA, () -> preferenceService.get(customer.id()));

		assertThat(view.channels()).containsExactly(new ChannelPreferenceView(SMS, false, true, true),
				new ChannelPreferenceView(PUSH, true, true, false), new ChannelPreferenceView(EMAIL, true, true, false),
				new ChannelPreferenceView(IN_APP, true, false, true));
	}

	@Test
	void theInAppInboxCannotBeTurnedOff() {
		NotificationPreferenceService preferenceService = new NotificationPreferenceService(preferences,
				new ChannelPolicy(properties, preferences));

		assertThatExceptionOfType(ChannelOptOutNotAllowedException.class).isThrownBy(
				() -> MarketScope.run(ETHIOPIA, () -> preferenceService.update(customer.id(), Map.of(IN_APP, false))));
		verify(preferences, never()).save(any());
	}

}
