package com.homeservice.api.markets;

import java.util.Optional;
import java.util.stream.Stream;

import com.homeservice.api.markets.MarketSetupTables.EvidenceContext;
import com.homeservice.api.markets.MarketSetupTables.EvidenceEvent;
import com.homeservice.api.markets.MarketSetupTables.GeographyContext;
import com.homeservice.api.markets.MarketSetupTables.GeographyEvent;
import com.homeservice.api.markets.MarketSetupTables.GeographyStatus;
import com.homeservice.api.markets.MarketSetupTables.GoLiveContext;
import com.homeservice.api.markets.MarketSetupTables.GoLiveEvent;
import com.homeservice.api.markets.MarketSetupTables.MarketContext;
import com.homeservice.api.markets.MarketSetupTables.MarketEvent;
import com.homeservice.api.markets.persistence.GoLiveRequestEntity;
import com.homeservice.api.markets.persistence.PackEvidenceEntity;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The status domains of market set-up against their tables (markets.yaml MARKET STATUS,
 * GO-LIVE, MARKET PACK): every row, guard, disallowed actor and missing row. The services' own
 * paths are covered by the integration tests.
 */
class MarketSetupTablesTests {

	@TestFactory
	Stream<DynamicNode> marketStatus() {
		return TransitionTableTestFactory.forTable(MarketSetupTables.MARKET,
				new TransitionTableTestFactory.Fixtures<MarketStatus, MarketEvent, MarketContext>() {

					@Override
					public MarketContext passingContext(Transition<MarketStatus, MarketEvent, MarketContext> row) {
						return new MarketContext(true);
					}

					@Override
					public Optional<MarketContext> failingContext(
							Transition<MarketStatus, MarketEvent, MarketContext> row) {
						return Optional.of(new MarketContext(false));
					}

					@Override
					public MarketContext anyContext(MarketStatus state, MarketEvent event) {
						return new MarketContext(true);
					}

				})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> goLiveRequest() {
		GoLiveContext passing = new GoLiveContext(true, true, true, true);
		return TransitionTableTestFactory.forTable(MarketSetupTables.GO_LIVE_REQUEST,
				new TransitionTableTestFactory.Fixtures<GoLiveRequestEntity.Status, GoLiveEvent, GoLiveContext>() {

					@Override
					public GoLiveContext passingContext(
							Transition<GoLiveRequestEntity.Status, GoLiveEvent, GoLiveContext> row) {
						return passing;
					}

					@Override
					public Optional<GoLiveContext> failingContext(
							Transition<GoLiveRequestEntity.Status, GoLiveEvent, GoLiveContext> row) {
						return row.isGuarded() ? Optional.of(new GoLiveContext(false, true, true, true))
								: Optional.empty();
					}

					@Override
					public GoLiveContext anyContext(GoLiveRequestEntity.Status state, GoLiveEvent event) {
						return passing;
					}

				})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> packEvidence() {
		return TransitionTableTestFactory.forTable(MarketSetupTables.PACK_EVIDENCE,
				new TransitionTableTestFactory.Fixtures<PackEvidenceEntity.Status, EvidenceEvent, EvidenceContext>() {

					@Override
					public EvidenceContext passingContext(
							Transition<PackEvidenceEntity.Status, EvidenceEvent, EvidenceContext> row) {
						return new EvidenceContext(true);
					}

					@Override
					public Optional<EvidenceContext> failingContext(
							Transition<PackEvidenceEntity.Status, EvidenceEvent, EvidenceContext> row) {
						return row.isGuarded() ? Optional.of(new EvidenceContext(false)) : Optional.empty();
					}

					@Override
					public EvidenceContext anyContext(PackEvidenceEntity.Status state, EvidenceEvent event) {
						return new EvidenceContext(true);
					}

				})
			.tests();
	}

	/** A city, a sub-city and a coverage zone are active or not, and staff change which (CITIES). */
	@TestFactory
	Stream<DynamicNode> citiesSubCitiesAndZones() {
		return Stream.of(MarketSetupTables.CITY, MarketSetupTables.SUB_CITY, MarketSetupTables.ZONE)
			.flatMap(table -> TransitionTableTestFactory.forTable(table,
					new TransitionTableTestFactory.Fixtures<GeographyStatus, GeographyEvent, GeographyContext>() {

						@Override
						public GeographyContext passingContext(
								Transition<GeographyStatus, GeographyEvent, GeographyContext> row) {
							return new GeographyContext();
						}

						@Override
						public Optional<GeographyContext> failingContext(
								Transition<GeographyStatus, GeographyEvent, GeographyContext> row) {
							return Optional.empty();
						}

						@Override
						public GeographyContext anyContext(GeographyStatus state, GeographyEvent event) {
							return new GeographyContext();
						}

					})
				.tests());
	}

	/** Each guard of an approval on its own refuses it (D16: owner only, never their own request). */
	@Test
	void everyApprovalGuardRefusesOnItsOwn() {
		GoLiveContext[] failing = { new GoLiveContext(false, true, true, true), new GoLiveContext(true, false, true, true),
				new GoLiveContext(true, true, false, true), new GoLiveContext(true, true, true, false) };
		for (GoLiveContext context : failing) {
			assertThat(MarketSetupTables.OWNER_APPROVES_REQUESTED_COMPLETE_PACK.test(context)).as(context.toString())
				.isFalse();
		}
		assertThat(MarketSetupTables.OWNER_APPROVES_REQUESTED_COMPLETE_PACK
			.test(new GoLiveContext(true, true, true, true))).isTrue();
		assertThat(MarketSetupTables.OWNER_DECIDES_OTHERS_REQUEST.test(new GoLiveContext(false, true, true, true)))
			.isFalse();
		assertThat(MarketSetupTables.OWNER_DECIDES_OTHERS_REQUEST.test(new GoLiveContext(true, false, true, true)))
			.isFalse();
	}

}
