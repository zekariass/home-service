package com.homeservice.api.markets.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.CityView;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.markets.MarketView;

/** The hand-written mapping from the service's views to the contract's response records. */
class MarketResponseTests {

	static final MarketView UGANDA = new MarketView(UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db"), "UG",
			"Uganda", new CurrencyView("UGX", 0, "Ugandan Shilling"), List.of(new LanguageView("en", "English", "Latn")),
			ZoneId.of("Africa/Kampala"), false);

	@Test
	void aMarketMapsEveryContractFieldAndNothingElse() {
		MarketResponse response = MarketResponse.from(UGANDA);

		assertThat(response).isEqualTo(new MarketResponse("UG", "Uganda", new CurrencyResponse("UGX", 0, "Ugandan Shilling"),
				List.of(new LanguageResponse("en", "English", "Latn")), "Africa/Kampala"));
	}

	@Test
	void listsAreWrappedInItems() {
		assertThat(MarketListResponse.from(List.of(UGANDA)).items()).extracting(MarketResponse::code).containsExactly("UG");
		assertThat(MarketListResponse.from(List.of()).items()).isEmpty();
	}

	@Test
	void aCityMapsItsIdNameTimeZoneAndNames() {
		UUID id = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");
		CityView kampala = new CityView(id, UGANDA.id(), "Kampala", ZoneId.of("Africa/Kampala"), true,
				List.of(new LocalizedName("en", "Kampala", false)));

		assertThat(CityListResponse.from(List.of(kampala)).items()).containsExactly(
				new CityResponse(id, "Kampala", "Africa/Kampala", List.of(new LocalizedNameResponse("en", "Kampala"))));
	}

}
