package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

import com.homeservice.api.HomeServiceApiApplication;
import com.homeservice.api.communications.channel.FakeSmsAdapter;
import com.homeservice.api.communications.delivery.DeliveryAttempts;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;

/**
 * The module publishes its services, views and the recipient-directory port, and keeps its
 * entities, adapters and delivery machinery internal (AGENTS.md section 6).
 */
class CommunicationsModuleTests {

	@Test
	void onlyThePublishedApiIsExposed() {
		ApplicationModule communications = ApplicationModules.of(HomeServiceApiApplication.class)
			.getModuleByName("communications")
			.orElseThrow();

		assertThat(communications.isExposed(NotificationService.class)).isTrue();
		assertThat(communications.isExposed(NotificationPreferenceService.class)).isTrue();
		assertThat(communications.isExposed(RecipientDirectory.class)).isTrue();
		assertThat(communications.isExposed(NotificationDeliveryEntity.class)).isFalse();
		assertThat(communications.isExposed(FakeSmsAdapter.class)).isFalse();
		assertThat(communications.isExposed(DeliveryAttempts.class)).isFalse();
	}

}
