package com.homeservice.api.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Provider module settings ({@code home-service.provider}).
 * @param vettingProcessingEnabled whether police clearance and health check documents and stages
 * are accepted. OPEN-QUESTION (P1.B0-C, Q27; https://github.com/zekariass/home-service/pull/44):
 * whether processing them needs the provider's recorded consent, and what it must say, is a legal
 * question the design leaves open. Placeholder: off unless configured, so production refuses them
 * (422 {@code vetting_processing_disabled}) until the owner resolves it; the local and test
 * profiles turn it on.
 */
@ConfigurationProperties("home-service.provider")
public record ProviderProperties(boolean vettingProcessingEnabled) {
}
