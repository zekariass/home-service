package com.homeservice.api.shared.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.Filter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.PricedTestItem;
import com.homeservice.api.shared.persistence.PricedTestItemRepository;

/**
 * A valid {@code X-Market} header scopes Hibernate queries for the rest of the request: the
 * application's registered filter, the markets module's code lookup and Hibernate's tenant
 * restriction, with real data. It drives the filter directly because no public endpoint reads in
 * the header's market yet (the cities endpoint takes its market from the path); P0.12 replaces the
 * header with the signed-in user's market.
 */
@IntegrationTest
class MarketScopeFilterIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	@Autowired
	@Qualifier("marketScopeFilter")
	FilterRegistrationBean<?> registration;

	@Autowired
	PricedTestItemRepository items;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void oneItemPerMarket() {
		MarketScope.run(ETHIOPIA, () -> items.save(new PricedTestItem("TS-0000-0001", "Ethiopian item",
				Money.of("100.00", "ETB"), currencies.require("ETB"))));
		MarketScope.run(UGANDA, () -> items.save(
				new PricedTestItem("TS-0000-0001", "Ugandan item", Money.of("5000", "UGX"), currencies.require("UGX"))));
	}

	@AfterEach
	void cleanUp() {
		jdbc.sql("delete from test_priced_items").update();
	}

	@Test
	void theHeadersMarketScopesQueriesMadeWhileHandlingTheRequest() throws Exception {
		assertThat(labelsSeenWithHeader("UG")).containsExactly("Ugandan item");
		assertThat(labelsSeenWithHeader("ET")).containsExactly("Ethiopian item");
	}

	@Test
	void withoutTheHeaderMarketScopedQueriesReturnNothing() throws Exception {
		assertThat(labelsSeenWithHeader(null)).isEmpty();
	}

	private List<String> labelsSeenWithHeader(String market) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/anything");
		if (market != null) {
			request.addHeader(MarketScopeFilter.HEADER, market);
		}
		AtomicReference<List<String>> labels = new AtomicReference<>();

		((Filter) registration.getFilter()).doFilter(request, new MockHttpServletResponse(),
				(req, res) -> labels.set(items.findAll().stream().map(PricedTestItem::getLabel).toList()));

		return labels.get();
	}

}
