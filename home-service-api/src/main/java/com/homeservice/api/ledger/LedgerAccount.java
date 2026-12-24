package com.homeservice.api.ledger;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One account of the chart: its type, its holder (the provider, for provider accounts) and its
 * currency. The market is the current market. An account exists in the database from its first
 * entry; an account without entries has a zero balance.
 *
 * @param type the account type
 * @param providerId the provider who holds the account, for provider account types; {@code null}
 * for platform accounts
 * @param currency the ISO 4217 code of the account's currency
 */
public record LedgerAccount(LedgerAccountType type, @Nullable UUID providerId, String currency) {

	public LedgerAccount {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(currency, "currency");
		if (type.heldPerProvider() != (providerId != null)) {
			throw new IllegalArgumentException(type.heldPerProvider() ? type + " is held per provider: give the provider"
					: type + " is a platform account: it has no provider");
		}
	}

	/** A platform account, for example {@code PLATFORM_REVENUE} in ETB. */
	public static LedgerAccount platform(LedgerAccountType type, String currency) {
		return new LedgerAccount(type, null, currency);
	}

	/**
	 * For logs and messages: the type and currency, never the provider's ID (personal financial
	 * data must not reach logs).
	 */
	@Override
	public String toString() {
		return this.type + " " + this.currency + ((this.providerId != null) ? " (provider account)" : "");
	}

	/** A provider's account, for example their {@code PROVIDER_PAYABLES_AVAILABLE} in ETB. */
	public static LedgerAccount provider(LedgerAccountType type, UUID providerId, String currency) {
		return new LedgerAccount(type, Objects.requireNonNull(providerId, "providerId"), currency);
	}

}
