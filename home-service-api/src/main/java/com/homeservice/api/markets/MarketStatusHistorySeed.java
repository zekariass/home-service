package com.homeservice.api.markets;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryConflictException;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starts the status history of every market seeded by a migration (Ethiopia LIVE, Uganda DRAFT),
 * whose history a migration cannot write: at start-up, a market without a {@code markets.market}
 * timeline gets its current status as its first entry, so its later go-live continues it. A market
 * created in Admin records its own. Repeating it changes nothing; a second instance starting at the
 * same time loses the race on the history's sequence and skips the market.
 */
@Component
class MarketStatusHistorySeed {

	static final Actor SEED = Actor.system("markets-seed");

	private static final Logger log = LoggerFactory.getLogger(MarketStatusHistorySeed.class);

	private final MarketRepository markets;

	private final StatusHistory history;

	private final TransactionTemplate transactions;

	MarketStatusHistorySeed(MarketRepository markets, StatusHistory history, TransactionTemplate transactions) {
		this.markets = markets;
		this.history = history;
		this.transactions = transactions;
	}

	@EventListener(ApplicationReadyEvent.class)
	void recordSeededStatuses() {
		for (MarketEntity market : this.markets.findAll()) {
			UUID marketId = Objects.requireNonNull(market.getId());
			MarketScope.run(marketId, () -> record(marketId));
		}
	}

	private void record(UUID marketId) {
		try {
			this.transactions.executeWithoutResult(status -> {
				if (!this.history.timeline(marketId, MarketSetupTables.MARKET_RECORD, marketId).isEmpty()) {
					return;
				}
				MarketEntity market = this.markets.findById(marketId).orElseThrow();
				this.history.recordTransition(StatusChange.created(MarketSetupTables.MARKET_RECORD, marketId, marketId,
						MarketStatus.of(market.isActive()), "SEED", SEED, "migration",
						"Status of a market seeded by a migration", Objects.requireNonNull(market.getCreatedAt())));
				log.info("Recorded the seeded status of market {}", market.getCode());
			});
		}
		catch (StatusHistoryConflictException | DataIntegrityViolationException ex) {
			if (this.history.timeline(marketId, MarketSetupTables.MARKET_RECORD, marketId).isEmpty()) {
				throw ex;
			}
		}
	}

}
