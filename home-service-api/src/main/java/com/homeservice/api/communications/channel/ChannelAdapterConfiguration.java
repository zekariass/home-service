package com.homeservice.api.communications.channel;

import java.util.List;
import java.util.Locale;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.communications.NotificationChannel;

/**
 * Chooses each channel's adapter with {@code home-service.communications.channels.<channel>.adapter}
 * ({@code sms}, {@code push}, {@code email}, {@code in-app}).
 * <p>
 * Only {@code fake} exists, and only the local and test profiles set it. A channel without an
 * adapter (staging and production today) stops the API at start-up with a clear message, rather
 * than accepting notifications it cannot send.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the real providers are not
 * chosen. SMS comes with P1.G2 (decision H.3); push, email and the persisted in-app inbox are later
 * tasks.
 */
@Configuration(proxyBeanMethods = false)
class ChannelAdapterConfiguration {

	static final String PREFIX = "home-service.communications.channels.";

	static String adapterProperty(NotificationChannel channel) {
		return PREFIX + channel.name().toLowerCase(Locale.ROOT).replace('_', '-') + ".adapter";
	}

	@Bean
	@ConditionalOnProperty(name = PREFIX + "sms.adapter", havingValue = "fake")
	FakeSmsAdapter fakeSmsAdapter() {
		return new FakeSmsAdapter();
	}

	@Bean
	@ConditionalOnProperty(name = PREFIX + "push.adapter", havingValue = "fake")
	FakePushAdapter fakePushAdapter() {
		return new FakePushAdapter();
	}

	@Bean
	@ConditionalOnProperty(name = PREFIX + "email.adapter", havingValue = "fake")
	FakeEmailAdapter fakeEmailAdapter() {
		return new FakeEmailAdapter();
	}

	@Bean
	@ConditionalOnProperty(name = PREFIX + "in-app.adapter", havingValue = "fake")
	FakeInAppAdapter fakeInAppAdapter() {
		return new FakeInAppAdapter();
	}

	/** Fails start-up unless every channel has exactly one adapter. */
	@Bean
	ChannelAdapters channelAdapters(List<ChannelAdapter> adapters) {
		return new ChannelAdapters(adapters);
	}

}
