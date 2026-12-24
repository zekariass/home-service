package com.homeservice.api.communications;

import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static com.homeservice.api.communications.TestEntities.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/**
 * Customer channel preferences through the published service: stored per customer and market,
 * defaults where the customer has not chosen, and the in-app inbox always on. There is no HTTP
 * endpoint yet (it comes once identity and access gives a customer principal).
 */
@IntegrationTest
class NotificationPreferenceIntegrationTest {

	@Autowired
	NotificationPreferenceService preferences;

	@Autowired
	JdbcClient jdbc;

	private final UUID customerId = UuidV7.next();

	@AfterEach
	void deleteThisTestsRows() {
		jdbc.sql("DELETE FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customerId)
			.update();
	}

	@Test
	void aCustomerWhoHasNotChosenGetsTheDefaults() {
		NotificationPreferencesView view = MarketScope.call(ETHIOPIA, () -> preferences.get(customerId));

		assertThat(view.channels()).extracting(ChannelPreferenceView::channel)
			.containsExactly(NotificationChannel.SMS, NotificationChannel.PUSH, NotificationChannel.EMAIL,
					NotificationChannel.IN_APP);
		assertThat(view.channels()).extracting(ChannelPreferenceView::enabled).containsOnly(true);
	}

	@Test
	void choicesAreKeptPerCustomerAndMarket() {
		MarketScope.run(ETHIOPIA, () -> preferences.update(customerId, Map.of(NotificationChannel.SMS, false)));
		MarketScope.run(ETHIOPIA, () -> preferences.update(customerId, Map.of(NotificationChannel.EMAIL, false)));
		MarketScope.run(ETHIOPIA, () -> preferences.update(customerId, Map.of(NotificationChannel.EMAIL, true)));

		assertThat(MarketScope.call(ETHIOPIA, () -> preferences.get(customerId)).channels())
			.extracting(channel -> channel.channel() + "=" + channel.enabled())
			.containsExactly("SMS=false", "PUSH=true", "EMAIL=true", "IN_APP=true");
		assertThat(MarketScope.call(UGANDA, () -> preferences.get(customerId)).channels())
			.as("another market has its own choices")
			.allSatisfy(channel -> assertThat(channel.enabled()).isTrue());
		assertThat(jdbc.sql("SELECT count(*) FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customerId)
			.query(Integer.class)
			.single()).isEqualTo(2);
	}

	@Test
	void theInAppInboxCannotBeTurnedOff() {
		assertThatExceptionOfType(ChannelOptOutNotAllowedException.class).isThrownBy(() -> MarketScope.run(ETHIOPIA,
				() -> preferences.update(customerId, Map.of(NotificationChannel.IN_APP, false))));
	}

	@Test
	void theMinimumChannelsAreShownAsStillUsedForCriticalNotices() {
		NotificationPreferencesView view = MarketScope.call(ETHIOPIA, () -> preferences.get(customerId));

		assertThat(view.channels()).filteredOn(ChannelPreferenceView::criticalNoticesStillSent)
			.extracting(ChannelPreferenceView::channel)
			.containsExactly(NotificationChannel.SMS, NotificationChannel.IN_APP);
	}

	@Test
	void preferencesNeedAMarket() {
		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> preferences.get(customerId));
	}

}
