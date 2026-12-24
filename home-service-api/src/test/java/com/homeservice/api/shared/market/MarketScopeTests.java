package com.homeservice.api.shared.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class MarketScopeTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	@AfterEach
	void endSimulatedTransaction() {
		TransactionSynchronizationManager.setActualTransactionActive(false);
	}

	@Test
	void outsideAScopeThereIsNoCurrentMarket() {
		assertThat(MarketScope.current()).isEmpty();
		assertThatThrownBy(MarketScope::require).isInstanceOf(MarketScopeRequiredException.class);
		assertThat(new MarketTenantResolver().resolveCurrentTenantIdentifier()).isEqualTo(MarketScope.NO_MARKET);
	}

	@Test
	void theMarketIsCurrentForTheDurationOfTheCallOnly() {
		UUID seen = MarketScope.call(ETHIOPIA, MarketScope::require);

		assertThat(seen).isEqualTo(ETHIOPIA);
		assertThat(MarketScope.current()).isEmpty();
	}

	/**
	 * Hibernate checks this for its own "current sessions"; for Spring's transaction-bound sessions
	 * the guard in {@code insideATransactionTheMarketCannotChange} does the same job.
	 */
	@Test
	void hibernateIsAskedToRejectASessionReusedUnderAnotherMarket() {
		assertThat(new MarketTenantResolver().validateExistingCurrentSessions()).isTrue();
		assertThat(new MarketTenantResolver().isRoot(ETHIOPIA)).isFalse();
	}

	@Test
	void hibernateIsGivenTheCurrentMarket() {
		MarketScope.run(UGANDA,
				() -> assertThat(new MarketTenantResolver().resolveCurrentTenantIdentifier()).isEqualTo(UGANDA));
	}

	@Test
	void theScopeEndsEvenWhenTheOperationFails() {
		assertThatIllegalStateException().isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> {
			throw new IllegalStateException("boom");
		}));

		assertThat(MarketScope.current()).isEmpty();
	}

	@Test
	void outsideATransactionANestedScopeMayNameAnotherMarket() {
		MarketScope.run(ETHIOPIA, () -> {
			assertThat(MarketScope.call(UGANDA, MarketScope::current)).contains(UGANDA);
			assertThat(MarketScope.current()).contains(ETHIOPIA);
		});
	}

	@Test
	void insideATransactionTheMarketCannotChange() {
		MarketScope.run(ETHIOPIA, () -> {
			TransactionSynchronizationManager.setActualTransactionActive(true);

			assertThatIllegalStateException().isThrownBy(() -> MarketScope.run(UGANDA, () -> { }))
				.withMessageContaining("enter the market scope before the transaction starts");
			assertThat(MarketScope.call(ETHIOPIA, MarketScope::require)).isEqualTo(ETHIOPIA);
		});
	}

	@Test
	void aTransactionStartedWithoutAMarketCannotEnterOne() {
		TransactionSynchronizationManager.setActualTransactionActive(true);

		assertThatIllegalStateException().isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> { }))
			.withMessageContaining("started in no market");
	}

	@Test
	void theNoMarketPlaceholderIsNotAMarket() {
		assertThatIllegalArgumentException().isThrownBy(() -> MarketScope.run(MarketScope.NO_MARKET, () -> { }));
	}

	@Test
	void anotherThreadDoesNotInheritTheScope() {
		Optional<UUID> seenOnAnotherThread = MarketScope.call(ETHIOPIA,
				() -> CompletableFuture.supplyAsync(MarketScope::current).join());

		assertThat(seenOnAnotherThread).isEmpty();
	}

}
