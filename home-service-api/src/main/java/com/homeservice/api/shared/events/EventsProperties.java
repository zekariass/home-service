package com.homeservice.api.shared.events;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Housekeeping of the event publication registry and the processed-event records,
 * {@code homeservice.events.*}. Retries and staleness of the registry itself are Spring Modulith
 * properties ({@code spring.modulith.events.*}, see application.yaml). The defaults are
 * illustrative engineering values, not business rules.
 */
@ConfigurationProperties("homeservice.events")
class EventsProperties {

	/** Whether this instance resubmits failed publications and purges old records. */
	private boolean housekeepingEnabled = true;

	/** How often failed publications are checked for resubmission. Illustrative. */
	private Duration resubmitInterval = Duration.ofMinutes(1);

	/** Wait before resubmitting a publication that failed once. Illustrative. */
	private Duration resubmitInitialBackoff = Duration.ofMinutes(1);

	/** Longest wait between resubmissions. Illustrative. */
	private Duration resubmitMaxBackoff = Duration.ofHours(1);

	/** Growth of the wait per failed attempt. Illustrative. */
	private double resubmitMultiplier = 2.0;

	/**
	 * Most failed publications read per resubmission run, oldest first, before the backoff filter
	 * picks the due ones. If more than this many are failed at once, newer ones wait until older
	 * ones are resubmitted or abandoned. Illustrative.
	 */
	private int resubmitBatchSize = 1000;

	/** How often old records are purged. Illustrative. */
	private Duration purgeInterval = Duration.ofHours(1);

	/** How long completed publications are kept for inspection. Illustrative. */
	private Duration completedRetention = Duration.ofDays(7);

	/**
	 * How long processed-event records are kept. Must be longer than any redelivery can come late;
	 * illustrative.
	 */
	private Duration processedRetention = Duration.ofDays(30);

	public boolean isHousekeepingEnabled() {
		return housekeepingEnabled;
	}

	public void setHousekeepingEnabled(boolean housekeepingEnabled) {
		this.housekeepingEnabled = housekeepingEnabled;
	}

	public Duration getResubmitInterval() {
		return resubmitInterval;
	}

	public void setResubmitInterval(Duration resubmitInterval) {
		this.resubmitInterval = resubmitInterval;
	}

	public Duration getResubmitInitialBackoff() {
		return resubmitInitialBackoff;
	}

	public void setResubmitInitialBackoff(Duration resubmitInitialBackoff) {
		this.resubmitInitialBackoff = resubmitInitialBackoff;
	}

	public Duration getResubmitMaxBackoff() {
		return resubmitMaxBackoff;
	}

	public void setResubmitMaxBackoff(Duration resubmitMaxBackoff) {
		this.resubmitMaxBackoff = resubmitMaxBackoff;
	}

	public double getResubmitMultiplier() {
		return resubmitMultiplier;
	}

	public void setResubmitMultiplier(double resubmitMultiplier) {
		this.resubmitMultiplier = resubmitMultiplier;
	}

	public int getResubmitBatchSize() {
		return resubmitBatchSize;
	}

	public void setResubmitBatchSize(int resubmitBatchSize) {
		this.resubmitBatchSize = resubmitBatchSize;
	}

	public Duration getPurgeInterval() {
		return purgeInterval;
	}

	public void setPurgeInterval(Duration purgeInterval) {
		this.purgeInterval = purgeInterval;
	}

	public Duration getCompletedRetention() {
		return completedRetention;
	}

	public void setCompletedRetention(Duration completedRetention) {
		this.completedRetention = completedRetention;
	}

	public Duration getProcessedRetention() {
		return processedRetention;
	}

	public void setProcessedRetention(Duration processedRetention) {
		this.processedRetention = processedRetention;
	}

}
