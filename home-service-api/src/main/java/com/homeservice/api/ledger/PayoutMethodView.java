package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.PayoutsSettings;

/**
 * A provider's payout method, masked (ledger.yaml PayoutMethod): the account number is never part of
 * it, only its last four characters.
 *
 * @param id the method's ID
 * @param providerId the provider
 * @param status ACTIVE or REPLACED
 * @param channelCode the payout channel
 * @param channelKind how the channel pays
 * @param institutionCode the institution, when the channel needs one
 * @param accountName the account holder's name, as the provider gave it (personal data)
 * @param accountNumberEnding the last four characters of the account number
 * @param createdAt when it was added
 * @param usableFrom {@code createdAt + payoutMethodCoolingOff}: before it, the provider is left out
 * of batches
 * @param replacedAt when it was replaced, for REPLACED
 * @param version its version
 */
public record PayoutMethodView(UUID id, UUID providerId, PayoutMethodStatus status, String channelCode,
		PayoutsSettings.Kind channelKind, @Nullable String institutionCode, String accountName,
		String accountNumberEnding, Instant createdAt, Instant usableFrom, @Nullable Instant replacedAt, long version) {

	public PayoutMethodView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(channelCode, "channelCode");
		Objects.requireNonNull(channelKind, "channelKind");
		Objects.requireNonNull(accountName, "accountName");
		Objects.requireNonNull(accountNumberEnding, "accountNumberEnding");
		Objects.requireNonNull(createdAt, "createdAt");
		Objects.requireNonNull(usableFrom, "usableFrom");
	}

	/** For logs: IDs and codes only, never the account holder's name or any part of the number. */
	@Override
	public String toString() {
		return "PayoutMethodView[id=" + this.id + ", status=" + this.status + ", channelCode=" + this.channelCode + "]";
	}

}
