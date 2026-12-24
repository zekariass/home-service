package com.homeservice.api.communications.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.homeservice.api.communications.NotificationChannel;

/**
 * One adapter per channel, chosen by property; only the local and test profiles choose the fakes,
 * and without an adapter for every channel the API refuses to start.
 */
class ChannelAdapterConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(ChannelAdapterConfiguration.class);

	@Test
	void everyChannelGetsItsFakeWhenThePropertiesAskForIt() {
		runner.withPropertyValues("home-service.communications.channels.sms.adapter=fake",
				"home-service.communications.channels.push.adapter=fake",
				"home-service.communications.channels.email.adapter=fake",
				"home-service.communications.channels.in-app.adapter=fake")
			.run(context -> {
				ChannelAdapters adapters = context.getBean(ChannelAdapters.class);
				assertThat(adapters.of(NotificationChannel.SMS)).isInstanceOf(FakeSmsAdapter.class);
				assertThat(adapters.of(NotificationChannel.PUSH)).isInstanceOf(FakePushAdapter.class);
				assertThat(adapters.of(NotificationChannel.EMAIL)).isInstanceOf(FakeEmailAdapter.class);
				assertThat(adapters.of(NotificationChannel.IN_APP)).isInstanceOf(FakeInAppAdapter.class);
			});
	}

	@Test
	void aChannelWithoutAnAdapterStopsStartUp() {
		runner.withPropertyValues("home-service.communications.channels.sms.adapter=fake")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasMessageContaining("No adapter for channel PUSH")
				.hasMessageContaining("home-service.communications.channels.push.adapter"));
	}

	@Test
	void twoAdaptersForOneChannelAreRefused() {
		assertThatIllegalStateException()
			.isThrownBy(() -> new ChannelAdapters(List.of(new FakeSmsAdapter(), new FakeSmsAdapter())))
			.withMessageContaining("Two adapters for channel SMS");
	}

	@ParameterizedTest
	@ValueSource(strings = { "local", "test" })
	void localAndTestUseTheFakes(String profile) {
		runner.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=" + profile)
			.run(context -> assertThat(context).hasNotFailed().hasSingleBean(ChannelAdapters.class));
	}

	@ParameterizedTest
	@ValueSource(strings = { "staging", "prod" })
	void stagingAndProdRefuseToStartUntilRealProvidersExist(String profile) {
		runner.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=" + profile)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void theFakeRecordsEveryCallEvenWithTheSameKey() {
		FakeSmsAdapter sms = new FakeSmsAdapter();
		OutboundMessage message = new OutboundMessage(java.util.UUID.randomUUID(), NotificationChannel.SMS,
				"fake-sms:customer:1", null, "Illustrative", "en");

		sms.send(message);
		sms.send(message);

		assertThat(sms.callsTo("fake-sms:customer:1")).hasSize(2);
		assertThat(sms.deduplicatesRepeats()).isFalse();
	}

}
