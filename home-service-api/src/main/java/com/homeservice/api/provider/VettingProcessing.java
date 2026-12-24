package com.homeservice.api.provider;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

/**
 * Whether police clearance and health check documents and stages may be processed (Q27), read on
 * every call. It starts from {@link ProviderProperties#vettingProcessingEnabled()}, which is off
 * unless configured. OPEN-QUESTION (P1.B0-C, Q27; https://github.com/zekariass/home-service/pull/44):
 * see {@link ProviderProperties}.
 */
@Component
class VettingProcessing {

	private final boolean configured;

	private final AtomicBoolean enabled;

	VettingProcessing(ProviderProperties properties) {
		this.configured = properties.vettingProcessingEnabled();
		this.enabled = new AtomicBoolean(this.configured);
	}

	boolean enabled() {
		return this.enabled.get();
	}

	/**
	 * For tests only: integration tests share one application context, so a test that needs the
	 * setting off switches it here and calls {@link #reset()} afterwards. Production code never
	 * calls it.
	 */
	void switchTo(boolean value) {
		this.enabled.set(value);
	}

	/** Back to the configured value. */
	void reset() {
		this.enabled.set(this.configured);
	}

}
