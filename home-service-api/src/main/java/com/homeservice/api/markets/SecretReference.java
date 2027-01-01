package com.homeservice.api.markets;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * NAMES a credential in the cell's secrets manager (markets.yaml SecretReference, SECRETS); it is
 * never the credential. The name lies under the market's namespace {@code markets/<code>/}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SecretReference(String secretName, @Nullable String keyId) {

}
