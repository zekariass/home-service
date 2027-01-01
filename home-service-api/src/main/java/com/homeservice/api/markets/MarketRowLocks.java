package com.homeservice.api.markets;

import java.util.UUID;

import com.homeservice.api.markets.persistence.MarketEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

/**
 * The market row as the gate between go-live and set-up writes (markets.yaml, LOCK ORDER): go-live
 * paths take it FOR UPDATE, set-up writes FOR SHARE, each first, before any row of their own. The
 * row is loaded and then refreshed with the lock, so the status decided on is the one the locking
 * statement returned (Hibernate 7 may answer a locking find from the persistence context without
 * locking). Call inside the transaction.
 */
@Component
class MarketRowLocks {

	@PersistenceContext
	private EntityManager entityManager;

	/** SELECT ... FOR UPDATE: the go-live request, its withdrawal and the decision. */
	MarketEntity forUpdate(UUID marketId) {
		return locked(marketId, LockModeType.PESSIMISTIC_WRITE);
	}

	/** SELECT ... FOR SHARE: every set-up write. */
	MarketEntity forShare(UUID marketId) {
		return locked(marketId, LockModeType.PESSIMISTIC_READ);
	}

	private MarketEntity locked(UUID marketId, LockModeType mode) {
		MarketEntity market = this.entityManager.find(MarketEntity.class, marketId);
		if (market == null) {
			throw MarketSetupException.notFound("No market of this cell has this code.");
		}
		this.entityManager.refresh(market, mode);
		return market;
	}

}
