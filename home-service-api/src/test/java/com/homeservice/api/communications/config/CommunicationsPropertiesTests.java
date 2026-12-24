package com.homeservice.api.communications.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.homeservice.api.communications.NotificationChannel;

/** The illustrative defaults and the retry backoff. */
class CommunicationsPropertiesTests {

	private final CommunicationsProperties properties = new CommunicationsProperties();

	@Test
	void backoffGrowsByTheMultiplierUpToTheMaximum() {
		CommunicationsProperties.Delivery delivery = properties.getDelivery();

		assertThat(delivery.backoffAfter(1)).isEqualTo(Duration.ofSeconds(30));
		assertThat(delivery.backoffAfter(2)).isEqualTo(Duration.ofMinutes(2));
		assertThat(delivery.backoffAfter(3)).isEqualTo(Duration.ofMinutes(8));
		assertThat(delivery.backoffAfter(4)).isEqualTo(Duration.ofMinutes(30));
		assertThat(delivery.backoffAfter(10)).isEqualTo(Duration.ofMinutes(30));
		assertThatIllegalArgumentException().isThrownBy(() -> delivery.backoffAfter(0));
	}

	@Test
	void noNotificationTypeIsCriticalUntilTheOwnerConfirmsOne() {
		assertThat(properties.getPolicy().getCriticalNotificationTypes()).isEmpty();
		assertThat(properties.getPolicy().getCriticalMinimumChannels()).containsExactlyInAnyOrder(NotificationChannel.SMS,
				NotificationChannel.IN_APP);
		assertThat(properties.getPolicy().getDefaultEnabledChannels()).doesNotContain(NotificationChannel.IN_APP);
	}

	@Test
	void settingsOutsideTheirRangeAreRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> properties.getDelivery().setMaxAttempts(0));
		assertThatIllegalArgumentException().isThrownBy(() -> properties.getDelivery().setBackoffMultiplier(0.5));
	}

	@Test
	void applicationYamlBindsTheSameIllustrativeValues() {
		new ApplicationContextRunner().withUserConfiguration(CommunicationsConfiguration.class)
			.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=local")
			.run(context -> {
				CommunicationsProperties bound = context.getBean(CommunicationsProperties.class);
				assertThat(bound.getFallbackLanguage()).isEqualTo("en");
				assertThat(bound.getEthiopianDisplayMarkets()).containsExactly("ET");
				assertThat(bound.getPolicy().getCriticalNotificationTypes()).isEmpty();
				assertThat(bound.getPolicy().getCriticalMinimumChannels())
					.containsExactlyInAnyOrder(NotificationChannel.SMS, NotificationChannel.IN_APP);
				assertThat(bound.getPolicy().getDefaultEnabledChannels()).containsExactlyInAnyOrder(
						NotificationChannel.SMS, NotificationChannel.PUSH, NotificationChannel.EMAIL);
				assertThat(bound.getPolicy().getProviderChannels()).containsExactlyInAnyOrder(NotificationChannel.SMS,
						NotificationChannel.PUSH, NotificationChannel.EMAIL);
				assertThat(bound.getDelivery().getMaxAttempts()).isEqualTo(4);
				assertThat(bound.getDelivery().getClaimLease()).isEqualTo(Duration.ofMinutes(2));
			});
	}

	@Test
	void theTestProfileHasCriticalTestTypesAndShortRetries() {
		new ApplicationContextRunner().withUserConfiguration(CommunicationsConfiguration.class)
			.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=test")
			.run(context -> {
				CommunicationsProperties bound = context.getBean(CommunicationsProperties.class);
				assertThat(bound.getPolicy().getCriticalNotificationTypes()).containsExactly("test.critical-notice",
						"test.critical-notice-without-english");
				assertThat(bound.getDelivery().getInitialBackoff()).isEqualTo(Duration.ofSeconds(1));
			});
	}

}
