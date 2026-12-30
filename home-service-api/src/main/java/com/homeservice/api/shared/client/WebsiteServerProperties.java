package com.homeservice.api.shared.client;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The website server's credential as configured, {@code home-service.website-server.*}: only the
 * SHA-256 of its {@code X-Service-Key}, from the secrets manager in staging and production
 * (environment variables), never the key itself. Read only by {@link WebsiteServerKeys}.
 *
 * @param serviceKeyHash the SHA-256 (lower-case hex) of the website server's key
 * @param previousServiceKeyHash during a rotation, the hash of the previous key
 */
@ConfigurationProperties("home-service.website-server")
record WebsiteServerProperties(@Nullable String serviceKeyHash, @Nullable String previousServiceKeyHash) {
}
