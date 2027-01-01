package com.homeservice.api.markets;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** The cell's adapter list ({@code home-service.markets.integrations.adapters}) refuses to start when wrong. */
class IntegrationAdaptersTests {

	@Test
	void aCodeIsUniqueInTheCellAndOnlyMessagingAdaptersHaveChannels() {
		IntegrationAdapters.Adapter gateway = new IntegrationAdapters.Adapter("fake",
				IntegrationAdapters.Kind.PAYMENT_GATEWAY, null);
		assertThat(new IntegrationAdapters(List.of(gateway)).find("fake")).contains(gateway);
		assertThat(new IntegrationAdapters(null).find("fake")).isEmpty();
		assertThatIllegalArgumentException().isThrownBy(() -> new IntegrationAdapters(List.of(gateway,
				new IntegrationAdapters.Adapter("fake", IntegrationAdapters.Kind.PAYOUT_CHANNEL, List.of()))));
		assertThatIllegalArgumentException().isThrownBy(
				() -> new IntegrationAdapters.Adapter("fake-sms", IntegrationAdapters.Kind.MESSAGING, List.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new IntegrationAdapters.Adapter("fake",
				IntegrationAdapters.Kind.PAYMENT_GATEWAY, List.of(MessagingSettings.Channel.SMS)));
		assertThatIllegalArgumentException().isThrownBy(
				() -> new IntegrationAdapters.Adapter("Fake", IntegrationAdapters.Kind.PAYMENT_GATEWAY, List.of()));
	}

}
