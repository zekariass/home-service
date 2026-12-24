package com.homeservice.api.shared.inbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

import com.homeservice.api.shared.work.RetryProperties;

/**
 * Settings of the webhook inbox processor, {@code homeservice.inbox.*}. The defaults are
 * illustrative engineering values, not business rules.
 */
@ConfigurationProperties("homeservice.inbox")
class WebhookInboxProperties {

	/** Whether this instance processes inbox messages. Storing works either way. */
	private boolean enabled = true;

	/** Wait between polls when nothing is waiting. Illustrative. */
	private Duration pollInterval = Duration.ofSeconds(1);

	/** Most messages claimed per poll. Illustrative. */
	private int batchSize = 20;

	/** How long a claim lasts before another instance may take the message over. Illustrative. */
	private Duration lease = Duration.ofMinutes(5);

	/**
	 * The transaction timeout of one handler run. It is checked only when the next statement runs:
	 * it cannot interrupt a slow outside call, but the first statement after the deadline (at the
	 * latest the final "done" update) fails, which rolls the handler back and schedules a retry.
	 * Must be shorter than the lease, which is checked at startup. Illustrative.
	 */
	private Duration executionTimeout = Duration.ofMinutes(4);

	/** How long shutdown waits for a running handler. Illustrative. */
	private Duration shutdownTimeout = Duration.ofSeconds(30);

	/** Retries of failing handlers. Illustrative. */
	@NestedConfigurationProperty
	private RetryProperties retry = new RetryProperties();

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public Duration getPollInterval() {
		return pollInterval;
	}

	public void setPollInterval(Duration pollInterval) {
		this.pollInterval = pollInterval;
	}

	public int getBatchSize() {
		return batchSize;
	}

	public void setBatchSize(int batchSize) {
		this.batchSize = batchSize;
	}

	public Duration getLease() {
		return lease;
	}

	public void setLease(Duration lease) {
		this.lease = lease;
	}

	public Duration getExecutionTimeout() {
		return executionTimeout;
	}

	public void setExecutionTimeout(Duration executionTimeout) {
		this.executionTimeout = executionTimeout;
	}

	public Duration getShutdownTimeout() {
		return shutdownTimeout;
	}

	public void setShutdownTimeout(Duration shutdownTimeout) {
		this.shutdownTimeout = shutdownTimeout;
	}

	public RetryProperties getRetry() {
		return retry;
	}

	public void setRetry(RetryProperties retry) {
		this.retry = retry;
	}

}
