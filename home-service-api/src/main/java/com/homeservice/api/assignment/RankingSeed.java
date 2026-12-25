package com.homeservice.api.assignment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Publishes the contract's ILLUSTRATIVE ranking weights ({@link RankingConfig#illustrative()}) as
 * version 1 of {@code assignment.ranking/default} at start-up, in every active market that has no
 * ranking version at all, so the candidate search always has one. Once a market has any version
 * (operations published their own), nothing here runs again for it. Configuration versions are
 * written only through the administration module's API, with their status history and audit
 * entries, which a SQL seed migration could not do; the same reason {@code IllustrativeFormSeed}
 * exists in the catalogue. Instances starting together are safe: the second one's draft is refused
 * as a conflict and skipped.
 * <p>
 * Only with {@code home-service.assignment.illustrative-ranking-seed=true}.
 * OPEN-QUESTION (P1.C0-C, Q4; https://github.com/zekariass/home-service/pull/50): the owner sets the
 * real weights; until then every environment ranks with these placeholders.
 */
@Component
@ConditionalOnProperty(name = "home-service.assignment.illustrative-ranking-seed", havingValue = "true")
class RankingSeed {

	static final Actor SEED = Actor.system("assignment-illustrative-seed");

	private static final Logger log = LoggerFactory.getLogger(RankingSeed.class);

	private final MarketService markets;

	private final ConfigVersions versions;

	private final TransactionTemplate transactions;

	RankingSeed(MarketService markets, ConfigVersions versions, TransactionTemplate transactions) {
		this.markets = markets;
		this.versions = versions;
		this.transactions = transactions;
	}

	@EventListener(ApplicationReadyEvent.class)
	void publishIllustrativeRanking() {
		for (MarketView market : this.markets.findActiveMarkets()) {
			MarketScope.run(market.id(), () -> publish(market.code()));
		}
	}

	/** Publishes version 1 in the caller's market scope, unless the market has a version. */
	void publish(String marketCode) {
		try {
			this.transactions.executeWithoutResult(status -> {
				if (!this.versions.history(RankingConfig.TYPE, RankingConfig.KEY).isEmpty()) {
					return;
				}
				ConfigAction action = ConfigAction.by(SEED, "illustrative-seed");
				ConfigVersion draft = this.versions.createDraft(RankingConfig.TYPE, RankingConfig.KEY,
						ConfigContent.from(RankingConfig.illustrative()),
						"Illustrative ranking weights of the assignment contract (Q4), not the owner's", action);
				this.versions.publish(RankingConfig.TYPE, draft.id(), null, action);
				log.info("Published the illustrative ranking configuration in {}", marketCode);
			});
		}
		catch (ConfigVersionConflictException | DataIntegrityViolationException ex) {
			boolean publishedByAnother = MarketScope.current().isPresent()
					&& !this.versions.history(RankingConfig.TYPE, RankingConfig.KEY).isEmpty();
			if (!publishedByAnother) {
				throw ex;
			}
		}
	}

}
