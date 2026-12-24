package com.homeservice.api.communications.config;

import java.time.Duration;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

import com.homeservice.api.communications.NotificationChannel;

/**
 * Settings of the notifications core, {@code home-service.communications.*}. The policy values
 * are business decisions that the design leaves open: every default here is <b>illustrative</b>
 * and carries an open question (application.yaml has the same values, with the questions).
 */
@ConfigurationProperties("home-service.communications")
public class CommunicationsProperties {

	/**
	 * Language used when the request names none, and when a channel has no template in the
	 * requested language.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the fallback language,
	 * and whether it differs per market, is not settled. Illustrative.
	 */
	private String fallbackLanguage = "en";

	/**
	 * Market codes whose dates and times are shown in the Ethiopian convention, with the
	 * international one alongside (Design §13.2). Ethiopian display is a user preference in the
	 * design; until users can choose it, notifications in these markets show both.
	 */
	private Set<String> ethiopianDisplayMarkets = new LinkedHashSet<>(Set.of("ET"));

	private final Policy policy = new Policy();

	private final Delivery delivery = new Delivery();

	public String getFallbackLanguage() {
		return fallbackLanguage;
	}

	public void setFallbackLanguage(String fallbackLanguage) {
		this.fallbackLanguage = fallbackLanguage;
	}

	public Set<String> getEthiopianDisplayMarkets() {
		return ethiopianDisplayMarkets;
	}

	public void setEthiopianDisplayMarkets(Set<String> ethiopianDisplayMarkets) {
		this.ethiopianDisplayMarkets = ethiopianDisplayMarkets;
	}

	public Policy getPolicy() {
		return policy;
	}

	public Delivery getDelivery() {
		return delivery;
	}

	/**
	 * Which channels a notice goes to (Design §11: "Customers choose their channel preferences.
	 * Critical notices (security, payment failure, visit cancellation) follow a defined minimum
	 * channel policy").
	 */
	public static class Policy {

		/**
		 * Notification types that are critical notices, by type.
		 * <p>
		 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the design names the
		 * kinds (security, payment failure, visit cancellation) but no list of notification types;
		 * the modules that send them add their types here once the owner confirms each one. Empty
		 * until then.
		 */
		private Set<String> criticalNotificationTypes = new LinkedHashSet<>();

		/**
		 * The channels a critical notice is always sent on, whatever the customer has turned off. A
		 * critical type must have a template on every minimum channel, in the recipient's language or
		 * the fallback language, or it cannot be dispatched.
		 * <p>
		 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the minimum channel
		 * policy is "defined" in the design but its content is not. Illustrative: SMS (reliable on
		 * every phone, Design §11) and the in-app inbox.
		 */
		private Set<NotificationChannel> criticalMinimumChannels = EnumSet.of(NotificationChannel.SMS,
				NotificationChannel.IN_APP);

		/**
		 * The channels that are on for a customer who has not chosen. The in-app inbox is always on.
		 * <p>
		 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): whether channels start
		 * on (opt-out) or off (opt-in) is a consent question per market (Design §13.1 data protection
		 * settings; WhatsApp is opt-in by design). Illustrative: SMS, push and email start on.
		 */
		private Set<NotificationChannel> defaultEnabledChannels = EnumSet.of(NotificationChannel.SMS,
				NotificationChannel.PUSH, NotificationChannel.EMAIL);

		/**
		 * The channels notices to a provider go to, besides the in-app inbox, provided the type has a
		 * template on them. Providers have no preferences yet.
		 * <p>
		 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the design sets no
		 * contact policy for providers (Design §11 lists SMS for provider job offers, but not which
		 * other channels a provider gets, nor whether a provider may opt out). Illustrative: SMS, push
		 * and email.
		 */
		private Set<NotificationChannel> providerChannels = EnumSet.of(NotificationChannel.SMS,
				NotificationChannel.PUSH, NotificationChannel.EMAIL);

		public Set<NotificationChannel> getProviderChannels() {
			return providerChannels;
		}

		public void setProviderChannels(Set<NotificationChannel> providerChannels) {
			this.providerChannels = providerChannels;
		}

		public Set<String> getCriticalNotificationTypes() {
			return criticalNotificationTypes;
		}

		public void setCriticalNotificationTypes(Set<String> criticalNotificationTypes) {
			this.criticalNotificationTypes = criticalNotificationTypes;
		}

		public Set<NotificationChannel> getCriticalMinimumChannels() {
			return criticalMinimumChannels;
		}

		public void setCriticalMinimumChannels(Set<NotificationChannel> criticalMinimumChannels) {
			this.criticalMinimumChannels = criticalMinimumChannels;
		}

		public Set<NotificationChannel> getDefaultEnabledChannels() {
			return defaultEnabledChannels;
		}

		public void setDefaultEnabledChannels(Set<NotificationChannel> defaultEnabledChannels) {
			this.defaultEnabledChannels = defaultEnabledChannels;
		}

	}

	/** Sending and retrying. Engineering values, illustrative. */
	public static class Delivery {

		/** Attempts in total, including the first, before a temporary failure becomes final. */
		private int maxAttempts = 4;

		/** Wait after the first failed attempt. */
		private Duration initialBackoff = Duration.ofSeconds(30);

		/** Longest wait between attempts. */
		private Duration maxBackoff = Duration.ofMinutes(30);

		/** Growth of the wait per failed attempt. */
		private double backoffMultiplier = 4.0;

		/**
		 * How long a claimed attempt is protected from other senders. Must be longer than any
		 * adapter's call timeout: once it runs out, the attempt's outcome counts as unknown.
		 */
		private Duration claimLease = Duration.ofMinutes(2);

		public int getMaxAttempts() {
			return maxAttempts;
		}

		public void setMaxAttempts(int maxAttempts) {
			if (maxAttempts < 1) {
				throw new IllegalArgumentException("max-attempts must be at least 1");
			}
			this.maxAttempts = maxAttempts;
		}

		public Duration getInitialBackoff() {
			return initialBackoff;
		}

		public void setInitialBackoff(Duration initialBackoff) {
			this.initialBackoff = initialBackoff;
		}

		public Duration getMaxBackoff() {
			return maxBackoff;
		}

		public void setMaxBackoff(Duration maxBackoff) {
			this.maxBackoff = maxBackoff;
		}

		public double getBackoffMultiplier() {
			return backoffMultiplier;
		}

		public void setBackoffMultiplier(double backoffMultiplier) {
			if (backoffMultiplier < 1.0) {
				throw new IllegalArgumentException("backoff-multiplier must be at least 1");
			}
			this.backoffMultiplier = backoffMultiplier;
		}

		public Duration getClaimLease() {
			return claimLease;
		}

		public void setClaimLease(Duration claimLease) {
			this.claimLease = claimLease;
		}

		/** The wait before the next attempt, after {@code failedAttempts} (1 or more) failures. */
		public Duration backoffAfter(int failedAttempts) {
			if (failedAttempts < 1) {
				throw new IllegalArgumentException("failedAttempts must be at least 1");
			}
			double millis = initialBackoff.toMillis() * Math.pow(backoffMultiplier, failedAttempts - 1);
			if (millis >= maxBackoff.toMillis()) {
				return maxBackoff;
			}
			return Duration.ofMillis((long) millis);
		}

	}

}
